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

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.feature.node.model.GlbBounds
import org.meshtastic.feature.node.showcase.ShowcaseCatalog
import org.meshtastic.feature.node.showcase.ShowcaseDisplayRow
import org.meshtastic.feature.node.showcase.ShowcaseItem
import org.meshtastic.feature.node.showcase.ShowcaseModelCardState
import org.meshtastic.feature.node.showcase.ShowcaseRoomGeometry
import org.meshtastic.feature.node.showcase.ShowcaseVec3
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
    val executor = remember { mainExecutor() }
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
                loaded.zip(spots) { model, spot ->
                    val card = { cardFor(model.item, hardware, source) }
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
        val model = loadModel(session, glb, CHIRPY_NAME) ?: return@LaunchedEffect
        val scale = CHIRPY_HEIGHT / tall
        val base = if (room.pedestal) CHIRPY_PEDESTAL_HEIGHT else 0f
        val eye = ShowcaseRoomGeometry.SEATED_EYE
        val yaw = ShowcaseSurfaces.yawToward(eye.x - CHIRPY_SPOT.x, eye.z - CHIRPY_SPOT.z)
        val at = Vector3(CHIRPY_SPOT.x, base - bounds.min[1] * scale, CHIRPY_SPOT.z)
        val entity = GltfModelEntity.create(session, model, Pose(at, yawQuaternion(yaw)), room.root)
        entity.setScale(scale)
        try {
            awaitCancellation()
        } finally {
            if (!entity.isDisposed) entity.dispose()
            model.close()
        }
    }
}

private class Loaded(val item: ShowcaseItem, val model: GltfModel, val bounds: GlbBounds?) {
    var entity: GltfModelEntity? = null

    val width: Float
        get() = bounds?.let { it.max[0] - it.min[0] }?.takeIf { it > 0f } ?: DEFAULT_WIDTH

    /** The entity goes before the model it borrows. */
    fun release() {
        entity?.takeUnless { it.isDisposed }?.dispose()
        model.close()
    }
}

private suspend fun fetch(session: Session, source: ShowcaseSource, item: ShowcaseItem): Loaded? {
    val glb = source.model(item.modelFile) ?: return null
    val model = loadModel(session, glb, item.id) ?: return null
    return Loaded(item, model, GlbBounds.parse(glb))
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
    val onDesks = AnchorPlacement.createForPlanes(setOf(PlaneOrientation.HORIZONTAL), setOf(PlaneSemanticType.TABLE))
    entity.addComponent(MovableComponent.createAnchorable(session, setOf(onDesks)))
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

internal fun mainExecutor(): Executor {
    val handler = Handler(Looper.getMainLooper())
    return Executor { handler.post(it) }
}

internal fun yawQuaternion(yaw: Float): Quaternion =
    ShowcaseSurfaces.yawRotation(yaw).let { Quaternion(it.x, it.y, it.z, it.w) }

internal suspend fun loadModel(session: Session, glb: ByteArray, name: String): GltfModel? = try {
    GltfModel.create(session, glb, name)
} catch (e: CancellationException) {
    throw e
} catch (e: IllegalArgumentException) {
    Logger.w(e) { "Showcase model $name failed to load" }
    null
} catch (e: IllegalStateException) {
    Logger.w(e) { "Showcase model $name failed to load" }
    null
}

private const val CHIRPY_NAME = "chirpy"
private const val DEFAULT_WIDTH = 0.08f
