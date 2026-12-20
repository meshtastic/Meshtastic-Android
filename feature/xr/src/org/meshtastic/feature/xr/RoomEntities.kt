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
import androidx.compose.runtime.rememberUpdatedState
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.feature.map.terrain.cinema.CinemaQuat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.rememberPanelViews
import org.meshtastic.feature.xr.scene.showGltfUntilCancelled
import kotlin.math.roundToInt

/** [glb] shown in the activity space at [pose] while composed; [glb] null shows nothing. */
@Composable
internal fun RoomModel(session: Session, glb: ByteArray?, name: String, pose: Pose = Pose.Identity) {
    LaunchedEffect(session, glb, pose) {
        val bytes = glb ?: return@LaunchedEffect
        showGltfUntilCancelled(session, bytes, name) {
            GltfModelEntity.create(session, it, pose, session.scene.activitySpace)
        }
    }
}

/** [content] on a panel [widthMeters] by [heightMeters] standing at [pose] in the activity space. */
@Composable
internal fun RoomPanel(
    session: Session,
    name: String,
    pose: Pose,
    widthMeters: Float,
    heightMeters: Float,
    dpPerMeter: Float = ROOM_PANEL_DP_PER_METER,
    content: @Composable () -> Unit,
) {
    val views = rememberPanelViews()
    val shown by rememberUpdatedState(content)
    LaunchedEffect(session, name, pose, widthMeters, heightMeters) {
        val density = views.density
        val pixels =
            IntSize2d(
                (widthMeters * dpPerMeter * density).roundToInt(),
                (heightMeters * dpPerMeter * density).roundToInt(),
            )
        val view = views.create { shown() }
        val panel = PanelEntity.create(session, view, pixels, name, pose, session.scene.activitySpace)
        panel.setScale(widthMeters / panel.size.width)
        try {
            awaitCancellation()
        } finally {
            releaseEntity(panel)
        }
    }
}

/** A cinema-frame position and turn as a SceneCore pose. */
internal fun roomPose(position: Vec3, orientation: CinemaQuat = CinemaQuat.IDENTITY): Pose = Pose(
    Vector3(position.x, position.y, position.z),
    Quaternion(orientation.x, orientation.y, orientation.z, orientation.w),
)

/** A 0.95 m board gets 950 dp, as the wall boards do, so their padding and type read from the seat. */
private const val ROOM_PANEL_DP_PER_METER = 1000f
