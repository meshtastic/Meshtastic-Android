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
package org.meshtastic.app.map.offline.pmtiles

import ch.poole.geo.pmtiles.Constants
import ch.poole.geo.pmtiles.Reader
import co.touchlab.kermit.Logger
import com.google.android.gms.maps.model.LatLngBounds
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.app.map.MapFileStorage
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.feature.map.terrain.ArchiveChangedException
import org.meshtastic.feature.map.terrain.RangeCheckedHttpChannel
import org.meshtastic.feature.map.terrain.gunzipBounded
import java.io.File
import java.io.IOException
import kotlin.uuid.Uuid

/** Public alongside [OfflineRegion] — see that class's doc comment for why these two aren't `internal`. */
sealed interface OfflineDownloadState {
    data class InProgress(val completed: Int, val total: Int) : OfflineDownloadState

    data class Complete(val region: OfflineRegion) : OfflineDownloadState

    data class Failed(val reason: OfflineDownloadFailure) : OfflineDownloadState
}

enum class OfflineDownloadFailure {
    /** None of the last [PmTilesDailyBuild]-searched days had a published build. */
    NO_BUILD_AVAILABLE,

    /** More tiles than [OfflineRegionExtractor.MAX_TILES_PER_REGION] — likely too large an area or too deep a zoom. */
    TILE_LIMIT_EXCEEDED,

    /** Already at [OfflineRegionExtractor.MAX_REGIONS] downloaded regions. */
    REGION_LIMIT_EXCEEDED,

    /** Existing regions already occupy [OfflineRegionExtractor.MAX_TOTAL_BYTES]. */
    STORAGE_LIMIT_EXCEEDED,

    /** A network or disk failure partway through; nothing partial is kept. */
    IO_ERROR,
}

/**
 * Extracts an offline vector region: enumerates the tiles [bounds]/[zoomRange] cover, fetches each individually from
 * the current Protomaps daily build via [ch.poole.geo.pmtiles.Reader] (which range-requests only that tile's own bytes,
 * not the surrounding multi-gigabyte file), and writes them into a local `.mbtiles` archive.
 *
 * Deliberately simpler than the sibling iOS app's extractor, which coalesces adjacent tiles' byte ranges into batched
 * HTTP requests before downloading anything (`PMTilesExtractor.swift`) — this fetches one tile per request. That is the
 * reason [MAX_TILES_PER_REGION] here (2,000) is far below iOS's 600,000: at one round trip per tile, anything near that
 * many tiles would take an impractically long time on a phone connection. Coalescing requests to raise this cap is the
 * natural next step; see the module README.
 */
@SingleIn(AppScope::class)
@Inject
class OfflineRegionExtractor(fileStorage: MapFileStorage) {

    internal val store = OfflineRegionStore(File(fileStorage.filesDir, OfflineRegionStore.DIRECTORY))

    private val regionsAddedState = MutableStateFlow(0)

    /** Counts regions this extractor has added, so every reader of [store] can reload. */
    val regionsAdded: StateFlow<Int> = regionsAddedState.asStateFlow()

    // Serializes downloads so two concurrent starts can't both pass the same totalBytes()/list() precheck and
    // together blow past MAX_TOTAL_BYTES/MAX_REGIONS — every download must go through this one instance.
    private val downloadMutex = Mutex()

