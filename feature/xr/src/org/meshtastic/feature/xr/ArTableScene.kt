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

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.google.ar.core.Config
import com.google.ar.core.Plane
import io.github.sceneview.NodeScope
import io.github.sceneview.ar.ARCoachingOverlay
import io.github.sceneview.ar.ARSceneScope
import io.github.sceneview.ar.ARSceneView
import io.github.sceneview.ar.PlacementReticleVisual
import io.github.sceneview.ar.node.ARCameraNode
import io.github.sceneview.ar.rememberARCameraNode
import io.github.sceneview.ar.rememberArGuidanceState
import io.github.sceneview.ar.reticlePhaseFor
import io.github.sceneview.ar.scene.SceneUnderstanding
import io.github.sceneview.loaders.MaterialLoader
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.node.Node
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberOnGestureListener
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_gestures
import org.meshtastic.feature.map.terrain.spatial.HeardTracker
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry

/** What the phone's table draws over the ground besides the models: the node layer, the picks and the two cards. */
internal class ArTableOverlay(
    val parts: TableNodes,
    val livePicked: List<Long>,
    val chipNodes: MutableMap<Long, Node>,
    val flight: CometFlight,
    val link: TableLink?,
    val relay: TableRelay?,
)

/** The camera, the reticle until the table is down, then the table on its anchor. */
@Composable
internal fun TableScene(
    built: TableBuild.Ready,
    inputs: LiveNodeInputs,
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
    val yaw = rememberSaveable { mutableFloatStateOf(0f) }
    val meters = rememberSaveable { mutableFloatStateOf(DEFAULT_TABLE_METERS) }
    val state = remember { ArTableState(yaw, meters) }
    val context = LocalContext.current
    val ground = built.ground
    // Two chips tapped in turn make a link to check; a third starts a new one.
    var picked by
        remember(ground) { mutableStateOf(if (picksLinkAtLaunch(context)) defaultLink(built.nodes) else emptyList()) }
    val flightRef = remember { FlightRef() }
    val parts by rememberLiveNodes(ground, built.nodes, inputs.withPicked(picked), flightRef, buildDispatcher)
    val livePicked = remember(picked, parts) { livePicks(picked, parts.markers.keys) }
    // Keyed on the two picked nodes as they are drawn, not on the whole layer: a refresh that leaves them alone leaves
    // the panel alone.
    val pickedNodes = livePicked.mapNotNull { parts.markers[it]?.node }
    val link =
        remember(ground, pickedNodes, labels, frequencyMHz) { linkFor(ground, parts, livePicked, labels, frequencyMHz) }
    // A long press on the ground stands a relay there that is only being considered, and checks it against every node.
    var relayAt by remember(ground) { mutableStateOf<LatLon?>(null) }
    val relay = rememberRelay(ground, parts, relayAt, labels, frequencyMHz, buildDispatcher)
    val flight = remember(parts) { CometFlight(parts, demo) }
    SideEffect { flightRef.flight = flight }
    val heard = remember(ground) { HeardTracker() }
    LaunchedEffect(inputs.nodes, flight) { heard.heardAgain(inputs.nodes).forEach(flight::heard) }
    val overlay = ArTableOverlay(parts, livePicked, remember(parts) { HashMap() }, flight, link, relay)
    val models = rememberTableModels(modelLoader, ground, parts, flight, link, relay)
    val autoPlace = remember(context) { opensArTableAtLaunch(context) && Log.isLoggable("MeshArPlace", Log.DEBUG) }
    val gestures =
        rememberTableGestures(state, overlay, ground.geometry, onPick = { picked = it }, onRelay = { relayAt = it })

    Box(Modifier.fillMaxSize()) {
        ARSceneView(
            modifier = Modifier.fillMaxSize().onSizeChanged { state.viewport = it },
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
            sceneUnderstanding = SceneUnderstanding(occlusion = false, planeVisualization = !state.placed),
            onSessionUpdated = { session, frame -> state.onFrame(session, frame, flight, autoPlace) },
            onGestureListener = gestures,
        ) {
            Reticle(state, materialLoader)
            TableContent(state, overlay, models, cameraNode)
        }
        TableGuidance(state)
    }
}

/** The live node inputs with [picked] as the picks. */
private fun LiveNodeInputs.withPicked(picked: List<Long>) = LiveNodeInputs(nodes, waypoints, route, meshLinks, picked)

