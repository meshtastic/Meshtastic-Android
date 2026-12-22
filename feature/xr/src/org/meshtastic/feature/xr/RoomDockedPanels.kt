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
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import org.meshtastic.core.navigation.DockedPanel
import org.meshtastic.core.navigation.DockedPanels
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors.Companion.SEATED_EYE_HEIGHT
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.scenePose
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The docked panels in a cinema room: in the room [frame], on an arc round the seat at the screen's distance and
 * height, the first just past the [screen]'s right edge, each turned to the seat. Without a screen they start past
 * where the main panel stands. Back and close sit above [content], as in [DockedPanelRow].
 */
@Composable
internal fun RoomDockedPanels(
    panels: DockedPanels,
    frame: RoomFrame,
    screen: CinemaBoardPose?,
    content: @Composable (DockedPanel) -> Unit,
) {
    panels.panels.forEachIndexed { index, panel ->
        key(panel.target) {
            val pose =
                remember(screen, index) { dockedPanelPose(index, screen).let { scenePose(it.position, it.rotation) } }
            RoomPanel(frame, "docked ${panel.target}", pose, PANEL_WIDTH, PANEL_HEIGHT) {
                DockedPanelFrame(onBack = { panels.back(panel) }, onClose = { panels.close(panel.target) }) {
                    content(panel)
                }
            }
        }
    }
}

/**
 * The [index]th docked panel's center in the room frame: on the circle round the seat through the [screen]'s center,
 * [DOCK_GAP] past its right edge and each panel before it, at its height, turned so its front faces the seat.
 */
internal fun dockedPanelPose(index: Int, screen: CinemaBoardPose?): RigidPose {
    val center = screen?.position ?: Vec3(0f, SEATED_EYE_HEIGHT, -PANEL_FARTHEST)
    val halfWidth = screen?.width?.div(2) ?: NO_SCREEN_HALF_WIDTH
    val radius = sqrt(center.x * center.x + center.z * center.z)
    val along = halfWidth + DOCK_GAP + PANEL_WIDTH / 2 + index * (PANEL_WIDTH + DOCK_GAP)
    val bearing = atan2(center.x, -center.z) + along / radius
    return RigidPose(Vec3(radius * sin(bearing), center.y, -radius * cos(bearing)), Quat.aroundY(-bearing))
}

/** The docked panel's 640 by 720 dp at the room panels' 1000 dp a meter. */
private const val PANEL_WIDTH = 0.64f
private const val PANEL_HEIGHT = 0.72f
internal const val DOCK_GAP = 0.05f
private const val NO_SCREEN_HALF_WIDTH = 0.5f
