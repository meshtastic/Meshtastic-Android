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
@file:Suppress("MagicNumber", "TooManyFunctions")

package org.meshtastic.feature.xr

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import co.touchlab.kermit.Logger
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.HitResult
import com.google.ar.core.Plane
import com.google.ar.core.TrackingState
import dev.romainguy.kotlin.math.Float3
import dev.romainguy.kotlin.math.Float4
import dev.romainguy.kotlin.math.Quaternion
import io.github.sceneview.NodeScope
import io.github.sceneview.ar.ARCoachingOverlay
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.PlacementReticleVisual
import io.github.sceneview.ar.ReticlePhase
import io.github.sceneview.ar.placementHit
import io.github.sceneview.ar.rememberARCameraNode
import io.github.sceneview.ar.rememberArGuidanceState
import io.github.sceneview.ar.reticlePhaseFor
import io.github.sceneview.ar.scene.SceneUnderstanding
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.model.model
import io.github.sceneview.node.Node
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberOnGestureListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.xr_ar_unavailable
import org.meshtastic.core.resources.xr_table_gestures
import org.meshtastic.core.resources.xr_terrain_empty
import org.meshtastic.core.resources.xr_terrain_flat
import org.meshtastic.core.resources.xr_terrain_loading
import org.meshtastic.core.resources.xr_terrain_unavailable
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialMapArea
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialZoom
import org.meshtastic.feature.map.terrain.spatial.Vec3
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The terrain table of [SpatialTerrainMap], on a phone: the same ground, pins, chips and comets, built by the same
 * [buildTerrain], drawn by SceneView over ARCore on a surface the user taps. Android XR draws it beside a panel; here
 * it stands on a real desk, and the user walks round it.
 *
 * A pinch sizes it, a one-finger drag turns it, and a later tap moves it.
 */
@Composable
@Suppress("LongParameterList")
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
                nodes,
                waypoints,
                route,
                meshLinks,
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
                color = Color.White.copy(alpha = 0.8f),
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
                        tableNodes(live, pins, key, pinned, route, emptySet(), meshLinks),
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

