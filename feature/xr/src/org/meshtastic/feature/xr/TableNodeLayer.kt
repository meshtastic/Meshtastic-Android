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
@file:Suppress("MagicNumber")

package org.meshtastic.feature.xr

import android.animation.ValueAnimator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.Space
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelMotion
import org.meshtastic.feature.map.terrain.spatial.Vec3

/**
 * Once per frame, steps the wheel's ease and coast and turns the entity to match, and moves the comets. A node whose
 * last-heard time has changed since the last look sends its comet in.
 */
@Composable
internal fun TableFrames(
    stage: TableStage?,
    ground: Ground?,
    nodeLayer: NodeLayer?,
    motion: SpatialWheelMotion,
    nodes: List<SpatialNodeSnapshot>,
    demo: Boolean,
) {
    // A new layer is handed over without restarting the loop, which would drop a frame of the wheel's coast.
    val layer by rememberUpdatedState(nodeLayer)
    LaunchedEffect(stage) {
        val table = stage ?: return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.0 else (now - last) / NANOS_PER_SECOND
                last = now
                val turned = motion.step(dt)
                if (turned && !table.isGone) {
                    table.wheel.setPose(Pose(Vector3.Zero, yawRotation(motion.shown)))
                    layer?.faceFront(motion.shown)
                }
                table.followRoot()
                layer?.comets?.step(dt, demo)
            }
        }
    }
    val heard = remember(ground) { HashMap<Long, Int>() }
    // After each composition rather than in a coroutine: it only compares times, and a change sends a comet.
    SideEffect {
        for (node in nodes) {
            val before = heard.put(node.id, node.lastHeard)
            if (before != null && before != node.lastHeard) layer?.comets?.heard(node.id)
        }
    }
}

/**
 * Puts the node layer for [ground] on [stage]'s wheel, and swaps it for a new one when what it shows has changed: right
 * away the first time, later after [NODE_LAYER_SETTLE_MS] and a gap between comets, so a stream of updates is one
 * redraw and no comet is cut short. The ground stays as it is.
 */
@Composable
@Suppress("LongParameterList")
internal fun NodeEntities(
    stage: TableStage?,
    session: Session,
    ground: Ground?,
    nodes: List<SpatialNodeSnapshot>,
    waypoints: List<SpatialWaypointSnapshot>,
    lines: NodeLines,
    motion: SpatialWheelMotion,
    buildDispatcher: CoroutineDispatcher,
    onLayer: (NodeLayer?) -> Unit,
) {
    val layerChanged by rememberUpdatedState(onLayer)
    val fontScale by rememberUpdatedState(LocalDensity.current.fontScale)
    val key = remember(nodes, ground?.circle) { ground?.let { nodeLayerKey(nodes, it.circle) }.orEmpty() }
    val pins = remember(waypoints, ground?.circle) { ground?.let { waypointKey(waypoints, it.circle) }.orEmpty() }
    // The latest of what is wanted, read again after each wait.
    val wanted by rememberUpdatedState(Wanted(key, pins, lines))
    LaunchedEffect(stage, ground) {
        val table = stage ?: return@LaunchedEffect
        val base = ground ?: return@LaunchedEffect
        // Chip images by name and color, so a swap draws only the chips it did not have.
        val chipGlbs = HashMap<Pair<String, Rgb>, ByteArray>()
        var drawn: DrawnNodes? = null
        try {
            snapshotFlow { wanted }
                .collect { first ->
                    var target = first
                    val before = drawn
                    if (before != null) {
                        if (!target.differsFrom(before, base.cellMeters)) return@collect
                        delay(NODE_LAYER_SETTLE_MS)
                        target = wanted
                        if (!target.differsFrom(before, base.cellMeters)) return@collect
                    }
                    val wantedNow = target
                    val (layers, pins) =
                        withContext(buildDispatcher) {
                            wantedNow.nodeLayersOn(base) to
                                waypointLayer(base.geometry, wantedNow.waypoints, base.circle)
                        }
                    val chipModels = ArrayList<Pair<ChipSpec, GltfModel>>()
                    var made = false
                    try {
                        val specs =
                            layers.chips.map { ChipSpec(it.name, it.color, it.at) } +
                                pins.chips.map { ChipSpec(it.label, WAYPOINT_COLOR, it.at) }
                        val quad = chipMeshData()
                        for (chip in specs) {
                            val glb =
                                chipGlbs.getOrPut(chip.label to chip.color) {
                                    val png = withContext(buildDispatcher) { ChipImage.draw(chip.label, chip.color) }
                                    terrainGlb(quad, png, "image/png", cutout = true)
                                }
                            chipModels += chip to GltfModel.create(session, glb, "chip")
                        }
                        // The last suspension before the hand-over, so a comet sent while the layer was made lands.
                        val comets = before?.layer?.comets
                        var last = 0L
                        awaitNoFlight({ comets?.isFlying == true }, comets?.longestFlight ?: 0.0) {
                            val now = withFrameNanos { it }
                            val dt = if (last == 0L) 0.0 else (now - last) / NANOS_PER_SECOND
                            last = now
                            dt
                        }
                        made = true
                    } finally {
                        // A cancel part way leaves models with nothing to close them.
                        if (!made) chipModels.forEach { it.second.close() }
                    }
                    // Nothing suspends from here to the hand-over: a cancel in between would leave entities with
                    // nothing to dispose them. The new layer is up before the old one comes off.
                    val layer = createNodeLayer(session, table, layers, pins, chipModels, motion.shown, fontScale)
                    val shown = table.showNodes {
                        layer.retire()
                        destroy(layer.entities, layer.meshes)
                        chipModels.forEach { it.second.close() }
                    }
                    drawn = DrawnNodes(target, layer, shown)
                    layerChanged(layer)
                }
        } finally {
            layerChanged(null)
            drawn?.let { table.clearNodes(it.shown) }
        }
    }
}

