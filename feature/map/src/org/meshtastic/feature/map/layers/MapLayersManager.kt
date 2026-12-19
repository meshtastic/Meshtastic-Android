/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.feature.map.layers

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Url
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import okio.FileSystem
import okio.IOException
import okio.Path
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.feature.map.tiles.isCleartextPermitted

/**
 * Owner of the imported map-layer list, its on-disk persistence, and the import plumbing.
 *
 * Common code because every host imports layers: both Android flavours and the desktop app observe [mapLayers] and
 * render it their own way. This class is the single home for everything that is not the final overlay draw.
 *
 * Layers persist as files under [mapLayersDirectory]; hidden and network state lives in [MapPrefs]. Nothing here
 * touches a platform URI type — an import arrives as a [PickedMapFile] whose bytes the caller already knows how to
 * read, which is what lets one implementation serve a ContentResolver and a plain file path alike.
 */
@Suppress("TooManyFunctions")
class MapLayersManager(
    private val dispatchers: CoroutineDispatchers,
    private val httpClient: HttpClient,
    private val mapPrefs: MapPrefs,
    // Overridable so a test can point the store at a temporary directory. Resolved by the caller rather than inside
    // the class because on Android it reads a global application context, which a unit test has no reason to hold.
    private val layersDir: Path = mapLayersDirectory(),
    private val fileSystem: FileSystem = mapLayerFileSystem(),
) {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    private val _mapLayers = MutableStateFlow<List<MapLayerItem>>(emptyList())
    val mapLayers: StateFlow<List<MapLayerItem>> = _mapLayers.asStateFlow()

    // Layers already found undrawable this run. A refresh re-reads a network layer, so it clears its own entry.
    private val unreadableLayerIds = MutableStateFlow<Set<String>>(emptySet())

    // Layers the user has already been told about this run.
    private val reportedLayerIds = MutableStateFlow<Set<String>>(emptySet())

    private val _layerProblems = MutableSharedFlow<MapLayerProblem>(extraBufferCapacity = PROBLEM_BUFFER)

    /** Layers refused at import or left undrawn, for a host to tell the user about. */
    val layerProblems: SharedFlow<MapLayerProblem> = _layerProblems.asSharedFlow()

    init {
        loadPersistedLayers()
    }

    private fun loadPersistedLayers() {
        scope.launch(dispatchers.io) {
            try {
                // await* (not .value) so a cold-start load doesn't see the StateFlow's initial empty default.
                val hiddenLayerUrls = mapPrefs.awaitHiddenLayerUrls()
                val loadedItems =
                    if (fileSystem.exists(layersDir)) {
                        fileSystem.list(layersDir).mapNotNull { path ->
                            val metadata = fileSystem.metadataOrNull(path)
                            if (metadata?.isRegularFile != true) return@mapNotNull null
                            resolveLayerType(path.name.substringAfterLast('.', "").ifBlank { null })?.let { type ->
                                val uri = path.toFileUri()
                                val stored = storedLayerName(path.name.substringBeforeLast('.'), type)
                                MapLayerItem(
                                    name = stored.name,
                                    nodeNum = stored.nodeNum,
                                    uri = uri,
                                    isVisible = !hiddenLayerUrls.contains(uri),
                                    layerType = type,
                                    createdAt = metadata.lastModifiedAtMillis?.takeIf { it > 0 },
                                )
                            }
                        }
                    } else {
                        emptyList()
                    }

                _mapLayers.value = loadedItems + persistedNetworkLayers(hiddenLayerUrls)
                if (_mapLayers.value.isNotEmpty()) {
                    Logger.withTag(TAG).i("Loaded ${_mapLayers.value.size} persisted map layers.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.withTag(TAG).e(e) { "Error loading persisted map layers" }
                _mapLayers.value = emptyList()
            }
        }
    }

    private suspend fun persistedNetworkLayers(hiddenLayerUrls: Set<String>): List<MapLayerItem> =
        mapPrefs.awaitNetworkMapLayers().mapNotNull { networkString ->
            val parts = networkString.split(NETWORK_LAYER_DELIMITER)
            if (parts.size == NETWORK_LAYER_FIELDS) {
                MapLayerItem(
                    id = parts[0],
                    name = parts[1],
                    uri = parts[2],
                    isVisible = !hiddenLayerUrls.contains(parts[2]),
                    // Re-derived from the URL — the stored record carries no type, and this must agree with
                    // what addNetworkMapLayer inferred or a GeoJSON layer reloads as KML and draws nothing.
                    layerType = networkLayerTypeFor(parts[2]),
                    isNetwork = true,
                )
            } else {
                null
            }
        }

    /** Import a file the user picked. Unsupported types and unreadable sources are logged and skipped. */
    fun addMapLayer(picked: PickedMapFile) {
        scope.launch {
            val layerName = picked.displayName.substringBeforeLast('.').ifBlank { "Layer ${mapLayers.value.size + 1}" }
            // Not split on '.': a MIME subtype like `vnd.google-earth.kml+xml` is matched whole, and taking
            // the part after its last dot would leave `kml+xml`, which resolves to nothing.
            val extension = picked.extensionOrMime?.lowercase()
            val layerType = resolveLayerType(extension)
            if (layerType == null) {
                Logger.withTag(TAG).w("Unsupported map layer file type: $extension")
                return@launch
            }

            val bytes = picked.read(layerType.maxSourceBytes() + 1)
            if (bytes == null) {
                Logger.withTag(TAG).w("Could not read the picked map layer.")
                return@launch
            }
            val refusal = bytes.refusalFor(layerType)
            if (refusal != null) {
                Logger.withTag(TAG).w("Refusing a picked map layer: $refusal")
                _layerProblems.tryEmit(MapLayerProblem(layerName, layerType, refusal, atImport = true))
                return@launch
            }
            val storedUri = write(bytes, layerFileName(layerName, layerType.storageExtension()))
            if (storedUri != null) {
                _mapLayers.update {
                    it + MapLayerItem(name = layerName, uri = storedUri, layerType = layerType, createdAt = nowMillis)
                }
            }
        }
    }

    /**
     * Import a GeoJSON string (e.g. handed back by the Site Planner headless bridge) as a visible local overlay,
     * reusing the same storage-backed layer plumbing as file imports. [nodeNum] is the node the estimate was made for.
     */
    fun addGeoJsonLayer(name: String, geoJson: String, nodeNum: Int? = null) {
        scope.launch {
            val displayName = name.ifBlank { "Coverage" }
            val uri = write(geoJson.encodeToByteArray(), coverageFileName(displayName, nodeNum))
            if (uri != null) {
                _mapLayers.update {
                    it +
                        MapLayerItem(
                            name = displayName,
                            uri = uri,
                            layerType = LayerType.COVERAGE,
                            createdAt = nowMillis,
                            nodeNum = nodeNum,
                        )
                }
            }
        }
    }

    /** The most recently saved coverage estimate made for [nodeNum], updating as estimates are saved or removed. */
    fun latestCoverageFor(nodeNum: Int): Flow<MapLayerItem?> =
        mapLayers.map { it.latestCoverageFor(nodeNum) }.distinctUntilChanged()

    /** Returns an error message if [name]/[url] are invalid, or null on success. Adds a persisted network layer. */
    @Suppress("ReturnCount") // guard clauses read clearer than nesting for this validation
    fun addNetworkMapLayer(name: String, url: String): String? {
        if (name.isBlank() || url.isBlank()) return "Invalid name or URL for network layer."
        if (!isValidNetworkLayerUrl(url)) return "URL must be a valid http or https URL."

        val newItem = MapLayerItem(name = name, uri = url, layerType = networkLayerTypeFor(url), isNetwork = true)
        _mapLayers.update { it + newItem }
        val encoded = listOf(newItem.id, newItem.name, url).joinToString(NETWORK_LAYER_DELIMITER)
        mapPrefs.updateNetworkMapLayers { it + encoded }
        return null
    }

    fun toggleLayerVisibility(layerId: String) {
        val target = _mapLayers.value.find { it.id == layerId } ?: return
        val nowVisible = !target.isVisible
        _mapLayers.update { layers -> layers.map { if (it.id == layerId) it.copy(isVisible = nowVisible) else it } }

        val uri = target.uri ?: return
        mapPrefs.updateHiddenLayerUrls { if (nowVisible) it - uri else it + uri }
    }

    fun removeMapLayer(layerId: String) {
        scope.launch {
            val layerToRemove = _mapLayers.value.find { it.id == layerId }
            layerToRemove?.uri?.let { uri ->
                if (layerToRemove.isNetwork) {
                    mapPrefs.updateNetworkMapLayers { entries ->
                        entries.filterNot { it.startsWith("$layerId$NETWORK_LAYER_DELIMITER") }.toSet()
                    }
                } else {
                    delete(uri)
                }
                mapPrefs.updateHiddenLayerUrls { it - uri }
            }
            _mapLayers.update { layers -> layers.filterNot { it.id == layerId } }
        }
    }

    /** Bump a layer's [MapLayerItem.refreshToken] so renderers re-read it (used for network-layer refresh). */
    fun refreshMapLayer(layerId: String) {
        unreadableLayerIds.update { it - layerId }
        reportedLayerIds.update { it - layerId }
        _mapLayers.update { layers ->
            layers.map { if (it.id == layerId) it.copy(refreshToken = it.refreshToken + 1) else it }
        }
    }

    fun refreshAllVisibleNetworkLayers() {
        _mapLayers.value.filter { it.isNetwork && it.isVisible }.forEach { refreshMapLayer(it.id) }
    }

    /**
     * The layer's bytes: fetched for a network layer, read from storage otherwise.
     *
     * Bytes rather than a stream because a stream has no common type here, and because both readers a layer feeds — the
     * KML converter and the zip reader — want the whole document anyway.
     */
    suspend fun readLayerBytes(layerItem: MapLayerItem): ByteArray? {
        val uri = layerItem.uri?.takeUnless { layerItem.id in unreadableLayerIds.value } ?: return null
        val maxBytes = layerItem.layerType.maxSourceBytes()
        return withContext(dispatchers.io) {
            try {
                val read =
                    if (layerItem.isNetwork && (uri.startsWith("http://") || uri.startsWith("https://"))) {
                        fetchNetworkLayer(uri, maxBytes)
                    } else {
                        readStoredLayer(uri, maxBytes)
                    }
                val bytes = (read as? LayerRead.Bytes)?.bytes
                val refusal =
                    when (read) {
                        LayerRead.Failed -> return@withContext null
                        LayerRead.OverLimit -> MapLayerRefusal.TOO_LARGE
                        is LayerRead.Bytes -> read.bytes.refusalFor(layerItem.layerType)
                    }
                if (refusal == null) {
                    bytes
                } else {
                    Logger.withTag(TAG).e { "Skipping a map layer that cannot be drawn: $refusal" }
                    reportUndrawable(layerItem, refusal)
                    null
                }
            } catch (e: CancellationException) {
                // The caller is a composition-scoped effect, so a layer refresh or leaving the map cancels this fetch
                // mid-flight. That is not a load failure and must not be reported as one.
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // Redact the URI: it can include a user-chosen file name.
                Logger.withTag(TAG).e(e) { "Error reading map layer (network=${layerItem.isNetwork})" }
                null
            }
        }
    }

    private sealed interface LayerRead {
        class Bytes(val bytes: ByteArray) : LayerRead

        data object OverLimit : LayerRead

        data object Failed : LayerRead
    }

    /**
     * Fetch a network layer, reading no more than one byte past [maxBytes].
     *
     * Streamed through `prepareGet`: a plain `get` buffers the whole body before the caller sees the response, so a
     * limit applied afterwards bounds nothing. Content-Length is optional and unchecked, which is why the read itself
     * stops as well.
     */
    private suspend fun fetchNetworkLayer(uri: String, maxBytes: Long): LayerRead =
        httpClient.prepareGet(uri).execute { response ->
            val declared = response.contentLength()
            when {
                !response.status.isSuccess() -> {
                    // Log only the host, not the full URL (paths can carry user-identifying info).
                    Logger.withTag(TAG).e { "HTTP ${response.status} fetching network layer from ${Url(uri).host}" }
                    LayerRead.Failed
                }

                declared != null && declared > maxBytes -> LayerRead.OverLimit

                else -> LayerRead.Bytes(response.bodyAsChannel().readBuffer(maxBytes + 1).readByteArray())
            }
        }

    private fun readStoredLayer(uri: String, maxBytes: Long): LayerRead {
        val path = uri.toLocalPath()
        val stored = fileSystem.metadataOrNull(path)?.size
        return if (stored != null && stored > maxBytes) {
            LayerRead.OverLimit
        } else {
            LayerRead.Bytes(fileSystem.read(path) { readByteArray() })
        }
    }

    /** Why a layer of [type] with these bytes can never draw, or null when it can be handed to a parser. */
    private fun ByteArray.refusalFor(type: LayerType): MapLayerRefusal? = when {
        size > type.maxSourceBytes() -> MapLayerRefusal.TOO_LARGE
        type == LayerType.GEOJSON && !looksLikeGeoJson() -> MapLayerRefusal.NOT_MAP_DATA
        else -> null
    }

    /**
     * Record that [layerItem] cannot be drawn and tell the user, once per run.
     *
     * A stored layer is asked for again on every map open, so without the memory a layer that can never draw would be
     * re-read, and re-announced, each time. A renderer calls this too, for a layer it parsed but cannot draw; it passes
     * [permanent] false when the layer only lost out to the others drawn now, so hiding one lets it load.
     */
    fun reportUndrawable(layerItem: MapLayerItem, refusal: MapLayerRefusal, permanent: Boolean = true) {
        if (permanent) unreadableLayerIds.update { it + layerItem.id }
        if (layerItem.id in reportedLayerIds.value) return
        reportedLayerIds.update { it + layerItem.id }
        _layerProblems.tryEmit(MapLayerProblem(layerItem.name, layerItem.layerType, refusal, atImport = false))
    }

    private suspend fun write(bytes: ByteArray, fileName: String): String? = withContext(dispatchers.io) {
        try {
            fileSystem.createDirectories(layersDir)
            val target = layersDir / fileName
            fileSystem.write(target) { write(bytes) }
            target.toFileUri()
        } catch (e: IOException) {
            Logger.withTag(TAG).e(e) { "Error writing map layer to storage" }
            null
        }
    }

    private suspend fun delete(uri: String) {
        withContext(dispatchers.io) {
            try {
                fileSystem.delete(uri.toLocalPath(), mustExist = false)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.withTag(TAG).e(e) { "Error deleting map layer from storage" }
            }
        }
    }

    private companion object {
        const val TAG = "MapLayersManager"
        const val PROBLEM_BUFFER = 8
        const val NETWORK_LAYER_DELIMITER = "|:|"
        const val NETWORK_LAYER_FIELDS = 3 // id|:|name|:|uri
    }
}

/** The directory name under each platform's own app storage. */
internal const val LAYERS_DIR = "map_layers"

/**
 * Whether [url] is one [MapLayersManager.addNetworkMapLayer] will accept: an explicit, parseable http(s) URL.
 *
 * The scheme check is on the string, not the parsed protocol — Ktor's [Url] defaults a missing scheme to `http`, so
 * `example.com/map.kml` would parse as valid and then be stored as a string nothing can fetch. Shared with the
 * add-layer dialog so the form and the store cannot disagree about what is acceptable. Plain http is accepted only for
 * a host the platform allows it to.
 */
fun isValidNetworkLayerUrl(
    url: String,
    cleartextPermitted: (host: String) -> Boolean = ::isCleartextPermitted,
): Boolean {
    val parsed = parseNetworkLayerUrl(url) ?: return false
    return !parsed.isHttp || cleartextPermitted(parsed.url.host)
}

/** Whether [url] is a parseable http URL whose host the platform refuses plain http to. */
fun isRefusedCleartextLayerUrl(
    url: String,
    cleartextPermitted: (host: String) -> Boolean = ::isCleartextPermitted,
): Boolean {
    val parsed = parseNetworkLayerUrl(url) ?: return false
    return parsed.isHttp && !cleartextPermitted(parsed.url.host)
}

private class ParsedLayerUrl(val url: Url, val isHttp: Boolean)

private fun parseNetworkLayerUrl(url: String): ParsedLayerUrl? {
    val isHttp = url.startsWith("http://", ignoreCase = true)
    if (!isHttp && !url.startsWith("https://", ignoreCase = true)) return null
    return try {
        ParsedLayerUrl(Url(url), isHttp)
    } catch (@Suppress("SwallowedException", "TooGenericExceptionCaught") e: Exception) {
        null
    }
}

/**
 * The [LayerType] a network layer's URL implies.
 *
 * Called both when a layer is added and when a persisted record is loaded, so the two cannot disagree — the stored
 * record carries only `id|name|url`. Inference by URL path is all there is to go on without fetching the document; a
 * URL that will not parse falls back to KML, matching what an unrecognised extension gets.
 */
internal fun networkLayerTypeFor(url: String): LayerType {
    val path =
        try {
            Url(url).encodedPath.lowercase()
        } catch (@Suppress("SwallowedException", "TooGenericExceptionCaught") e: Exception) {
            return LayerType.KML
        }
    return if (path.endsWith(".geojson") || path.endsWith(".json")) LayerType.GEOJSON else LayerType.KML
}