/** The camera, the reticle until the table is down, then the table on its anchor. */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod")
private fun TableScene(
    built: TableBuild.Ready,
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    route: TerrainRoute?,
    meshLinks: List<TerrainLink>,
    frequencyMHz: Double,
    demo: Boolean,
    labels: LinkPanelText,
    buildDispatcher: CoroutineDispatcher,
    onSessionFail: () -> Unit,
) {
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val materialLoader = rememberMaterialLoader(engine)
    val cameraNode = rememberARCameraNode(engine)
    val haptic = LocalHapticFeedback.current
    var anchor by remember { mutableStateOf<Anchor?>(null) }
    var yawDegrees by rememberSaveable { mutableFloatStateOf(0f) }
    var tableMeters by rememberSaveable { mutableFloatStateOf(DEFAULT_TABLE_METERS) }
    var latestFrame by remember { mutableStateOf<Frame?>(null) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var reticlePhase by remember { mutableStateOf(ReticlePhase.SEARCHING) }
    var cameraReady by remember { mutableStateOf(false) }
    var isTracking by remember { mutableStateOf(false) }
    var surfaceFound by remember { mutableStateOf(false) }
    val placed = anchor != null
    val context = LocalContext.current
    val ground = built.ground
    // Two chips tapped in turn make a link to check; a third starts a new one.
    var picked by
        remember(ground) { mutableStateOf(if (picksLinkAtLaunch(context)) defaultLink(built.nodes) else emptyList()) }
    val flightRef = remember { FlightRef() }
    val parts by
        rememberLiveNodes(ground, built.nodes, nodes, waypoints, route, meshLinks, picked, flightRef, buildDispatcher)
    val livePicked = remember(picked, parts) { livePicks(picked, parts.markers.keys) }
    val chipNodes = remember(parts) { HashMap<Long, Node>() }
    val autoPlace = remember(context) { opensArTableAtLaunch(context) && Log.isLoggable("MeshArPlace", Log.DEBUG) }
    // Keyed on the two picked nodes as they are drawn, not on the whole layer: a refresh that leaves them alone leaves
    // the panel alone.
    val pickedNodes = livePicked.mapNotNull { parts.markers[it]?.node }
    val link =
        remember(ground, pickedNodes, labels, frequencyMHz) { linkFor(ground, parts, livePicked, labels, frequencyMHz) }
    val linkInstance =
        remember(modelLoader, link) { link?.glb?.let { modelLoader.createModelInstance(ByteBuffer.wrap(it)) } }
    DisposableEffect(linkInstance) { onDispose { linkInstance?.let { modelLoader.destroyModel(it.model) } } }
    // A long press on the ground stands a relay there that is only being considered, and checks it against every node.
    var relayAt by remember(ground) { mutableStateOf<LatLon?>(null) }
    var table by remember { mutableStateOf<Node?>(null) }
    val relayState =
        remember(ground, parts, relayAt, labels, buildDispatcher, frequencyMHz) { mutableStateOf<TableRelay?>(null) }
    LaunchedEffect(relayState) {
        val at = relayAt ?: return@LaunchedEffect
        var builtRelay: TableRelay? = null
        try {
            // Assign inside withContext so cancellation on return cannot orphan the bitmap.
            withContext(buildDispatcher) { builtRelay = relayFor(ground, parts, at, labels, frequencyMHz) }
            relayState.value = builtRelay
            awaitCancellation()
        } finally {
            relayState.value = null
            builtRelay?.panel?.recycle()
        }
    }
    val relay = relayState.value
    // Filament creation and disposal stay on the main thread, with the scene's other native models.
    val relayInstance =
        remember(modelLoader, relay) { relay?.let { modelLoader.createModelInstance(ByteBuffer.wrap(it.glb)) } }
    DisposableEffect(relayInstance) { onDispose { relayInstance?.let { modelLoader.destroyModel(it.model) } } }

    // Made once per build and destroyed with it: Filament owns these, not the garbage collector. The ground's own,
    // and the node layer's, which a refresh replaces: the new ones are made before the old ones are destroyed.
    val instances =
        remember(modelLoader, ground) { ground.models.map { modelLoader.createModelInstance(ByteBuffer.wrap(it)) } }
    val markerInstance =
        remember(modelLoader, parts) { parts.marker?.let { modelLoader.createModelInstance(ByteBuffer.wrap(it)) } }
    val waypointInstance =
        remember(modelLoader, parts) {
            parts.waypointModel?.let { modelLoader.createModelInstance(ByteBuffer.wrap(it)) }
        }
    val fenceInstance =
        remember(modelLoader, parts) { parts.fenceModel?.let { modelLoader.createModelInstance(ByteBuffer.wrap(it)) } }
    val flight = remember(parts) { CometFlight(parts, demo) }
    SideEffect { flightRef.flight = flight }
    // One instance per comet: an instance is one set of entities, so two comets cannot share it.
    val cometInstances =
        remember(modelLoader, flight) {
            flight.comets.map {
                modelLoader.createModelInstance(ByteBuffer.wrap(parts.cometModels.getValue(it.colorKey)))
            }
        }
    DisposableEffect(instances) { onDispose { instances.forEach { modelLoader.destroyModel(it.model) } } }
    DisposableEffect(markerInstance, waypointInstance, fenceInstance, cometInstances) {
        onDispose {
            markerInstance?.let { modelLoader.destroyModel(it.model) }
            waypointInstance?.let { modelLoader.destroyModel(it.model) }
            fenceInstance?.let { modelLoader.destroyModel(it.model) }
            cometInstances.forEach { modelLoader.destroyModel(it.model) }
        }
    }
    val heard = remember(ground) { HashMap<Long, Int>() }
    SideEffect {
        for (node in nodes) {
            val before = heard.put(node.id, node.lastHeard)
            if (before != null && before != node.lastHeard) flight.heard(node.id)
        }
    }

    Box(Modifier.fillMaxSize()) {
        ARSceneView(
            modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it },
            engine = engine,
            modelLoader = modelLoader,
            materialLoader = materialLoader,
            cameraNode = cameraNode,
            // The table must sit on a measured horizontal surface, including when moved.
            instantPlacementMode = Config.InstantPlacementMode.DISABLED,
            sessionConfiguration = { _, config -> config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL },
            onSessionFailed = {
                Logger.w { "AR terrain table session unavailable: ${it::class.simpleName}" }
                onSessionFail()
            },
            sceneUnderstanding = SceneUnderstanding(occlusion = false, planeVisualization = !placed),
            onSessionUpdated = { session, frame ->
                latestFrame = frame
                cameraReady = true
                isTracking = frame.camera.trackingState == TrackingState.TRACKING
                if (!surfaceFound) {
                    surfaceFound =
                        session.getAllTrackables(Plane::class.java).any {
                            it.trackingState == TrackingState.TRACKING &&
                                it.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                                it.subsumedBy == null
                        }
                }
                if (placed) flight.step(frame.timestamp)
                // `log.tag.MeshArPlace DEBUG`: put the table down mid-screen as soon as the camera tracks, for
                // captures.
                if (!placed && isTracking && autoPlace && viewport != IntSize.Zero) {
                    deskPlacementHit(frame, viewport.width / 2f, viewport.height * 0.6f)?.let {
                        anchor = it.createAnchor()
                    }
                }
            },
            onGestureListener =
            rememberOnGestureListener(
                onSingleTapConfirmed = { event, _ ->
                    val frame = latestFrame?.takeIf { isTracking } ?: return@rememberOnGestureListener
                    val chip =
                        if (placed) chipAt(frame, chipNodes, event.x, event.y, viewport, livePicked) else null
                    if (chip != null) {
                        picked =
                            if (livePicked.size == 1 && livePicked[0] != chip) livePicked + chip else listOf(chip)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        return@rememberOnGestureListener
                    }
                    deskPlacementHit(frame, event.x, event.y)?.let { hit ->
                        anchor = hit.createAnchor()
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                },
                onLongPress = { event, _ ->
                    val frame = latestFrame
                    val node = table
                    if (isTracking && placed && frame != null && node != null) {
                        groundAt(frame, node, ground.geometry, event.x, event.y, viewport)?.let {
                            relayAt = it
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                },
                onScroll = { _, event, _, distance ->
                    if (placed && isTracking && event.pointerCount == 1) {
                        yawDegrees -= distance.x * YAW_DEGREES_PER_PX
                    }
                },
                onScale = { detector, _, _ ->
                    if (placed && isTracking) {
                        tableMeters =
                            (tableMeters * detector.scaleFactor).coerceIn(MIN_TABLE_METERS, MAX_TABLE_METERS)
                    }
                },
            ),
        ) {
            if (!placed && isTracking && viewport != IntSize.Zero) {
                PlacementReticle(
                    xPx = viewport.width / 2f,
                    yPx = viewport.height / 2f,
                    predicate = { (it.trackable as? Plane)?.type == Plane.Type.HORIZONTAL_UPWARD_FACING },
                    onHitResultChanged = { hit -> reticlePhase = reticlePhaseFor(hasHit = hit != null) },
                ) {
                    PlacementReticleVisual(materialLoader = materialLoader, phase = reticlePhase)
                }
            }
            anchor?.let { placedAnchor ->
                key(placedAnchor) {
                    AnchorNode(anchor = placedAnchor, apply = { isEditable = false }) {
                        // The model is a unit square, so its scale is the table's width in meters. It is lifted by
                        // the depth of its skirt, so the plate stands on the surface rather than in it.
                        Node(rotation = Rotation(y = yawDegrees), scale = Scale(tableMeters)) {
                            Node(position = Position(y = TABLE_LIFT), apply = { table = this }) {
                                instances.forEach { ModelNode(modelInstance = it) }
                                markerInstance?.let { ModelNode(modelInstance = it) }
                                waypointInstance?.let { ModelNode(modelInstance = it) }
                                fenceInstance?.let { ModelNode(modelInstance = it) }
                                // Display only: not in chipNodes or the markers, so no tap, link or relay reaches them.
                                // Keyed on the layer too: a refresh makes new chips, whose nodes must be made anew so
                                // `apply` runs and hands them to the new `chipNodes`.
                                parts.waypointChips.forEach { chip ->
                                    key(parts, chip.id) {
                                        BillboardNode(
                                            bitmap = chip.bitmap,
                                            widthMeters = parts.chipWidth,
                                            position = Position(chip.at[0], chip.at[1] + parts.chipLift, chip.at[2]),
                                            cameraPositionProvider = { cameraNode.worldPosition },
                                        )
                                    }
                                }
                                parts.chips.forEach { chip ->
                                    key(parts, chip.id) {
                                        BillboardNode(
                                            bitmap = chip.bitmap,
                                            widthMeters = parts.chipWidth,
                                            scale = Scale(if (chip.id in livePicked) PICKED_SCALE else 1f),
                                            position = Position(chip.at[0], chip.at[1] + parts.chipLift, chip.at[2]),
                                            cameraPositionProvider = { cameraNode.worldPosition },
                                            apply = { chipNodes[chip.id] = this },
                                        )
                                    }
                                }
                                if (relay != null && relayInstance != null) {
                                    ModelNode(modelInstance = relayInstance)
                                    BillboardNode(
                                        bitmap = relay.panel,
                                        widthMeters = RELAY_PANEL_WIDTH,
                                        position = Position(relay.above.x, relay.above.y, relay.above.z),
                                        cameraPositionProvider = { cameraNode.worldPosition },
                                    )
                                }
                                if (link != null) {
                                    linkInstance?.let { ModelNode(modelInstance = it) }
                                    BillboardNode(
                                        bitmap = link.panel,
                                        widthMeters = PANEL_WIDTH,
                                        position = Position(link.above.x, link.above.y, link.above.z),
                                        cameraPositionProvider = { cameraNode.worldPosition },
                                    )
                                }
                                flight.comets.forEachIndexed { i, comet ->
                                    CometNode(cometInstances[i]) { comet.node = it }
                                }
                            }
                        }
                    }
                }
            }
        }
        val guidance =
            rememberArGuidanceState(
                cameraReady = cameraReady,
                isTracking = isTracking,
                surfaceFound = surfaceFound,
                trackingFailureReason = null,
            )
        if (!placed) ARCoachingOverlay(guidance)
        Text(
            stringResource(Res.string.xr_table_gestures),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier =
            Modifier.align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(start = 76.dp, end = 16.dp, top = 16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                .padding(8.dp),
        )
    }
}

/** Ceilings and walls cannot support the desk table. Use the same filter for initial placement and moves. */
private fun deskPlacementHit(frame: Frame, x: Float, y: Float): HitResult? {
    if (frame.camera.trackingState != TrackingState.TRACKING) return null
    val hits = frame.hitTest(x, y).filter { (it.trackable as? Plane)?.type == Plane.Type.HORIZONTAL_UPWARD_FACING }
    return placementHit(frame, hits, instantPlacement = false)
}

/** A comet's model, hidden until it is sent; [onNode] hands over the node the frame loop moves. */
@Composable
private fun NodeScope.CometNode(instance: ModelInstance, onNode: (Node) -> Unit) {
    ModelNode(
        modelInstance = instance,
        isVisible = false,
        apply = { onNode(this) },
    )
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
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 20.dp, vertical = 16.dp),
    )
}

private sealed interface TableBuild {
    data object Loading : TableBuild

    data object Empty : TableBuild

    data object Failed : TableBuild

    /** [credits] names who to credit for what was drawn, each once. */
    class Ready(val ground: TableGround, val nodes: TableNodes, val credits: List<String>) : TableBuild
}

/** A node's name over its pin, drawn as the 2D map draws it. */
internal class ArChip(val id: Long, val bitmap: Bitmap, val at: FloatArray)

/**
 * The ground of the table as glTF, so any renderer that reads it can draw it: the terrain with its image, and each
 * vertex-colored layer with a white one, which glTF multiplies away. It stands until the circle or the layers change.
 */
internal class TableGround(
    val models: List<ByteArray>,
    val flat: Boolean,
    val geometry: SpatialTerrainGeometry,
    val circle: SpatialCircle,
) {
    /** One cell of the ground grid in meters: a node moves the table only by more than this. */
    val cellMeters: Double = cellMeters(geometry)
}

/**
 * What the nodes put on the table: their pin layer as glTF, their chips and comets. [key], [route] and [keep] are what
 * it was drawn from, so a refresh can tell whether it has to be drawn again.
 */
@Suppress("LongParameterList") // Immutable transfer of the node build to the renderer.
internal class TableNodes(
    val marker: ByteArray?,
    val chips: List<ArChip>,
    val chipWidth: Float,
    val chipLift: Float,
    val cometModels: Map<Rgb, ByteArray>,
    val links: Map<Long, CometPath>,
    val routes: List<CometPath>,
    val markers: Map<Long, NodeMarker>,
    /** The waypoints' pin layer, and their chips, which are drawn apart from the nodes' and never picked. */
    val waypointModel: ByteArray?,
    val waypointChips: List<ArWaypointChip>,
    /** The geofence outlines, never tappable. */
    val fenceModel: ByteArray?,
    val key: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val route: TerrainRoute?,
    val keep: Set<Long>,
    /** The direct links between nodes the marker layer was drawn with. */
    val meshLinks: List<TerrainLink>,
)

/** A waypoint's icon and name over its pin. */
internal class ArWaypointChip(val id: Int, val bitmap: Bitmap, val at: FloatArray)

internal fun tableGround(built: BuiltTerrain, circle: SpatialCircle): TableGround {
    val white = whitePng()
    val ground =
        built.image?.let { terrainGlb(built.terrain, it, "image/jpeg") }
            ?: terrainGlb(built.terrain, white, "image/png")
    val layers =
        listOfNotNull(built.skirt, built.bezel, built.buildings, built.contours).map {
            terrainGlb(it, white, "image/png")
        }
    val labels = built.labels?.let { contourLabelGlb(it) }
    val names = built.places?.let { terrainGlb(it.mesh, it.image, "image/png", cutout = true) }
    return TableGround(listOf(ground) + layers + listOfNotNull(labels, names), built.flat, built.geometry, circle)
}

internal fun tableNodes(
    nodes: NodeLayers,
    pins: WaypointLayer,
    key: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    route: TerrainRoute?,
    keep: Set<Long>,
    meshLinks: List<TerrainLink> = emptyList(),
): TableNodes {
    val white = whitePng()
    val quad = chipMeshData()
    // Wider than on Android XR, where the table is an arm's length away: a phone looks at it from further off.
    val chipWidth = quad.positions[3] * 2 * PHONE_CHIP_SCALE
    val chips =
        nodes.chips.map { chip ->
            val png = ChipImage.draw(chip.name, chip.color)
            ArChip(
                chip.id,
                BitmapFactory.decodeByteArray(png, 0, png.size),
                floatArrayOf(chip.at.x, chip.at.y, chip.at.z),
            )
        }
    val paths = nodes.links.values.take(MAX_LINK_COMETS) + nodes.routes
    val cometModels =
        paths.map { it.color }.distinct().associateWith { terrainGlb(cometMeshData(it), white, "image/png") }
    return TableNodes(
        marker = nodes.mesh?.let { terrainGlb(it, white, "image/png") },
        chips = chips,
        chipWidth = chipWidth,
        chipLift = quad.positions[7] * (PHONE_CHIP_SCALE - 1),
        cometModels = cometModels,
        links = nodes.links.entries.take(MAX_LINK_COMETS).associate { it.key to it.value },
        routes = nodes.routes,
        markers = nodes.markers.associateBy { it.node.id },
        waypointModel = pins.mesh?.let { terrainGlb(it, white, "image/png") },
        fenceModel = pins.fences?.let { terrainGlb(it, white, "image/png") },
        waypointChips =
        pins.chips.map { chip ->
            val png = ChipImage.draw(chip.label, WAYPOINT_COLOR)
            ArWaypointChip(
                chip.id,
                BitmapFactory.decodeByteArray(png, 0, png.size),
                floatArrayOf(chip.at.x, chip.at.y, chip.at.z),
            )
        },
        key = key,
        waypoints = waypoints,
        route = route,
        keep = keep,
        meshLinks = meshLinks,
    )
}

/** The comet flight of the node layer on the table now, for a refresh to wait on. */
private class FlightRef {
    var flight: CometFlight? = null
}

/** What the node layer is to show: the nodes in view, the trace route over them, and the picks past the chip cut. */
private data class WantedNodes(
    val key: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val route: TerrainRoute?,
    val meshLinks: List<TerrainLink>,
    val picked: List<Long>,
) {
    fun differsFrom(drawn: TableNodes, keep: Set<Long>, cellMeters: Double) = route != drawn.route ||
        meshLinks != drawn.meshLinks ||
        keep != drawn.keep ||
        waypoints != drawn.waypoints ||
        layersStale(drawn.key, key, cellMeters)
}

/**
 * The node layer of the table, [first] until what [nodes] and [route] say is drawn changes, then a new one: after
 * [NODE_LAYER_SETTLE_MS] and a gap between comets, so a stream of updates is one redraw and no comet is cut short. A
 * pick past the chip cut keeps its chip. The ground is not touched.
 */
@Composable
@Suppress("LongParameterList")
private fun rememberLiveNodes(
    ground: TableGround,
    first: TableNodes,
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    route: TerrainRoute?,
    meshLinks: List<TerrainLink>,
    picked: List<Long>,
    flightRef: FlightRef,
    buildDispatcher: CoroutineDispatcher,
): State<TableNodes> {
    val key = remember(nodes, ground) { nodeLayerKey(nodes, ground.circle) }
    val pinned = remember(waypoints, ground) { waypointKey(waypoints, ground.circle) }
    // The latest of what is wanted, read again after each wait.
    val wanted by rememberUpdatedState(WantedNodes(key, pinned, route, meshLinks, picked))
    return produceState(first, ground, first) {
        snapshotFlow { wanted }
            .collect { latest ->
                // Read from the markers the new layer draws: a pick it pushes past the cut keeps its chip.
                val keepOf = { w: WantedNodes ->
                    picksOutsideCut(w.picked, nodeMarkers(ground.geometry, w.key, ground.circle))
                }
                if (!latest.differsFrom(value, keepOf(latest), ground.cellMeters)) return@collect
                delay(NODE_LAYER_SETTLE_MS)
                val target = wanted
                val keep = keepOf(target)
                if (!target.differsFrom(value, keep, ground.cellMeters)) return@collect
                val built =
                    withContext(buildDispatcher) {
                        val layers =
                            nodeLayers(ground.geometry, target.key, ground.circle, target.route, keep, target.meshLinks)
                        val pins = waypointLayer(ground.geometry, target.waypoints, ground.circle)
                        tableNodes(layers, pins, target.key, target.waypoints, target.route, keep, target.meshLinks)
                    }
                // The last suspension before the swap, so a comet sent while the layer was built lands first.
                val flight = flightRef.flight
                var last = 0L
                awaitNoFlight({ flight?.isFlying == true }, flight?.longestFlight ?: 0.0) {
                    val now = withFrameNanos { it }
                    val dt = if (last == 0L) 0.0 else (now - last) / NANOS_PER_SECOND
                    last = now
                    dt
                }
                value = built
            }
    }
}

/** One white pixel: the image a vertex-colored layer is drawn with, since [terrainGlb] always drapes one. */
private fun whitePng(): ByteArray {
    val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
    return ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
        out.toByteArray()
    }
}

/** One comet on the phone's table: [CometPath] says where its head is, the frame loop moves [node] there. */
private class ArComet(val path: CometPath) {
    val colorKey: Rgb = path.color
    var node: Node? = null
    private var elapsed = IDLE

    val isFlying: Boolean
        get() = elapsed >= 0

    fun send() {
        if (!isFlying) elapsed = 0.0
    }

    fun step(dt: Double) {
        val n = node?.takeIf { isFlying } ?: return
        val pose = path.at(elapsed)
        elapsed += dt
        if (pose == null) {
            elapsed = IDLE
            n.isVisible = false
            return
        }
        n.position = Position(pose.position.x, pose.position.y, pose.position.z)
        n.quaternion = towards(pose.direction.x, pose.direction.y, pose.direction.z)
        n.isVisible = true
    }

    private companion object {
        const val IDLE = -1.0
    }
}

/**
 * The comets of [TerrainComets], timed by ARCore's frames: one flies in along a node's link each time the radio hears
 * it, a trace route's pair take turns, and with [demo] each link sends one in turn, as for made-up nodes.
 */
private class CometFlight(parts: TableNodes, private val demo: Boolean) {
    private val enabled = ValueAnimator.areAnimatorsEnabled()
    private val links = parts.links.mapValues { ArComet(it.value) }
    private val route = parts.routes.map(::ArComet)
    val comets: List<ArComet> = if (enabled) links.values + route else emptyList()

    /** Whether any comet is in the air. */
    val isFlying: Boolean
        get() = comets.any { it.isFlying }

    /** Seconds the longest of the comets takes to land. */
    val longestFlight: Double = comets.maxOfOrNull { it.path.duration } ?: 0.0
    private var last = 0L
    private var resting = 0.0
    private var next = 0
    private var demoClock = 0.0
    private var demoNext = 0

    fun heard(node: Long) {
        if (enabled) links[node]?.send()
    }

    fun step(timestampNanos: Long) {
        if (!enabled) return
        val dt = if (last == 0L) 0.0 else ((timestampNanos - last) / NANOS_PER_SECOND).coerceIn(0.0, MAX_STEP)
        last = timestampNanos
        comets.forEach { it.step(dt) }
        if (route.isNotEmpty() && route.none { it.isFlying }) {
            resting += dt
            if (next > 0 || resting >= ROUTE_REST) {
                route[next].send()
                next = (next + 1) % route.size
                resting = 0.0
            }
        }
        if (demo && links.isNotEmpty()) {
            demoClock += dt
            if (demoClock >= DEMO_GAP) {
                demoClock = 0.0
                links.values.elementAt(demoNext++ % links.size).send()
            }
        }
    }
}

/** The rotation that turns +z toward (x, y, z), which is the way a comet's mesh points. */
private fun towards(x: Float, y: Float, z: Float): Quaternion {
    val length = sqrt(x * x + y * y + z * z)
    if (length < 1e-6f) return Quaternion()
    val bx = x / length
    val by = y / length
    val bz = z / length
    // Half-way between +z and b: axis +z × b, angle from their dot product.
    val w = 1f + bz
    return if (w < 1e-6f) {
        Quaternion(0f, 1f, 0f, 0f)
    } else {
        val q = Quaternion(-by, bx, 0f, w)
        val n = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        Quaternion(q.x / n, q.y / n, q.z / n, q.w / n)
    }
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

/** A link being checked: its rod on the ground, its side view over the middle. */
private class TableLink(val glb: ByteArray?, val panel: Bitmap, val above: Vec3)

private fun linkFor(
    ground: TableGround,
    parts: TableNodes,
    picked: List<Long>,
    labels: LinkPanelText,
    frequencyMHz: Double,
): TableLink? {
    val markers = picked.mapNotNull(parts.markers::get)
    if (picked.size != 2 || markers.size != 2) return null
    val (a, b) = markers
    val profile = linkProfile(ground.geometry, a.node.coordinate, b.node.coordinate, mastOf(a), mastOf(b), frequencyMHz)
    val glb = linkMeshData(profile)?.let { terrainGlb(it, whitePng(), "image/png") }
    val panel = LinkPanel.draw(a.node.shortName, b.node.shortName, profile, labels)
    val above = Vec3((a.top.x + b.top.x) / 2, max(a.top.y, b.top.y) + PANEL_LIFT, (a.top.z + b.top.z) / 2)
    return TableLink(glb, panel, above)
}

/** A relay being considered: its mast and links, and its card above it. */
private class TableRelay(val glb: ByteArray, val panel: Bitmap, val above: Vec3)

private suspend fun relayFor(
    ground: TableGround,
    parts: TableNodes,
    at: LatLon,
    labels: LinkPanelText,
    frequencyMHz: Double,
): TableRelay {
    val context = currentCoroutineContext()
    val plan =
        relayPlan(ground.geometry, parts.markers.values, at, RELAY_MAST_METERS, frequencyMHz) {
            context.ensureActive()
            mastOf(it)
        }
    context.ensureActive()
    val glb = terrainGlb(relayMeshData(plan), whitePng(), "image/png")
    context.ensureActive()
    val panel = RelayPanel.draw(plan, RELAY_MAST_METERS, frequencyMHz, labels)
    return TableRelay(glb, panel, Vec3(plan.top.x, plan.top.y + RELAY_PANEL_LIFT, plan.top.z))
}

/**
 * Where a tap's ray meets the ground on the table, as a coordinate: the ray is brought into the table's own frame and
 * intersected with the rendered surface triangles, excluding the skirt and bezel.
 */
@Suppress("ReturnCount")
private fun groundAt(
    frame: Frame,
    table: Node,
    geometry: SpatialTerrainGeometry,
    x: Float,
    y: Float,
    viewport: IntSize,
): LatLon? {
    if (viewport == IntSize.Zero || table.isDestroyed || !table.isVisible) return null
    val view = FloatArray(16)
    val projection = FloatArray(16)
    val viewProjection = FloatArray(16)
    val inverse = FloatArray(16)
    frame.camera.getViewMatrix(view, 0)
    frame.camera.getProjectionMatrix(projection, 0, 0.05f, 100f)
    android.opengl.Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    if (!android.opengl.Matrix.invertM(inverse, 0, viewProjection, 0)) return null
    val ndcX = x / viewport.width * 2f - 1f
    val ndcY = 1f - y / viewport.height * 2f
    fun unproject(z: Float): Float3? {
        val out = FloatArray(4)
        android.opengl.Matrix.multiplyMV(out, 0, inverse, 0, floatArrayOf(ndcX, ndcY, z, 1f), 0)
        if (out[3] == 0f) return null
        val world = Float4(out[0] / out[3], out[1] / out[3], out[2] / out[3], 1f)
        val local = table.worldToLocal * world
        return Float3(local.x, local.y, local.z)
    }
    val near = unproject(-1f) ?: return null
    val far = unproject(1f) ?: return null
    return terrainHit(geometry, Vec3(near.x, near.y, near.z), Vec3(far.x, far.y, far.z))
}

/** Towers and routers stand higher than a radio in a pocket; the snapshot carries no antenna height of its own. */
private fun mastOf(marker: NodeMarker): Double = if (marker.node.isInfrastructure) TOWER_MAST_METERS else MAST_METERS

/** The connected radio and the node farthest from it: the link the debug switch below starts with. */
private fun defaultLink(parts: TableNodes): List<Long> {
    val own = parts.markers.values.firstOrNull { it.node.isConnectedRadio } ?: return emptyList()
    val far =
        parts.markers.values
            .filter { it !== own }
            .maxByOrNull { (it.foot.x - own.foot.x).let { d -> d * d } + (it.foot.z - own.foot.z).let { d -> d * d } }
    return far?.let { listOf(own.node.id, it.node.id) }.orEmpty()
}

/**
 * The chip under a tap, by where each chip is on screen this frame: a billboard is a few millimeters of quad, too thin
 * a target for a ray, so the nearest within a finger's reach wins.
 */
private fun chipAt(
    frame: Frame,
    chips: Map<Long, Node>,
    x: Float,
    y: Float,
    viewport: IntSize,
    picked: List<Long>,
): Long? {
    if (viewport == IntSize.Zero) return null
    val view = FloatArray(16)
    val projection = FloatArray(16)
    val viewProjection = FloatArray(16)
    frame.camera.getViewMatrix(view, 0)
    frame.camera.getProjectionMatrix(projection, 0, 0.05f, 100f)
    android.opengl.Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    val clip = FloatArray(4)
    val distances = mutableListOf<Pair<Long, Float>>()
    for ((id, node) in chips.filterValues { !it.isDestroyed && it.isVisible }) {
        val p = node.worldPosition
        android.opengl.Matrix.multiplyMV(clip, 0, viewProjection, 0, floatArrayOf(p.x, p.y, p.z, 1f), 0)
        if (clip[3] <= 0f || clip[2] !in -clip[3]..clip[3]) continue
        val sx = (clip[0] / clip[3] + 1f) / 2f * viewport.width
        val sy = (1f - clip[1] / clip[3]) / 2f * viewport.height
        val d = (sx - x) * (sx - x) + (sy - y) * (sy - y)
        distances += id to d
    }
    return nearestChip(distances, picked, TAP_REACH_PX * TAP_REACH_PX)
}

/** `log.tag.MeshArLink DEBUG`, on top of the table hook, opens with a link already checked. */
private fun picksLinkAtLaunch(context: Context): Boolean =
    opensArTableAtLaunch(context) && Log.isLoggable("MeshArLink", Log.DEBUG)

private const val MAST_METERS = 2.0
private const val TOWER_MAST_METERS = 10.0
private const val PANEL_WIDTH = 0.42f
private const val PANEL_LIFT = 0.16f
private const val RELAY_MAST_METERS = 10.0
private const val RELAY_PANEL_WIDTH = 0.34f
private const val RELAY_PANEL_LIFT = 0.14f
private const val PICKED_SCALE = 1.35f
private const val TAP_REACH_PX = 120f
private const val DEFAULT_TABLE_METERS = 0.5f
private const val MIN_TABLE_METERS = 0.15f
private const val MAX_TABLE_METERS = 2f
private const val YAW_DEGREES_PER_PX = 0.25f
private const val TABLE_LIFT = 0.02f
private const val PHONE_CHIP_SCALE = 1.8f
private const val MAX_LINK_COMETS = 24
private const val NANOS_PER_SECOND = 1_000_000_000.0
private const val MAX_STEP = 0.1
private const val ROUTE_REST = 1.5
private const val DEMO_GAP = 1.2