/** What the node layers are to show: the nodes and waypoints in view, and the trace route over the nodes. */
private data class Wanted(
    val key: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val lines: NodeLines,
) {
    /** The node layers for this, standing on [base]. */
    fun nodeLayersOn(base: Ground) =
        nodeLayers(base.geometry, key, base.circle, lines.route, meshLinks = lines.meshLinks)

    fun differsFrom(drawn: DrawnNodes, cellMeters: Double) = lines != drawn.wanted.lines ||
        waypoints != drawn.wanted.waypoints ||
        layersStale(drawn.wanted.key, key, cellMeters)
}

/** The lines drawn between nodes: the trace route, and the direct links from Neighbor Info reports. */
internal data class NodeLines(val route: TerrainRoute?, val meshLinks: List<TerrainLink>)

/** The node layer on the table, what it was drawn from, and the token that takes it off again. */
private class DrawnNodes(val wanted: Wanted, val layer: NodeLayer, val shown: Any)

/** A chip to draw: its text and color, and where it stands on the wheel. */
private class ChipSpec(val label: String, val color: Rgb, val at: Vec3)

/** A chip's entity and where it stands on the wheel. */
internal class ChipEntity(val entity: Entity, val at: Vector3)

/** What one build of the nodes put on the wheel: pins, chips and comets. */
internal class NodeLayer(
    val entities: List<Entity>,
    val meshes: List<CustomMesh>,
    val comets: TerrainComets?,
    private val chips: List<ChipEntity>,
) {
    private var retired = false

    /** Called before the entities are taken out of the scene: the frame loop can hold this a frame longer. */
    fun retire() {
        retired = true
        comets?.retire()
    }

    /** Turns each chip against the wheel, which is [yaw] round, so it faces the front whichever way the map is. */
    fun faceFront(yaw: Float) {
        if (retired) return
        val against = yawRotation(-yaw)
        for (chip in chips) chip.entity.setPose(Pose(chip.at, against))
    }
}

private fun createNodeLayer(
    session: Session,
    table: TableStage,
    nodes: NodeLayers,
    waypoints: WaypointLayer,
    chipModels: List<Pair<ChipSpec, GltfModel>>,
    yaw: Float,
    fontScale: Float,
): NodeLayer {
    val material = table.material
    val meshes = listOfNotNull(nodes.mesh, waypoints.mesh, waypoints.fences).map { createMesh(session, it) }
    val drawn = meshes.map { MeshEntity.create(session, it, listOf(material), 0, Pose.Identity, table.wheel) }
    val against = yawRotation(-yaw)
    val glyph = CHIP_HALF_HEIGHT * 2f * ChipImage.TEXT_SHARE * table.wheel.getScale(Space.REAL_WORLD)
    val grow = labelScale(glyph, TABLE_VIEWING_METERS, fontScale)
    val chips = chipModels.map { (chip, model) ->
        // Grown about its middle, so raised by the growth to keep its bottom clear of the pin.
        val at = Vector3(chip.at.x, chip.at.y + CHIP_HALF_HEIGHT * (grow - 1f), chip.at.z)
        val entity = GltfModelEntity.create(session, model, Pose(at, against), table.wheel)
        entity.setScale(grow)
        ChipEntity(entity, at)
    }
    // Nothing flies with animations turned off in the system settings.
    val comets = if (ValueAnimator.areAnimatorsEnabled()) createComets(session, nodes, table.wheel, material) else null
    return NodeLayer(
        comets?.entities.orEmpty() + chips.map { it.entity } + drawn,
        meshes + comets?.meshes.orEmpty(),
        comets?.comets,
        chips,
    )
}

/** The comets, their entities and the one mesh each color of comet shares. */
private class CometEntities(val comets: TerrainComets, val entities: List<Entity>, val meshes: List<CustomMesh>)

/** A hidden comet on the wheel for each link, the first [MAX_LINK_COMETS] of them, and each way of the trace route. */
private fun createComets(
    session: Session,
    nodes: NodeLayers,
    wheel: Entity,
    material: KhronosUnlitMaterial,
): CometEntities {
    val meshes = HashMap<Rgb, CustomMesh>()
    val entities = ArrayList<Entity>()
    fun comet(path: CometPath): Comet {
        val mesh = meshes.getOrPut(path.color) { createMesh(session, cometMeshData(path.color)) }
        val entity = MeshEntity.create(session, mesh, listOf(material), 0, Pose.Identity, wheel)
        entity.setEnabled(false)
        entities += entity
        return Comet(path, entity)
    }
    val links = nodes.links.entries.take(MAX_LINK_COMETS).associate { it.key to comet(it.value) }
    return CometEntities(TerrainComets(links, nodes.routes.map(::comet)), entities, meshes.values.toList())
}

private const val MAX_LINK_COMETS = 24

/** How long a changed node layer waits for more changes before it is drawn again. */
internal const val NODE_LAYER_SETTLE_MS = 1_000L
private const val NANOS_PER_SECOND = 1_000_000_000.0
