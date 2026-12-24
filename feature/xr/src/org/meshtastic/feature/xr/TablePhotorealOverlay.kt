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
package org.meshtastic.feature.xr

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import meshtasticandroid.feature.xr.generated.resources.google_maps_logo_white
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_int_google_logo
import org.meshtastic.core.resources.xr_int_photoreal
import org.meshtastic.core.resources.xr_int_photoreal_failed
import org.meshtastic.feature.map.terrain.tiles3d.GOOGLE_3D_TILES_ROOT
import org.meshtastic.feature.map.terrain.tiles3d.TableRegion
import org.meshtastic.feature.map.terrain.tiles3d.TilesetTraversal
import org.meshtastic.feature.map.terrain.tiles3d.isTilesetUrl
import org.meshtastic.feature.map.terrain.tiles3d.tableTargetError
import org.meshtastic.feature.map.terrain.tiles3d.tileCachePolicy
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.toQuaternion
import org.meshtastic.feature.xr.table.Photoreal
import org.meshtastic.feature.xr.table.PhotorealCache
import meshtasticandroid.feature.xr.generated.resources.Res as XrRes

/**
 * Where the google app hands the table its Maps API key; null, the chip hidden, in foss or with the placeholder key.
 */
@SingleIn(AppScope::class)
@Inject
class PhotorealFeed {
    val key = MutableStateFlow<String?>(null)

    /** `X-Android-Package` and `X-Android-Cert`, which an Android-restricted key needs on a REST request. */
    val appHeaders = MutableStateFlow<Map<String, String>>(emptyMap())
}

/** Photorealistic 3D Tiles over the table, online only, with Google's credit line on the control panel. */
internal object TablePhotorealOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val key by rememberXrAccessors().photorealFeed.key.collectAsStateWithLifecycle()
        var on by remember { mutableStateOf(false) }
        var credits by remember { mutableStateOf("") }
        var failed by remember { mutableStateOf(false) }
        return TableOverlayParts(
            chip = {
                if (key != null) {
                    val label = if (failed) Res.string.xr_int_photoreal_failed else Res.string.xr_int_photoreal
                    ToggleChip(stringResource(label), on) {
                        on = !on
                        failed = false
                    }
                    if (on) PhotorealCredits(credits)
                }
            },
            entities = { stage, ground ->
                val session = LocalSession.current
                val apiKey = key?.takeIf { on }
                if (apiKey != null && session != null && stage != null && ground != null) {
                    DisposableEffect(ground) {
                        ground.surface?.setEnabled(false)
                        onDispose { ground.surface?.takeUnless { it.isDisposed }?.setEnabled(true) }
                    }
                    PhotorealTiles(session, apiKey, stage.wheel, ground, { credits = it }) {
                        failed = true
                        on = false
                    }
                }
            },
        )
    }
}

/** Google's logo beside the tiles' sources, as the Map Tiles policies require while the tiles are shown. */
@Composable
private fun PhotorealCredits(credits: String) {
    FilterChip(
        selected = false,
        onClick = {},
        label = { if (credits.isNotEmpty()) Text(credits) },
        modifier = Modifier.heightIn(min = XrTargetSize),
        leadingIcon = {
            Image(
                painterResource(XrRes.drawable.google_maps_logo_white),
                contentDescription = stringResource(Res.string.xr_int_google_logo),
                modifier = Modifier.height(GOOGLE_LOGO_HEIGHT),
            )
        },
    )
}