    fun download(bounds: LatLngBounds, zoomRange: IntRange): Flow<OfflineDownloadState> = flow {
        downloadMutex.withLock {
            val tiles = OfflineRegionTileSet.tiles(bounds, zoomRange)
            when {
                tiles.size > MAX_TILES_PER_REGION -> {
                    emit(OfflineDownloadState.Failed(OfflineDownloadFailure.TILE_LIMIT_EXCEEDED))
                    return@withLock
                }

                store.userRegions().size >= MAX_REGIONS -> {
                    emit(OfflineDownloadState.Failed(OfflineDownloadFailure.REGION_LIMIT_EXCEEDED))
                    return@withLock
                }

                store.userBytes() >= MAX_TOTAL_BYTES -> {
                    emit(OfflineDownloadState.Failed(OfflineDownloadFailure.STORAGE_LIMIT_EXCEEDED))
                    return@withLock
                }
            }

            val url = PmTilesDailyBuild.resolveLatestUrl()
            if (url == null) {
                emit(OfflineDownloadState.Failed(OfflineDownloadFailure.NO_BUILD_AVAILABLE))
                return@withLock
            }

            val id = Uuid.random().toString()
            val archiveFile = store.archiveFile(id)

            // store.add stays inside the guard: the manifest write can throw too, and an archive with no
            // manifest entry is an orphan nothing would ever delete.
            val region =
                try {
                    val buildUrl =
                        extractWithRetry(archiveFile, url, tiles) { completed ->
                            emit(OfflineDownloadState.InProgress(completed, tiles.size))
                        }
                    OfflineRegion(
                        id = id,
                        southLat = bounds.southwest.latitude,
                        westLon = bounds.southwest.longitude,
                        northLat = bounds.northeast.latitude,
                        eastLon = bounds.northeast.longitude,
                        minZoom = zoomRange.first,
                        maxZoom = zoomRange.last,
                        tileCount = tiles.size.toLong(),
                        byteSize = archiveFile.length(),
                        createdAtEpochSeconds = nowSeconds,
                        protomapsBuildUrl = buildUrl.toString(),
                    )
                        .also { store.add(it) }
                        .also { regionsAddedState.update { count -> count + 1 } }
                } catch (e: IOException) {
                    LOG.w(e) { "Offline region extraction failed" }
                    archiveFile.delete()
                    emit(OfflineDownloadState.Failed(OfflineDownloadFailure.IO_ERROR))
                    return@withLock
                } catch (e: CancellationException) {
                    // Not an IOException, so it needs its own cleanup — a cancelled download must not leave its
                    // partial archive file behind, and cancellation must still propagate, never be swallowed.
                    archiveFile.delete()
                    throw e
                }
            emit(OfflineDownloadState.Complete(region))
        }
    }
        .flowOn(ioDispatcher)

    /** Starts over against the newest build, once, if the build was replaced partway through. */
    private suspend fun extractWithRetry(
        archiveFile: java.io.File,
        firstUrl: java.net.URL,
        tiles: List<TileIndex>,
        onProgress: suspend (completed: Int) -> Unit,
    ): java.net.URL {
        var url = firstUrl
        repeat(ARCHIVE_CHANGE_RETRIES) {
            try {
                extractInto(archiveFile, url, tiles, onProgress)
                return url
            } catch (_: ArchiveChangedException) {
                archiveFile.delete()
                url = PmTilesDailyBuild.resolveLatestUrl() ?: throw IOException("No Protomaps build to retry against")
            }
        }
        extractInto(archiveFile, url, tiles, onProgress)
        return url
    }

    private suspend fun extractInto(
        archiveFile: java.io.File,
        url: java.net.URL,
        tiles: List<TileIndex>,
        onProgress: suspend (completed: Int) -> Unit,
    ) {
        Reader(RangeCheckedHttpChannel(url)).use { reader ->
            OfflineVectorArchive.create(archiveFile, attribution = ATTRIBUTION).use { archive ->
                tiles.forEachIndexed { index, tile ->
                    val raw = reader.getTile(tile.zoom, tile.x, tile.y)
                    if (raw != null) {
                        val bytes =
                            if (reader.tileCompression == Constants.COMPRESSION_GZIP) {
                                gunzipBounded(raw, MAX_DECOMPRESSED_TILE_BYTES)
                            } else {
                                raw
                            }
                        archive.writeTile(tile.zoom, tile.x, tile.y, bytes)
                    }
                    val completed = index + 1
                    if (completed % PROGRESS_STRIDE == 0 || completed == tiles.size) onProgress(completed)
                }
            }
        }
    }

    internal companion object {
        private val LOG = Logger.withTag("OfflineRegionExtractor")

        /** See the class doc: one HTTP round trip per tile makes iOS's 600,000-tile cap impractical here. */
        const val MAX_TILES_PER_REGION = 2_000
        const val MAX_REGIONS = 10
        const val MAX_TOTAL_BYTES = 300L * 1024 * 1024
        private const val PROGRESS_STRIDE = 10
        private const val ARCHIVE_CHANGE_RETRIES = 1

        /** Protomaps vector tiles inflate to well under this. */
        private const val MAX_DECOMPRESSED_TILE_BYTES = 16 * 1024 * 1024

        /** Both the Protomaps build and the MVT layers it packages (OpenStreetMap) require attribution. */
        const val ATTRIBUTION = "© OpenStreetMap contributors, © Protomaps"
    }
}
