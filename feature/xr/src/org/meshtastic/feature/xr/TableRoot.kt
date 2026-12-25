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

import android.content.Context
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map_offline_terrain_contours
import org.meshtastic.core.resources.xr_terrain_buildings
import org.meshtastic.core.resources.xr_terrain_empty
import org.meshtastic.core.resources.xr_terrain_flat
import org.meshtastic.core.resources.xr_terrain_loading
import org.meshtastic.core.resources.xr_terrain_map
import org.meshtastic.core.resources.xr_terrain_unavailable
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialMapArea
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelMotion
import org.meshtastic.feature.map.terrain.spatial.SpatialZoom
import org.meshtastic.feature.xr.table.TableTaps
import org.meshtastic.feature.xr.table.groundAt

/**
 * The mesh's ground as a round table beside the app panel: a [CustomMesh] heightfield on a turning wheel with compass
 * letters, and a zoom slider in an orbiter. Draws nothing without 3D content, so it only shows in Full Space. A
 * [focusNodeId] zooms in on that node once it has a position, then calls [onFocus]; a [focusPoint] centers on its
 * coordinate at its zoom with buildings on, then calls [onFocusPoint].
 */
@Composable
internal fun SpatialTerrainMap(
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    imagery: List<TerrainImagery>,
    buildingSource: TerrainBuildingSource?,
    route: TerrainRoute?,
    contourUnits: ContourUnits,
    buildDispatcher: CoroutineDispatcher,
    terrainRegions: suspend () -> List<RegionTerrain>,
    meshLinks: List<TerrainLink>,
    onTable: (Entity?) -> Unit,
    modifier: Modifier = Modifier,
    focusNodeId: Long? = null,
    onFocus: () -> Unit = {},
    cards: TableCardSource? = null,
    focusPoint: RooftopFocus? = null,
    onFocusPoint: () -> Unit = {},
    host: WallScreen? = null,
    station: Boolean = false,
    frequencyMHz: Double = DEFAULT_TERRAIN_FREQUENCY_MHZ,
) {
    // Null until the source says it has some, so the chip is only offered when it does something.
    val buildings by
        produceState<TerrainBuildingSource?>(null, buildingSource) {
            value = buildingSource?.takeIf { hasBuildings(it) }
        }
    val session = LocalSession.current
    if (session == null || !LocalSpatialCapabilities.current.isContent3dEnabled) return
    val taken = rememberTakenCircle(nodes, focusPoint)
    if (taken == null) return Notice(stringResource(Res.string.xr_terrain_empty), modifier)
    val zoom = rememberTableZoom(taken, nodes, focusNodeId, onFocus)
    val full = zoom.full
    var status by remember(full) { mutableStateOf(TerrainStatus.Loading) }
    val maxZoom = SpatialZoom.maximumZoom(full.radiusMeters)
    val circle = SpatialZoom.circle(full, SpatialZoom.zoomAt(zoom.committed.toDouble(), full.radiusMeters), zoom.center)
    val motion = remember { SpatialWheelMotion() }
    var ground by remember { mutableStateOf<Ground?>(null) }
    var nodeLayer by remember { mutableStateOf<NodeLayer?>(null) }
    val http = remember { terrainHttpClient() }
    val cache = remember(full) { TerrainCache() }
    var layerId by rememberSaveable { mutableStateOf(imagery.firstOrNull()?.id) }
    val layer = imagery.firstOrNull { it.id == layerId }
    var buildingsShown by rememberSaveable { mutableStateOf(true) }
    val raised = buildings?.takeIf { buildingsShown }
    FocusPointEffect(zoom, focusPoint, onBuildings = { buildingsShown = true }, onDone = onFocusPoint)
    var linksShown by rememberSaveable { mutableStateOf(true) }
    val lines = NodeLines(route, if (linksShown) meshLinks else emptyList())
    val places = rememberPlaces(buildingSource)
    val context = LocalContext.current
    // `log.tag.MeshXrTip DEBUG` on top of the map hook: for a console screenshot, which sees the table edge on.
    val tipped = remember(context) { debugSwitch(context, "MeshXrTip") }
    // `log.tag.MeshXrContours DEBUG` on top of the map hook starts with the lines on, as nothing can press the chip.
    var contoursShown by rememberSaveable { mutableStateOf(debugSwitch(context, "MeshXrContours")) }
    // Made-up nodes are never heard, so their comets are sent in turn.
    val demo = remember(context) { debugSwitch(context, "MeshXrCity") || debugSwitch(context, "MeshXrPeaks") }
    DisposableEffect(http) { onDispose { http.close() } }

    val stage = rememberTableStage(session, host, motion, tipped, stringResource(Res.string.xr_terrain_map), onTable)
    TerrainEntities(
        stage,
        session,
        circle,
        TerrainLayers(layer, raised, contourUnits.takeIf { contoursShown }, places.shown),
        http,
        cache,
        terrainRegions,
        buildDispatcher,
        onGround = { ground = it },
        onStatus = { status = it },
    )
    val input = rememberTableInput(stage, ground, nodes, zoom, cards, station, LinkSetup(frequencyMHz, contourUnits))
    val overlays = tableOverlays.map { it.parts(input) }
    overlays.forEach { it.entities(stage, ground) }
    NodeEntities(stage, session, ground, nodes, waypoints, lines, motion, buildDispatcher, onLayer = { nodeLayer = it })
    TableFrames(stage, ground, nodeLayer, motion, nodes, demo)

    TableControls(stage, session, host) {
        MapControls(credits(layer, raised, places)) {
            LayerChips(imagery, layer, onSelect = { layerId = it?.id }) {
                ToggleChip(stringResource(Res.string.map_offline_terrain_contours), contoursShown) {
                    contoursShown = !contoursShown
                }
                if (buildings != null) {
                    ToggleChip(stringResource(Res.string.xr_terrain_buildings), buildingsShown) {
                        buildingsShown = !buildingsShown
                    }
                }
                LinksChip(offered = meshLinks.isNotEmpty(), linksShown) { linksShown = !linksShown }
                PlacesChip(places)
                overlays.forEach { it.chip() }
            }
            if (maxZoom > 1) ZoomSlider(zoom.slider, onChange = { zoom.slider = it }, onDone = zoom::commit)
        }
    }
    StatusNotice(status, modifier)
}

