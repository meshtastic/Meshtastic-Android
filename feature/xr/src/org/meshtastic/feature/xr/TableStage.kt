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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.BoundingBox
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.runtime.math.Vector4
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.InputEvent
import androidx.xr.scenecore.InteractableComponent
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.MeshSubsetTopology
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.VertexAttribute
import androidx.xr.scenecore.VertexAttributeType
import androidx.xr.scenecore.VertexLayout
import androidx.xr.scenecore.scene
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialVolumeFit
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelDrag
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelLayout
import org.meshtastic.feature.map.terrain.spatial.SpatialWheelMotion
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.toVec3
import org.meshtastic.feature.xr.scene.unlitMaterialOrNull
import org.meshtastic.feature.xr.table.TableRay
import java.util.concurrent.Executor
import kotlin.math.PI

/**
 * The table itself, which stays where the user put it while the ground on it is rebuilt: the root with its grab bar,
 * the plate the wheel is turned by, the wheel everything on the ground turns with, and the material they all share.
 *
 * @param rootScale the root's scale in the main panel's units
 */
internal class TableStage(
    val root: Entity,
    val wheel: Entity,
    val material: KhronosUnlitMaterial,
    val rootScale: Float,
    private val plate: Plate,
    private val handle: CustomMesh,
    val grab: TableGrab = TableGrab(),
) {
    /** Each hand's ray on the plate, with the wheel's yaw as it fell. */
    val plateHits: SharedFlow<PlateHit> = plate.hits

    /** Puts the controls where the root is now; set while they are up. */
    var placeControls: (() -> Unit)? = null
    private var rootPose: Pose? = null
    private val home = root.parent

    /** The root's pose in the main panel's frame, as of now. */
    fun currentRootPose(): Pose = root.poseIn(home).also { rootPose = it }

    /** The system moves the root without telling the app, so each frame asks where it is and moves the controls. */
    fun followRoot() {
        if (isGone) return
        if (root.poseIn(home) != rootPose) placeControls?.invoke()
    }

    private var ground: (() -> Unit)? = null
    private var nodes: (() -> Unit)? = null

    /** The nodes as the layer on the table draws them, up to a ground cell behind where they are now. */
    var shownNodes: List<SpatialNodeSnapshot> = emptyList()
        private set

    /** Set once the table is out of the scene: the frame loop can hold it a frame longer and must not turn it. */
    var isGone = false
        private set

    private val hung = ArrayList<Entity>()

    /** Takes on an entity that goes with the table, so it goes before the root does if nothing lets it go sooner. */
    fun hang(entity: Entity) {
        hung += entity
    }

    fun letGo(entity: Entity) {
        if (hung.remove(entity)) destroy(listOf(entity), emptyList())
    }

    /** Puts a new ground on the table in place of any there. [remove] takes it off again. */
    fun show(remove: () -> Unit): Any {
        clear()
        ground = remove
        return remove
    }

    /** Takes the ground off, [shown] alone when given: a build that was replaced must not take off its successor. */
    fun clear(shown: Any? = null) {
        val remove = ground ?: return
        if (shown != null && shown !== remove) return
        ground = null
        // The pins stand on this ground: they go before it does.
        clearNodes()
        remove()
    }

    /**
     * Puts a new node layer on the table, drawn from [shown], and takes the one it replaces off once the new one is
     * there, so the table is never without. [remove] takes it off again.
     */
    fun showNodes(shown: List<SpatialNodeSnapshot>, remove: () -> Unit): Any {
        val replaced = nodes
        nodes = remove
        shownNodes = shown
        replaced?.invoke()
        return remove
    }

    /** Takes the node layer off, [shown] alone when given: one that was replaced must not take off its successor. */
    fun clearNodes(shown: Any? = null) {
        val remove = nodes ?: return
        if (shown != null && shown !== remove) return
        nodes = null
        shownNodes = emptyList()
        remove()
    }

    /** The nodes first, then the ground: the native side aborts if the material goes while an entity still holds it. */
    fun dispose() {
        isGone = true
        clearNodes()
        clear()
        destroy(hung.toList(), emptyList())
        hung.clear()
        destroy(listOf(plate.entity, wheel, root), listOf(plate.mesh, handle))
        material.close()
    }
}

