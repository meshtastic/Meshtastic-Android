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

import androidx.xr.runtime.math.Pose
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.feature.map.terrain.cinema.CinemaModelStandLayout
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.scene.scenePose
import kotlin.math.hypot

/** Whether a cinema room is open, so "View in your space" stands the radio on the stand, and how large it stands. */
@SingleIn(AppScope::class)
@Inject
class CinemaModelStand {
    val open = MutableStateFlow(false)
    val zoom = MutableStateFlow(1f)
}

/**
 * The stand's pose in the floor-origin activity space: the layout's place, pushed out along its bearing from the seat
 * to the rooms' clear zone, since nothing above 0.9 m may stand within [CLEAR_METERS] of the viewer.
 */
internal fun cinemaStandPose(): Pose {
    val place = CinemaModelStandLayout.place()
    val out = hypot(place.x, place.z)
    val scale = if (out < CLEAR_METERS) CLEAR_METERS / out else 1f
    val moved = Vec3(place.x * scale, place.y, place.z * scale)
    return scenePose(moved, CinemaModelStandLayout.facing(moved))
}

private const val CLEAR_METERS = 1.5f
