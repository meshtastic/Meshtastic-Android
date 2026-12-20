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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import meshtasticandroid.feature.xr.generated.resources.google_maps_logo_white
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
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
import org.meshtastic.feature.xr.table.Photoreal
import org.meshtastic.feature.xr.table.PhotorealCache
import java.io.IOException
import meshtasticandroid.feature.xr.generated.resources.Res as XrRes

/**
 * Where the google app hands the table its Maps API key; null, the chip hidden, in foss or with the placeholder key.
 */
object PhotorealFeed {
    val key = MutableStateFlow<String?>(null)
}

/** Photorealistic 3D Tiles over the table, online only, with Google's credit line on the control panel. */
internal object TablePhotorealOverlay : TableOverlay {
    @Composable
    override fun parts(): TableOverlayParts {
        val key by PhotorealFeed.key.collectAsState()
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
                    if (on && credits.isNotEmpty()) {
                        PhotorealCredits(credits)
                    }
                }
            },
            entities = { stage, ground ->
                val session = LocalSession.current
                val apiKey = key?.takeIf { on }
                if (apiKey != null && session != null && stage != null && ground != null) {
                    DisposableEffect(ground) {
                        ground.surface?.setEnabled(false)
                        onDispose { ground.surface?.setEnabled(true) }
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
        label = { Text(credits) },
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
    val loader = remember(apiKey) { PhotorealLoader(apiKey) }
    DisposableEffect(loader) { onDispose { loader.close() } }
    val shown = remember { ArrayList<Entity>() }
    DisposableEffect(ground) {
        onDispose {
            shown.forEach { it.dispose() }
            shown.clear()
        }
    }
    LaunchedEffect(ground) {
        try {
            val transform = ground.geometry.transform
            val circle = ground.circle
            val region = TableRegion(circle.latitude, circle.longitude, circle.radiusMeters, MAX_GROUND_HEIGHT)
            val placement = Photoreal.placement(region.frame, transform.scale, transform.baseElevation)
            val pose =
                Pose(
                    placement.translation.let { Vector3(it[0].toFloat(), it[1].toFloat(), it[2].toFloat()) },
                    placement.rotation.let {
                        Quaternion(it[0].toFloat(), it[1].toFloat(), it[2].toFloat(), it.last().toFloat())
                    },
                )
            val tiles = loader.load(region, transform.diskRadius * 2.0)
            credits(Photoreal.attribution(tiles.mapNotNull { Photoreal.glbCopyright(it.second) }))
            for ((url, bytes) in tiles) {
                val model = GltfModel.create(session, bytes, url.substringAfterLast('/').substringBefore('?'))
                shown +=
                    GltfModelEntity.create(session, model, pose, parent).apply { setScale(placement.scale.toFloat()) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            fail(e, failed)
        } catch (e: IllegalStateException) {
            fail(e, failed)
        } catch (e: IllegalArgumentException) {
            fail(e, failed)
        }
    }
}

private fun fail(error: Throwable, onFailed: () -> Unit) {
    Logger.w(error) { "Photorealistic 3D Tiles failed" }
    onFailed()
}

/** Fetches the root tileset once per key and the tiles the table needs, adding the key to each request only. */
private class PhotorealLoader(private val apiKey: String) {
    private val client: HttpClient = terrainHttpClient()
    private val cache = PhotorealCache()
    private val traversal = TilesetTraversal(GOOGLE_3D_TILES_ROOT) { url -> fetch(url).decodeToString() }

    suspend fun load(region: TableRegion, tableDiameter: Double): List<Pair<String, ByteArray>> =
        withContext(Dispatchers.IO) {
            val target = tableTargetError(region.radiusMeters, tableDiameter, PIXELS_PER_RADIAN)
            traversal.select(region, target).render.mapNotNull { tile ->
                tile.contentUrl?.takeUnless(::isTilesetUrl)?.let { it to fetch(it) }
            }
        }

    private suspend fun fetch(url: String): ByteArray {
        val now = nowSeconds
        cache.get(url, now)?.let {
            return it
        }
        val response = client.get(url + (if ('?' in url) "&" else "?") + "key=" + apiKey)
        check(response.status.isSuccess()) { "3D Tiles request failed: ${response.status.value}" }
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

// The logo assets' 1x height; the policies allow 16 to 19 dp.
private val GOOGLE_LOGO_HEIGHT = 18.dp

private const val MAX_GROUND_HEIGHT = 9000.0

// About 25 pixels per degree, a headset's display density at the center of view.
private const val PIXELS_PER_RADIAN = 1400.0