/**
 * Null until the table is in the scene, and [onTable] is told its root while it is. It is made once, not with each
 * ground, so a rebuild leaves it where it is.
 */
@Composable
internal fun rememberTableStage(
    session: Session,
    host: WallScreen?,
    motion: SpatialWheelMotion,
    tipped: Boolean,
    description: String,
    onTable: (Entity?) -> Unit,
): TableStage? {
    var stage by remember { mutableStateOf<TableStage?>(null) }
    val report by rememberUpdatedState(onTable)
    // The wheel's input callbacks and its per-frame steps share one state, so both run on the main thread.
    LaunchedEffect(session, tipped, host) {
        // Before any entity: a cancel while this suspends would leave them in the scene with nothing to dispose them.
        val material = unlitMaterialOrNull(session) ?: return@LaunchedEffect
        material.setBaseColorFactor(Vector4(1f, 1f, 1f, 1f))
        val handle = createMesh(session, handleMeshData(TABLE_DISK_RADIUS))
        val grab = TableGrab()
        val panel = host?.panel ?: session.scene.mainPanelEntity
        val root = createRoot(session, panel, tipped, handle, material, mainExecutor, grab)
        root.entity.contentDescription = description
        val wheel = Entity.create(session, "wheel", Pose(Vector3.Zero, yawRotation(motion.shown)), root.entity)
        val plate = createPlate(session, root.entity, PlateSpec(TABLE_DISK_RADIUS, material, motion), mainExecutor)
        val made = TableStage(root.entity, wheel, material, root.scale, plate, handle, grab)
        made.hang(root.bar)
        stage = made
        report(made.root)
        try {
            awaitCancellation()
        } finally {
            stage = null
            report(null)
            made.dispose()
        }
    }
    return stage
}

/**
 * Entities go before the meshes and material they borrow: the native side aborts if either is released while an entity
 * still holds it, and detaching an entity does not release it.
 */
internal fun destroy(entities: List<Entity>, meshes: List<CustomMesh>) {
    entities.forEach(::releaseEntity)
    meshes.forEach { it.close() }
}

/**
 * A root in front of the main panel and under its lower edge, in the central band of view, scaled so the table is its
 * real size whatever the panel's scale. The root draws the grab bar at the table's front: the system moves an entity by
 * its own shape, so pinching the bar carries the whole table, and the ring around the wheel is left for turning it.
 */
private fun createRoot(
    session: Session,
    panel: PanelEntity,
    tipped: Boolean,
    handle: CustomMesh,
    material: KhronosUnlitMaterial,
    executor: Executor,
    grab: TableGrab,
): Root {
    val size = panel.size
    val scale = panel.getScale(Space.ACTIVITY)
    val fit = SpatialVolumeFit(TABLE_VOLUME_METERS, TABLE_VOLUME_METERS, TABLE_DISK_RADIUS)
    val reach = fit.diskRadius + SpatialWheelLayout.REACH + TABLE_GAP_METERS
    // The far rim stays in front of the panel, so the panel's lower edge shows over the ground.
    val at = Vector3(0f, -size.height / 2f - TABLE_DROP_METERS / scale, reach / scale)
    val pose =
        if (tipped) {
            // In front of the panel's lower half, its far side tipped up, so the console's camera sees the table
            // and the controls under its front edge.
            val below = Vector3(0f, -size.height / 2f - TIPPED_DROP_METERS / scale, TIPPED_FORWARD_METERS / scale)
            Pose(below, Quaternion.fromAxisAngle(Vector3.Right, TIPPED_DEGREES))
        } else {
            Pose(at)
        }
    val root = Entity.create(session, "table", pose, panel)
    root.setScale(fit.scale / scale)
    // The bar is the grip. The system's own movable only moves its entity from its own decorations, which a bar drawn
    // here is not, so the bar takes the drag itself and swings the table round the user.
    val bar = MeshEntity.create(session, handle, listOf(material), 0, Pose.Identity, root)
    var drag: RayDrag? = null
    bar.addComponent(
        InteractableComponent.create(session, executor) { event ->
            val origin = Vec3(event.origin.x, event.origin.y, event.origin.z)
            val direction = Vec3(event.direction.x, event.direction.y, event.direction.z)
            when (event.action) {
                InputEvent.Action.DOWN -> {
                    grab.onDown?.invoke()
                    val grip = bar.getPose(Space.ACTIVITY).translation
                    val away = Vector3(grip.x - origin.x, grip.y - origin.y, grip.z - origin.z)
                    drag = RayDrag(origin, direction, away.length)
                }

                InputEvent.Action.MOVE ->
                    drag?.let {
                        val moved = it.move(origin, direction)
                        // From the activity's space into the main panel's, where the table's pose is kept.
                        val inPanel =
                            panel.getPose(Space.ACTIVITY).rotation.inverse *
                                Vector3(moved.x, moved.y, moved.z) *
                                (1f / panel.getScale(Space.ACTIVITY))
                        val now = root.getPose()
                        root.setPose(Pose(now.translation + inPanel, now.rotation))
                    }

                InputEvent.Action.UP,
                InputEvent.Action.CANCEL,
                -> {
                    drag = null
                    grab.onUp?.invoke()
                }

                else -> Unit
            }
        },
    )
    return Root(root, bar, fit.scale / scale)
}

