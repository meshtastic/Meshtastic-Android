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
package org.meshtastic.feature.xr.showcase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.xr.runtime.PlaneTrackingMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.AnchorPlacement
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.InputEvent
import androidx.xr.scenecore.InteractableComponent
import androidx.xr.scenecore.MovableComponent
import androidx.xr.scenecore.PlaneOrientation
import androidx.xr.scenecore.PlaneSemanticType
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.ui.devicemodel.GlbBounds
import org.meshtastic.core.ui.showcase.ShowcaseCatalog
import org.meshtastic.core.ui.showcase.ShowcaseDisplayRow
import org.meshtastic.core.ui.showcase.ShowcaseItem
import org.meshtastic.core.ui.showcase.ShowcaseModelCardState
import org.meshtastic.core.ui.showcase.ShowcaseRoomGeometry
import org.meshtastic.core.ui.showcase.ShowcaseVec3
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.showGltfUntilCancelled
import org.meshtastic.feature.xr.yawRotation
import java.util.concurrent.Executor

/**
 * The makers' models on the tables, real size, fetched one at a time front table first, never all at once. Each can be
 * picked up and set down on a real desk; letting go of one without moving it opens its card through [onPick].
 */
@Composable
internal fun ShowcaseModels(
    session: Session,
    room: ShowcaseRoom,
    source: ShowcaseSource,
    onPick: (ShowcaseModelCardState) -> Unit,
) {
    val pick by rememberUpdatedState(onPick)
    val latest by rememberUpdatedState(source)
    val executor = mainExecutor
    LaunchedEffect(session, room) {
        val placed = mutableListOf<Loaded>()
        try {
            val hardware = source.hardware()
            val candidates = ShowcaseCatalog.modelCandidates(hardware)
            val present = candidates.filterTo(mutableSetOf()) { source.hasModel("$it.glb") }
            val byTable = ShowcaseCatalog.items(present, hardware).groupBy { it.vendor.table }
            for (table in ShowcaseRoomGeometry.TABLES) {
                val loaded =
                    byTable[table].orEmpty().mapNotNull { item -> fetch(session, source, item)?.also(placed::add) }
                val row = ShowcaseDisplayRow(table, length = room.rowLength)
                val pose = room.anchors.poses.getValue(table)
                val spots = row.place(pose, loaded.map { it.width })
                loaded.zip(spots).forEach { (model, spot) ->
                    val card = { cardFor(model.item, hardware, latest) }
                    model.entity =
                        stand(session, room.root, model, spot, pose.toPose().rotation, executor) {
                            pick(card())
                        }
                }
            }
            awaitCancellation()
        } finally {
            placed.forEach { it.release() }
        }
    }
}

/** Giant Chirpy, static, on the clear side of the room and turned to the seat; on its pedestal in the fallback room. */
@Composable
internal fun ShowcaseChirpy(session: Session, room: ShowcaseRoom, source: ShowcaseSource) {
    LaunchedEffect(session, room) {
        val glb = source.chirpy() ?: return@LaunchedEffect
        val bounds = GlbBounds.parse(glb) ?: return@LaunchedEffect
        val tall = bounds.max[1] - bounds.min[1]
        if (tall <= 0f) return@LaunchedEffect
        val scale = CHIRPY_HEIGHT / tall
        val base = if (room.pedestal) CHIRPY_PEDESTAL_HEIGHT else 0f
        val eye = ShowcaseRoomGeometry.SEATED_EYE
        val yaw = ShowcaseSurfaces.yawToward(eye.x - CHIRPY_SPOT.x, eye.z - CHIRPY_SPOT.z)
        val at = Vector3(CHIRPY_SPOT.x, base - bounds.min[1] * scale, CHIRPY_SPOT.z)
        showGltfUntilCancelled(session, glb, CHIRPY_NAME) { model ->
            GltfModelEntity.create(session, model, Pose(at, yawRotation(yaw)), room.root).apply { setScale(scale) }
        }
    }
}

private class Loaded(val item: ShowcaseItem, val model: GltfModel, val bounds: GlbBounds?) {
    var entity: GltfModelEntity? = null

    val width: Float
        get() = bounds?.let { it.max[0] - it.min[0] }?.takeIf { it > 0f } ?: DEFAULT_WIDTH

    /** The entity goes before the model it borrows. */
    fun release() {
        entity?.let(::releaseEntity)
        model.close()
    }
}

private suspend fun fetch(session: Session, source: ShowcaseSource, item: ShowcaseItem): Loaded? {
    val glb = source.model(item.modelFile) ?: return null
    return loadGltfOrNull(session, glb, item.id)?.let { Loaded(item, it, GlbBounds.parse(glb)) }
}

private fun stand(
    session: Session,
    root: Entity,
    loaded: Loaded,
    spot: ShowcaseVec3,
    facing: Quaternion,
    executor: Executor,
    onTap: () -> Unit,
): GltfModelEntity {
    val lift = -(loaded.bounds?.min?.get(1) ?: 0f)
    val entity =
        GltfModelEntity.create(session, loaded.model, Pose(Vector3(spot.x, spot.y + lift, spot.z), facing), root)
    entity.contentDescription = loaded.item.title
    entity.addComponent(carried(session))
    var down: Vector3? = null
    entity.addComponent(
        InteractableComponent.create(session, executor) { event ->
            when (event.action) {
                InputEvent.Action.DOWN -> down = entity.getPose().translation
                InputEvent.Action.UP -> if (down == entity.getPose().translation) onTap()
                else -> Unit
            }
        },
    )
    return entity
}

/**
 * Lets a piece be picked up and carried, and set down on a desk where the session tracks planes. An anchorable
 * component subscribes to planes as it attaches, which throws while plane tracking is off.
 */
private fun carried(session: Session): MovableComponent =
    if (session.config.planeTracking == PlaneTrackingMode.DISABLED) {
        MovableComponent.createSystemMovable(session, scaleInZ = false)
    } else {
        val desks = setOf(PlaneSemanticType.TABLE)
        val onDesks = AnchorPlacement.createForPlanes(setOf(PlaneOrientation.HORIZONTAL), desks)
        MovableComponent.createAnchorable(session, setOf(onDesks))
    }

private fun cardFor(item: ShowcaseItem, hardware: List<DeviceHardware>, source: ShowcaseSource) =
    ShowcaseModelCardState.of(
        title = item.title,
        makerName = item.vendor.brandName,
        deviceNames = item.deviceNames,
        platformioTargets = item.targets,
        hardware = hardware,
        links = source.links,
        regionCode = source.regionCode,
    )

private const val CHIRPY_NAME = "chirpy"
private const val DEFAULT_WIDTH = 0.08f