@Composable
private fun PhotorealTiles(
    session: Session,
    apiKey: String,
    parent: Entity,
    ground: Ground,
    onCredits: (String) -> Unit,
    onFail: () -> Unit,
) {
    val credits by rememberUpdatedState(onCredits)
    val failed by rememberUpdatedState(onFail)
    val headers by rememberXrAccessors().photorealFeed.appHeaders.collectAsStateWithLifecycle()
    val loader = remember(apiKey, headers) { PhotorealLoader(apiKey, headers) }
    DisposableEffect(loader) { onDispose { loader.close() } }
    LaunchedEffect(ground, loader) {
        val shown = ArrayList<Entity>()
        val models = ArrayList<GltfModel>()
        try {
            val transform = ground.geometry.transform
            val circle = ground.circle
            val region = TableRegion(circle.latitude, circle.longitude, circle.radiusMeters, MAX_GROUND_HEIGHT)
            val placement = Photoreal.placement(region.frame, transform.scale, transform.baseElevation)
            val pose =
                Pose(
                    placement.translation.let { Vector3(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) },
                    placement.orientation.toQuaternion(),
                )
            val tiles = runCatching { loader.load(region, transform.diskRadius * 2.0) }
            tiles.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            val loaded = tiles.getOrNull().orEmpty()
            if (loaded.isEmpty()) {
                fail(tiles.exceptionOrNull(), failed)
            } else {
                credits(Photoreal.attribution(loaded.mapNotNull { Photoreal.glbCopyright(it.second) }))
                for ((_, bytes) in loaded) {
                    val model = loadGltfOrNull(session, bytes, PHOTOREAL_TILE_NAME)
                    if (model == null) {
                        fail(null, failed)
                        break
                    }
                    models += model
                    shown +=
                        GltfModelEntity.create(session, model, pose, parent).apply {
                            setScale(placement.scale.toFloat())
                        }
                }
            }
            awaitCancellation()
        } finally {
            shown.forEach(::releaseEntity)
            models.forEach { it.close() }
        }
    }
}

private fun fail(error: Throwable?, onFailed: () -> Unit) {
    // The exception's text can carry a request URL; the class alone says what failed.
    Logger.w { "Photorealistic 3D Tiles failed: ${error?.let { it::class.simpleName } ?: "no tiles"}" }
    onFailed()
}

/**
 * Fetches the root tileset once per key and the tiles the table needs, the key in a header so no URL carries it. A 400
 * or 403 on a later request means the root's session ended: the traversal starts over once with a new root.
 */
private class PhotorealLoader(private val apiKey: String, private val appHeaders: Map<String, String>) {
    private val client: HttpClient = terrainHttpClient()
    private val cache = PhotorealCache()
    private var traversal = newTraversal()

    private fun newTraversal() = TilesetTraversal(GOOGLE_3D_TILES_ROOT) { url -> fetch(url).decodeToString() }

    suspend fun load(region: TableRegion, tableDiameter: Double): List<Pair<String, ByteArray>> =
        withContext(ioDispatcher) {
            try {
                select(region, tableDiameter)
            } catch (e: SessionEnded) {
                Logger.d(e) { "3D Tiles session ended, starting a new one" }
                traversal = newTraversal()
                select(region, tableDiameter)
            }
        }

    private suspend fun select(region: TableRegion, tableDiameter: Double): List<Pair<String, ByteArray>> {
        val target = tableTargetError(region.radiusMeters, tableDiameter, PIXELS_PER_RADIAN)
        return traversal.select(region, target).render.mapNotNull { tile ->
            tile.contentUrl?.takeUnless(::isTilesetUrl)?.let { it to fetch(it) }
        }
    }

    private suspend fun fetch(url: String): ByteArray {
        val now = nowSeconds
        cache.get(url, now)?.let {
            return it
        }
        val response =
            client.get(url) {
                header(API_KEY_HEADER, apiKey)
                appHeaders.forEach { (name, value) -> header(name, value) }
            }
        val status = response.status
        val ended = status.value == HttpStatusCode.BadRequest.value || status.value == HttpStatusCode.Forbidden.value
        if (url != GOOGLE_3D_TILES_ROOT && ended) {
            throw SessionEnded()
        }
        check(status.isSuccess()) { "3D Tiles request failed: ${status.value}" }
        val bytes = response.bodyAsBytes()
        val headers = response.headers
        cache.put(
            url,
            bytes,
            tileCachePolicy(headers["Cache-Control"], headers["Age"], headers["Expires"], headers["Date"], now),
        )
        return bytes
    }

    fun close() = client.close()
}

private class SessionEnded : IllegalStateException("3D Tiles session ended")

private const val PHOTOREAL_TILE_NAME = "photoreal-tile"
private const val API_KEY_HEADER = "X-Goog-Api-Key"

// The logo assets' 1x height; the policies allow 16 to 19 dp.
private val GOOGLE_LOGO_HEIGHT = 18.dp

private const val MAX_GROUND_HEIGHT = 9000.0

// About 25 pixels per degree, a headset's display density at the center of view.
private const val PIXELS_PER_RADIAN = 1400.0