/** The table's root, and its scale in the main panel's units. */
private class Root(val entity: Entity, val bar: Entity, val scale: Float)

/** A bar under the table's front edge, like a window's grab bar, in model units. */
private fun handleMeshData(diskRadius: Float): TerrainMeshData {
    val acc = MeshAccumulator()
    val front = diskRadius + SpatialWheelLayout.REACH + HANDLE_GAP
    val color = Rgb(HANDLE_RED, HANDLE_GREEN, HANDLE_BLUE)
    acc.box(0f, PLATE_TOP - HANDLE_DROP, front, HANDLE_HALF_LENGTH, HANDLE_HALF, HANDLE_HALF, color)
    return acc.build()
}

/**
 * A flat disk under the terrain that does not turn, so a ray's hit on it is in the table's own frame: the hand's point
 * around the middle is what [SpatialWheelDrag] follows.
 */
private fun createPlate(session: Session, root: Entity, spec: PlateSpec, mainExecutor: Executor): Plate {
    val (diskRadius, material, motion) = spec
    val hits = MutableSharedFlow<PlateHit>(extraBufferCapacity = PLATE_HIT_BUFFER)
    val acc = MeshAccumulator()
    // Out past the knobs, so the ring around the wheel is there to point at and drag.
    val radius = diskRadius + SpatialWheelLayout.REACH + PLATE_MARGIN
    acc.disk(radius, PLATE_TOP - 2 * PLATE_HALF, PLATE_TOP, Rgb(PLATE_RED, PLATE_GREEN, PLATE_BLUE))
    val mesh = createMesh(session, acc.build())
    val entity = MeshEntity.create(session, mesh, listOf(material), 0, Pose.Identity, root)
    var drag: SpatialWheelDrag? = null
    entity.addComponent(
        InteractableComponent.create(session, mainExecutor) { event ->
            val seen = event.hitInfoList.firstOrNull()?.hitPosition ?: return@create
            // SceneCore reports the hit in activity space; the wheel and the ground read the plate's own frame.
            val hit = session.scene.activitySpace.transformPositionTo(seen, entity)
            val from = session.scene.activitySpace.transformPositionTo(event.origin, entity)
            val seconds = event.timestamp / MILLIS_PER_SECOND
            when (event.action) {
                InputEvent.Action.DOWN -> drag = SpatialWheelDrag(motion.grab(), hit.x, hit.z)

                InputEvent.Action.MOVE -> drag?.let { motion.drag(it.update(hit.x, hit.z), seconds) }

                InputEvent.Action.UP,
                InputEvent.Action.CANCEL,
                -> {
                    drag = null
                    motion.release(seconds)
                }

                else -> Unit
            }
            pointerAction(event.action)?.let { action ->
                val pointer = TablePointer(handOf(event.pointerType), action, hit.x, hit.z)
                hits.tryEmit(PlateHit(pointer, TableRay(from.toVec3(), hit.toVec3()), motion.shown))
            }
        },
    )
    return Plate(entity, mesh, hits)
}

/** What the plate is made from: the map's [diskRadius], the shared [material], and the wheel's [motion]. */
private data class PlateSpec(val diskRadius: Float, val material: KhronosUnlitMaterial, val motion: SpatialWheelMotion)