/** The relay at [at] once it is checked, null while it is checked or with none; its card is freed when it goes. */
@Composable
private fun rememberRelay(
    ground: TableGround,
    parts: TableNodes,
    at: LatLon?,
    labels: LinkPanelText,
    frequencyMHz: Double,
    buildDispatcher: CoroutineDispatcher,
): TableRelay? {
    val relayState =
        remember(ground, parts, at, labels, buildDispatcher, frequencyMHz) { mutableStateOf<TableRelay?>(null) }
    LaunchedEffect(relayState) {
        val point = at ?: return@LaunchedEffect
        var builtRelay: TableRelay? = null
        try {
            // Assign inside withContext so cancellation on return cannot orphan the bitmap.
            withContext(buildDispatcher) { builtRelay = relayFor(ground, parts, point, labels, frequencyMHz) }
            relayState.value = builtRelay
            awaitCancellation()
        } finally {
            relayState.value = null
            builtRelay?.panel?.recycle()
        }
    }
    return relayState.value
}

/** A tap picks a chip or moves the table, a long press stands a relay, a drag turns it and a pinch sizes it. */
@Composable
private fun rememberTableGestures(
    state: ArTableState,
    overlay: ArTableOverlay,
    geometry: SpatialTerrainGeometry,
    onPick: (List<Long>) -> Unit,
    onRelay: (LatLon) -> Unit,
) = run {
    val haptic = LocalHapticFeedback.current
    val now by rememberUpdatedState(overlay)
    val shape by rememberUpdatedState(geometry)
    val pick by rememberUpdatedState(onPick)
    val stand by rememberUpdatedState(onRelay)
    rememberOnGestureListener(
        onSingleTapConfirmed = { event, _ ->
            val frame = state.latestFrame?.takeIf { state.isTracking }
            val chip =
                frame
                    ?.takeIf { state.placed }
                    ?.let {
                        chipAt(it, now.chipNodes, event.x, event.y, state.viewport, now.livePicked)
                    }
            val picks = now.livePicked
            if (chip != null) {
                pick(if (picks.size == 1 && picks[0] != chip) picks + chip else listOf(chip))
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else if (frame != null) {
                deskPlacementHit(frame, event.x, event.y)?.let { hit ->
                    state.anchor = hit.createAnchor()
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        },
        onLongPress = { event, _ ->
            val frame = state.latestFrame
            val node = state.table
            if (state.isTracking && state.placed && frame != null && node != null) {
                groundAt(frame, node, shape, event.x, event.y, state.viewport)?.let {
                    stand(it)
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        },
        onScroll = { _, event, _, distance ->
            if (state.placed && state.isTracking && event.pointerCount == 1) {
                state.yawDegrees -= distance.x * YAW_DEGREES_PER_PX
            }
        },
        onScale = { detector, _, _ ->
            if (state.placed && state.isTracking) {
                state.tableMeters =
                    (state.tableMeters * detector.scaleFactor).coerceIn(MIN_TABLE_METERS, MAX_TABLE_METERS)
            }
        },
    )
}

@Composable
private fun ARSceneScope.Reticle(state: ArTableState, materialLoader: MaterialLoader) {
    if (state.placed || !state.isTracking || state.viewport == IntSize.Zero) return
    PlacementReticle(
        xPx = state.viewport.width / 2f,
        yPx = state.viewport.height / 2f,
        predicate = { (it.trackable as? Plane)?.type == Plane.Type.HORIZONTAL_UPWARD_FACING },
        onHitResultChanged = { hit -> state.reticlePhase = reticlePhaseFor(hasHit = hit != null) },
    ) {
        PlacementReticleVisual(materialLoader = materialLoader, phase = state.reticlePhase)
    }
}

@Composable
private fun ARSceneScope.TableContent(
    state: ArTableState,
    overlay: ArTableOverlay,
    models: TableModels,
    cameraNode: ARCameraNode,
) {
    val placedAnchor = state.anchor ?: return
    key(placedAnchor) {
        AnchorNode(anchor = placedAnchor, apply = { isEditable = false }) {
            // The model is a unit square, so its scale is the table's width in meters. It is lifted by the depth of
            // its skirt, so the plate stands on the surface rather than in it.
            Node(rotation = Rotation(y = state.yawDegrees), scale = Scale(state.tableMeters)) {
                Node(position = Position(y = TABLE_LIFT), apply = { state.table = this }) {
                    (models.ground + models.layer).forEach { ModelNode(modelInstance = it) }
                    Chips(overlay, cameraNode)
                    Cards(overlay, models, cameraNode, state.tableMeters)
                    if (models.comets.size == overlay.flight.comets.size) {
                        overlay.flight.comets.forEachIndexed { i, comet ->
                            CometNode(models.comets[i]) { comet.node = it }
                        }
                    }
                }
            }
        }
    }
}

/** The chips over the pins; the waypoints' are display only, so no tap, link or relay reaches them. */
@Composable
private fun NodeScope.Chips(overlay: ArTableOverlay, cameraNode: ARCameraNode) {
    val parts = overlay.parts
    val chips = parts.chips
    // Keyed on the layer too: a refresh makes new chips, whose nodes must be made anew so `apply` runs and hands them
    // to the new `chipNodes`.
    chips.waypoints.forEach { chip ->
        key(parts, chip.id) {
            BillboardNode(
                bitmap = chip.bitmap,
                widthMeters = chips.width,
                position = Position(chip.at[0], chip.at[1] + chips.lift, chip.at[2]),
                cameraPositionProvider = { cameraNode.worldPosition },
            )
        }
    }
    chips.nodes.forEach { chip ->
        key(parts, chip.id) {
            BillboardNode(
                bitmap = chip.bitmap,
                widthMeters = chips.width,
                scale = Scale(if (chip.id in overlay.livePicked) PICKED_SCALE else 1f),
                position = Position(chip.at[0], chip.at[1] + chips.lift, chip.at[2]),
                cameraPositionProvider = { cameraNode.worldPosition },
                apply = { overlay.chipNodes[chip.id] = this },
            )
        }
    }
}

/** The relay's mast and card and the link's rod and side view, each card sized to read at the user's font scale. */
@Composable
private fun NodeScope.Cards(
    overlay: ArTableOverlay,
    models: TableModels,
    cameraNode: ARCameraNode,
    tableMeters: Float,
) {
    val fontScale = LocalDensity.current.fontScale
    val relay = overlay.relay
    if (relay != null && models.relay.isNotEmpty()) {
        models.relay.forEach { ModelNode(modelInstance = it) }
        BillboardNode(
            bitmap = relay.panel,
            widthMeters = cardWidth(RELAY_PANEL_WIDTH, RelayPanel.WIDTH, tableMeters, fontScale),
            position = Position(relay.above.x, relay.above.y, relay.above.z),
            cameraPositionProvider = { cameraNode.worldPosition },
        )
    }
    val link = overlay.link ?: return
    models.link.forEach { ModelNode(modelInstance = it) }
    BillboardNode(
        bitmap = link.panel,
        widthMeters = cardWidth(PANEL_WIDTH, LinkPanel.WIDTH, tableMeters, fontScale),
        position = Position(link.above.x, link.above.y, link.above.z),
        cameraPositionProvider = { cameraNode.worldPosition },
    )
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

/** The coaching overlay until the table is down, and the gesture hint. */
@Composable
private fun TableGuidance(state: ArTableState) {
    val guidance =
        rememberArGuidanceState(
            cameraReady = state.cameraReady,
            isTracking = state.isTracking,
            surfaceFound = state.surfaceFound,
            trackingFailureReason = null,
        )
    Box(Modifier.fillMaxSize()) {
        if (!state.placed) ARCoachingOverlay(guidance)
        Text(
            stringResource(Res.string.xr_table_gestures),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier =
            Modifier.align(Alignment.TopCenter)
                .safeDrawingPadding()
                .padding(start = 76.dp, end = 16.dp, top = 16.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface.copy(alpha = HINT_ALPHA))
                .padding(8.dp),
        )
    }
}

private const val PANEL_WIDTH = 0.42f
private const val RELAY_PANEL_WIDTH = 0.34f
private const val PICKED_SCALE = 1.35f
private const val DEFAULT_TABLE_METERS = 0.5f
private const val MIN_TABLE_METERS = 0.15f
private const val MAX_TABLE_METERS = 2f
private const val YAW_DEGREES_PER_PX = 0.25f
private const val TABLE_LIFT = 0.02f
private const val HINT_ALPHA = 0.9f
