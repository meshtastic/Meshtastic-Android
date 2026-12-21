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
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.PanelEntity
import kotlinx.coroutines.awaitCancellation
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.feature.xr.scene.rememberPanelViews
import org.meshtastic.feature.xr.scene.showGltfUntilCancelled
import kotlin.math.roundToInt

/** [glb] shown in the room [frame] at [pose] while composed; [glb] null shows nothing. */
@Composable
internal fun RoomModel(frame: RoomFrame, glb: ByteArray?, name: String, pose: Pose = Pose.Identity) {
    LaunchedEffect(frame, glb, pose) {
        val bytes = glb ?: return@LaunchedEffect
        showGltfUntilCancelled(frame.session, bytes, name) {
            GltfModelEntity.create(frame.session, it, pose, frame.entity)
        }
    }
}

/** [content] on a panel [widthMeters] by [heightMeters] standing at [pose] in the room [frame]. */
@Composable
internal fun RoomPanel(
    frame: RoomFrame,
    name: String,
    pose: Pose,
    widthMeters: Float,
    heightMeters: Float,
    dpPerMeter: Float = ROOM_PANEL_DP_PER_METER,
    content: @Composable () -> Unit,
) {
    val views = rememberPanelViews()
    val shown by rememberUpdatedState(content)
    val at by rememberUpdatedState(pose)
    var made by remember { mutableStateOf<PanelEntity?>(null) }
    // A new pose moves the panel; only a new size or name makes another.
    LaunchedEffect(made, pose) { made?.setPose(pose) }
    LaunchedEffect(frame, name, widthMeters, heightMeters) {
        val density = views.density
        val pixels =
            IntSize2d(
                (widthMeters * dpPerMeter * density).roundToInt(),
                (heightMeters * dpPerMeter * density).roundToInt(),
            )
        val view = views.create { shown() }
        val panel = PanelEntity.create(frame.session, view, pixels, name, at, frame.entity)
        panel.setScale(widthMeters / panel.size.width)
        made = panel
        try {
            awaitCancellation()
        } finally {
            made = null
            releaseEntity(panel)
        }
    }
}

/** A 0.95 m board gets 950 dp, as the wall boards do, so their padding and type read from the seat. */
private const val ROOM_PANEL_DP_PER_METER = 1000f