/**
 * The circle taken once the first position arrives: node updates after that must not move it. With no positions, a
 * focus point alone gives it, and keeps it after the request is cleared.
 */
@Composable
private fun rememberTakenCircle(nodes: List<SpatialNodeSnapshot>, focusPoint: RooftopFocus?): SpatialCircle? {
    var kept by remember { mutableStateOf<LatLon?>(null) }
    val lastPoint = focusPoint?.center ?: kept
    LaunchedEffect(focusPoint) { focusPoint?.let { kept = it.center } }
    return remember(nodes.isNotEmpty(), lastPoint.takeIf { nodes.isEmpty() }) {
        SpatialMapArea.meshCircle(withLocalAnchor(nodes))
            ?: lastPoint?.let { SpatialCircle(it.latitude, it.longitude, FOCUS_POINT_RADIUS_METERS) }
    }
}

/** Centers [zoom] on [focus] once per request with buildings on ([onBuildings]), then calls [onDone]. */
@Composable
private fun FocusPointEffect(zoom: TableZoom, focus: RooftopFocus?, onBuildings: () -> Unit, onDone: () -> Unit) {
    val buildings by rememberUpdatedState(onBuildings)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(zoom, focus) {
        val point = focus ?: return@LaunchedEffect
        zoom.focusAt(point.center, point.zoom)
        buildings()
        done()
    }
}

/** [table]'s zoom as overlays drive it, focusing among the [nodes] drawn now. */
private class TableZoomBridge(private val table: TableZoom, private val nodes: () -> List<SpatialNodeSnapshot>) :
    TableZoomControl {
    override val zoom: Double
        get() = SpatialZoom.zoomAt(table.committed.toDouble(), table.full.radiusMeters)

    override val fullRadiusMeters: Double
        get() = table.full.radiusMeters

    override fun setZoom(zoom: Double) = table.setZoom(zoom)

    override fun focus(node: SpatialNodeSnapshot) = table.focus(node, nodes())
}

/**
 * The full circle, the zoom slider, where it stood when last let go, and the place the zoom closes in on: null is the
 * middle.
 */
@Stable
private class TableZoom(full: SpatialCircle) {
    var full by mutableStateOf(full)
        private set

    var slider by mutableFloatStateOf(0f)
    var committed by mutableFloatStateOf(0f)
        private set

    var center by mutableStateOf<LatLon?>(null)
        private set

    /** Keeps where the slider was let go; back at the whole mesh, the next zoom closes in on the middle again. */
    fun commit() {
        committed = slider
        if (committed <= 0f) center = null
    }

    /** Rebuilds at [zoom] around the current center, as letting go of the slider there would. */
    fun setZoom(zoom: Double) {
        slider = SpatialZoom.sliderFor(zoom, full.radiusMeters).toFloat()
        commit()
    }

    /** Closes in on [point] at [zoom], moving [full] onto it first when it lies outside. */
    fun focusAt(point: LatLon, zoom: Double) {
        if (!full.contains(point)) full = SpatialCircle(point.latitude, point.longitude, full.radiusMeters)
        center = point
        slider = SpatialZoom.sliderFor(zoom, full.radiusMeters).toFloat()
        commit()
    }

    /** Closes in on [node], one of [nodes], at least [SpatialZoom.FOCUS_ZOOM], growing [full] first to hold it. */
    fun focus(node: SpatialNodeSnapshot, nodes: List<SpatialNodeSnapshot>) {
        val circle = SpatialMapArea.focusCircle(full, withLocalAnchor(nodes), node)
        if (circle != full) {
            full = circle
            committed = 0f
        }
        center = node.coordinate
        committed = maxOf(committed, SpatialZoom.sliderFor(SpatialZoom.FOCUS_ZOOM, circle.radiusMeters).toFloat())
        slider = committed
    }
}

