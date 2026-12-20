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

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.xr_ar_unavailable
import org.meshtastic.core.resources.xr_terrain_empty
import org.meshtastic.core.resources.xr_terrain_flat
import org.meshtastic.core.resources.xr_terrain_loading
import org.meshtastic.core.resources.xr_terrain_unavailable
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.SpatialMapArea
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialZoom

/**
 * The terrain table of [SpatialTerrainMap], on a phone: the same ground, pins, chips and comets, built by the same
 * [buildTerrain], drawn by SceneView over ARCore on a surface the user taps. Android XR draws it beside a panel; here
 * it stands on a real desk, and the user walks round it.
 *
 * A pinch sizes it, a one-finger drag turns it, and a later tap moves it.
 */
@Composable
fun ArTerrainTable(
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    imagery: List<TerrainImagery>,
    buildings: TerrainBuildingSource?,
    route: TerrainRoute?,
    contourUnits: ContourUnits?,
    buildDispatcher: CoroutineDispatcher,
    terrainRegions: suspend () -> List<RegionTerrain>,
    meshLinks: List<TerrainLink>,
    frequencyMHz: Double,
    demo: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = onDismiss,
    )
    val context = LocalContext.current
    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val requestCamera =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) cameraGranted = true else onDismiss()
        }
    @Suppress("UnnecessaryLaunchedEffect") // Permission requests run once per screen entry, never per recomposition.
    LaunchedEffect(Unit) {
        if (!cameraGranted) requestCamera.launch(Manifest.permission.CAMERA)
    }
    var arFailed by remember { mutableStateOf(false) }
    val labels = linkPanelText(contourUnits)
    val layer = imagery.firstOrNull()
    val layers = TerrainLayers(layer, buildings, contourUnits, buildings?.places)
    val built by rememberTableBuild(nodes, waypoints, layers, route, meshLinks, buildDispatcher, terrainRegions)
    Box(
        modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            // Own the whole overlay, including when there is no AR view to handle the gesture.
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        },
    ) {
        val ready = built as? TableBuild.Ready
        if (cameraGranted && ready != null && !arFailed) {
            TableScene(
                ready,
                LiveNodeInputs(nodes, waypoints, route, meshLinks, picked = emptyList()),
                frequencyMHz,
                demo,
                labels,
                buildDispatcher,
                onSessionFail = { arFailed = true },
            )
        }
        tableNotice(arFailed, built)?.let { Notice(stringResource(it), Modifier.align(Alignment.Center)) }
        FilledTonalIconButton(
            onClick = onDismiss,
            modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(12.dp),
        ) {
            Icon(MeshtasticIcons.Close, contentDescription = stringResource(Res.string.close))
        }
        val credits = (ready?.credits ?: listOfNotNull(layer?.attribution)).filter { it.isNotBlank() }
        if (credits.isNotEmpty()) {
            Text(
                credits.joinToString(" · "),
                color = Color.White.copy(alpha = CREDITS_ALPHA),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(8.dp),
            )
        }
    }
}

/** What to say over the table, null when there is nothing to. */
private fun tableNotice(arFailed: Boolean, built: TableBuild): StringResource? = when {
    arFailed -> Res.string.xr_ar_unavailable
    built == TableBuild.Loading -> Res.string.xr_terrain_loading
    built == TableBuild.Empty -> Res.string.xr_terrain_empty
    built == TableBuild.Failed -> Res.string.xr_terrain_unavailable
    built is TableBuild.Ready && built.ground.flat -> Res.string.xr_terrain_flat
    else -> null
}

@Composable
private fun rememberTableBuild(
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    layers: TerrainLayers,
    route: TerrainRoute?,
    meshLinks: List<TerrainLink>,
    buildDispatcher: CoroutineDispatcher,
    terrainRegions: suspend () -> List<RegionTerrain>,
): State<TableBuild> {
    // Taken once the first position arrives, as on Android XR: a node update must not restart the build.
    val full = remember(nodes.isNotEmpty()) { meshCircleOrNull(nodes) }
    val regions by rememberUpdatedState(terrainRegions)
    return produceState<TableBuild>(TableBuild.Loading, full) {
        val circle = full
        if (circle == null) {
            value = TableBuild.Empty
            return@produceState
        }
        value = TableBuild.Loading
        val http = terrainHttpClient()
        value =
            try {
                withContext(buildDispatcher) {
                    val raised = layers.buildings?.takeIf { hasBuildings(it) }
                    val shown = SpatialZoom.circle(circle, 1.0, null)
                    val terrain =
                        buildTerrain(
                            shown,
                            TerrainLayers(layers.imagery, raised, layers.contours, layers.places),
                            http,
                            TerrainCache(),
                            regions,
                        )
                    val key = nodeLayerKey(nodes, shown)
                    val pinned = waypointKey(waypoints, shown)
                    val live = nodeLayers(terrain.geometry, key, shown, route, meshLinks = meshLinks)
                    val pins = waypointLayer(terrain.geometry, pinned, shown)
                    TableBuild.Ready(
                        tableGround(terrain, shown),
                        tableNodes(live, pins, TableDrawnFrom(key, pinned, route, emptySet(), meshLinks)),
                        listOfNotNull(
                            layers.imagery?.attribution,
                            raised?.attribution?.takeIf { terrain.buildings != null },
                            layers.places?.attribution?.takeIf { terrain.places != null },
                        )
                            .distinct(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                // The message names tile coordinates, which place the mesh to a few kilometers.
                Logger.w { "AR terrain table failed to build: ${e::class.simpleName}" }
                TableBuild.Failed
            } finally {
                http.close()
            }
    }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier =
        modifier
            .padding(horizontal = 32.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = NOTICE_ALPHA))
            .padding(horizontal = 20.dp, vertical = 16.dp),
    )
}

/** Where the table's build stands. */
internal sealed interface TableBuild {
    data object Loading : TableBuild

    data object Empty : TableBuild

    data object Failed : TableBuild

    /** [credits] names who to credit for what was drawn, each once. */
    class Ready(val ground: TableGround, val nodes: TableNodes, val credits: List<String>) : TableBuild
}

/** The mesh's circle, as Android XR takes it, or null with no node placed. */
private fun meshCircleOrNull(nodes: List<SpatialNodeSnapshot>) =
    if (nodes.isEmpty()) null else SpatialMapArea.meshCircle(withLocalAnchor(nodes))

/**
 * For checks on a phone: on a debuggable build, `adb shell setprop log.tag.MeshArTable DEBUG` opens the table at
 * launch, with the made-up nodes of `MeshXrPeaks` or `MeshXrCity` when one of those is set too.
 */
fun opensArTableAtLaunch(context: Context): Boolean =
    context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 && Log.isLoggable("MeshArTable", Log.DEBUG)

/** `log.tag.MeshArLink DEBUG`, on top of the table hook, opens with a link already checked. */
internal fun picksLinkAtLaunch(context: Context): Boolean =
    opensArTableAtLaunch(context) && Log.isLoggable("MeshArLink", Log.DEBUG)

private const val CREDITS_ALPHA = 0.8f
private const val NOTICE_ALPHA = 0.6f