private fun pointerAction(action: InputEvent.Action): TablePointer.Action? = when (action) {
    InputEvent.Action.DOWN -> TablePointer.Action.Down
    InputEvent.Action.MOVE -> TablePointer.Action.Move
    InputEvent.Action.UP -> TablePointer.Action.Up
    InputEvent.Action.CANCEL -> TablePointer.Action.Cancel
    else -> null
}

private fun handOf(pointer: InputEvent.Pointer): Int = when (pointer) {
    InputEvent.Pointer.LEFT -> HAND_LEFT
    InputEvent.Pointer.RIGHT -> HAND_RIGHT
    else -> HAND_OTHER
}

/** One hand's [pointer] on the plate, its [ray] in the plate's frame, and the wheel's [yaw] in radians when it fell. */
internal class PlateHit(val pointer: TablePointer, val ray: TableRay, val yaw: Float)

/** The plate's entity, the mesh it borrows, which is released after it, and the rays that hit it. */
internal class Plate(val entity: Entity, val mesh: CustomMesh, val hits: MutableSharedFlow<PlateHit>)

internal fun createMesh(session: Session, data: TerrainMeshData): CustomMesh {
    val layout =
        VertexLayout.Builder()
            .addAttribute(VertexAttribute.POSITION, VertexAttributeType.FLOAT3)
            .addAttribute(VertexAttribute.NORMAL, VertexAttributeType.FLOAT3)
            .addAttribute(VertexAttribute.COLOR, VertexAttributeType.UBYTE4_NORM)
            .build()
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var minZ = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    var maxZ = -Float.MAX_VALUE
    for (i in 0 until data.vertexCount) {
        minX = minOf(minX, data.positions[i * POSITION_STRIDE])
        maxX = maxOf(maxX, data.positions[i * POSITION_STRIDE])
        minY = minOf(minY, data.positions[i * POSITION_STRIDE + 1])
        maxY = maxOf(maxY, data.positions[i * POSITION_STRIDE + 1])
        minZ = minOf(minZ, data.positions[i * POSITION_STRIDE + 2])
        maxZ = maxOf(maxZ, data.positions[i * POSITION_STRIDE + 2])
    }
    return CustomMesh.BuilderFromMeshData(session, layout)
        .addVertexData(data.vertexBuffer())
        .setIndexData(data.indexBuffer())
        .addSubset(MeshSubsetTopology.TRIANGLES, 0, data.indices.size)
        .setBounds(BoundingBox.fromMinMax(Vector3(minX, minY, minZ), Vector3(maxX, maxY, maxZ)))
        .build()
}

/** A rotation about +y by [radians], the sense the wheel's yaw is in. */
internal fun yawRotation(radians: Float): Quaternion =
    Quaternion.fromAxisAngle(Vector3.Up, radians * DEGREES_PER_HALF_TURN / PI.toFloat())

/** The map is a circle in a square one model unit on a side, whatever ground it shows. */
internal const val TABLE_DISK_RADIUS = 0.5f
private const val TABLE_VOLUME_METERS = 0.8f
private const val TABLE_GAP_METERS = 0.12f
private const val TABLE_DROP_METERS = 0.15f
private const val PLATE_HALF = 0.004f
private const val PLATE_MARGIN = 0.012f
private const val HANDLE_GAP = 0.04f
private const val HANDLE_DROP = 0.03f
private const val HANDLE_HALF_LENGTH = 0.14f
private const val HANDLE_HALF = 0.02f
private const val TIPPED_DROP_METERS = -0.3f
private const val TIPPED_FORWARD_METERS = 0.35f
private const val TIPPED_DEGREES = 50f

/** Under the terrain's skirt and the bezel, which reach this far below the ground. */
private const val PLATE_TOP = -0.02f
private const val MILLIS_PER_SECOND = 1_000.0
private const val PLATE_HIT_BUFFER = 64
private const val HAND_LEFT = 0
private const val HAND_RIGHT = 1
private const val HAND_OTHER = 2
private const val HANDLE_RED = 0.82f
private const val HANDLE_GREEN = 0.84f
private const val HANDLE_BLUE = 0.88f
private const val PLATE_RED = 0.1f
private const val PLATE_GREEN = 0.1f
private const val PLATE_BLUE = 0.12f
private const val POSITION_STRIDE = 3
private const val DEGREES_PER_HALF_TURN = 180f