/** The zoom starting from the [taken] circle. A [focusNodeId] closes in on that node, then calls [onFocus]. */
@Composable
private fun rememberTableZoom(
    taken: SpatialCircle,
    nodes: List<SpatialNodeSnapshot>,
    focusNodeId: Long?,
    onFocus: () -> Unit,
): TableZoom {
    val focusNode = focusNodeId?.let { id -> nodes.firstOrNull { it.id == id } }
    // Seeded with a focus already placed, so the first terrain built is the zoomed one.
    val zoom = remember(taken) { TableZoom(taken).also { z -> focusNode?.let { z.focus(it, nodes) } } }
    val focused by rememberUpdatedState(onFocus)
    // Waits for the node's position, then centers once: the node moving later must not pull the map after it.
    LaunchedEffect(zoom, focusNodeId, focusNode != null) {
        val node = focusNode ?: return@LaunchedEffect
        zoom.focus(node, nodes)
        focused()
    }
    return zoom
}

/** What a line of sight check on the table is given in. */
private class LinkSetup(val frequencyMHz: Double, val units: ContourUnits)

/** What the overlays are told: taps on the plate resolved to the ground under them, and each hand's pointer. */
@Composable
private fun rememberTableInput(
    stage: TableStage?,
    ground: Ground?,
    nodes: List<SpatialNodeSnapshot>,
    zoom: TableZoom,
    cards: TableCardSource?,
    station: Boolean,
    link: LinkSetup,
): TableInput {
    val shown by rememberUpdatedState(ground)
    val latest by rememberUpdatedState(nodes)
    val hits = stage?.plateHits ?: emptyFlow()
    val pointers = remember(hits) { hits.map { it.pointer } }
    val taps =
        remember(hits) {
            flow {
                val detector = TableTaps(TAP_SLOP)
                hits.collect { hit ->
                    val (x, z) = detector.on(hit.pointer) ?: return@collect
                    shown?.let { groundAt(it.geometry.transform, x, z, hit.yaw) }?.let { emit(it) }
                }
            }
        }
    val control = remember(zoom) { TableZoomBridge(zoom) { latest } }
    val selection = remember { TableSelection() }
    return TableInput(nodes, control, taps, pointers, cards, station, selection, link.frequencyMHz, link.units)
}

@Composable
private fun StatusNotice(status: TerrainStatus, modifier: Modifier = Modifier) {
    when (status) {
        TerrainStatus.Loading -> Notice(stringResource(Res.string.xr_terrain_loading), modifier)
        TerrainStatus.Flat -> Notice(stringResource(Res.string.xr_terrain_flat), modifier, Alignment.BottomCenter)
        TerrainStatus.Failed -> Notice(stringResource(Res.string.xr_terrain_unavailable), modifier)
        TerrainStatus.Ready -> Unit
    }
}

/**
 * [nodes] with an anchor for [SpatialMapArea.fit], which leaves out nodes too far from it: the connected radio, else
 * the node nearest the median position, which a few far nodes cannot drag away the way a centroid is.
 */
internal fun withLocalAnchor(nodes: List<SpatialNodeSnapshot>): List<SpatialNodeSnapshot> {
    if (nodes.isEmpty() || nodes.any { it.isConnectedRadio }) return nodes
    val latitude = nodes.map { it.coordinate.latitude }.sorted()[nodes.size / 2]
    val longitude = nodes.map { it.coordinate.longitude }.sorted()[nodes.size / 2]
    val anchor = nodes.minBy {
        val dLat = it.coordinate.latitude - latitude
        val dLon = it.coordinate.longitude - longitude
        dLat * dLat + dLon * dLon
    }
    return nodes.map { if (it.id == anchor.id) it.copy(isConnectedRadio = true) else it }
}

@Composable
private fun Notice(text: String, modifier: Modifier = Modifier, alignment: Alignment = Alignment.Center) {
    Box(modifier.fillMaxSize().padding(NOTICE_MARGIN), contentAlignment = alignment) {
        Surface(shape = MaterialTheme.shapes.large, tonalElevation = 3.dp) {
            Text(
                text,
                modifier = Modifier.padding(NOTICE_PADDING).widthIn(max = 360.dp),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A `log.tag.<tag> DEBUG` switch, read only where the map hook is on. */
private fun debugSwitch(context: Context, tag: String) = opensMapAtLaunch(context) && Log.isLoggable(tag, Log.DEBUG)

// A pinch let go within this many table units of where it went down is a tap; the map is one unit across.
private const val TAP_SLOP = 0.02f

// Twice the closest the table zooms, so a focus point with no mesh around it still zooms to its limit.
private const val FOCUS_POINT_RADIUS_METERS = 2000.0

private val NOTICE_MARGIN = 24.dp
private val NOTICE_PADDING = 16.dp

internal enum class TerrainStatus {
    Loading,
    Ready,
    Flat,
    Failed,
}
