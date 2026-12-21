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

import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals

/** Docked panels in a cinema room stand on the arc through the screen, right of it, facing the seat. */
class RoomDockedPanelsTest {

    private val screen = CinemaBoardPose(Vec3(0f, 1.49f, -2f), Quat.IDENTITY, 2.4f, 1.504f)

    @Test
    fun `the first docked panel stands just past the screen's right edge on its arc`() {
        // Radius 2 m. Along the arc: half the screen 1.2, the 0.05 gap and half the 0.64 m panel, 1.57 m, or
        // 0.785 rad: x = 2 sin 0.785 = 1.41366, z = -2 cos 0.785 = -1.41478.
        val pose = dockedPanelPose(0, screen)

        assertEquals(1.41366f, pose.position.x, TOLERANCE)
        assertEquals(1.49f, pose.position.y, TOLERANCE)
        assertEquals(-1.41478f, pose.position.z, TOLERANCE)
    }

    @Test
    fun `the second docked panel stands one panel and a gap further round`() {
        // 1.57 + 0.64 + 0.05 = 2.26 m along, 1.13 rad: x = 2 sin 1.13 = 1.80882, z = -2 cos 1.13 = -0.85332.
        val pose = dockedPanelPose(1, screen)

        assertEquals(1.80882f, pose.position.x, TOLERANCE)
        assertEquals(-0.85332f, pose.position.z, TOLERANCE)
    }

    @Test
    fun `a docked panel's front faces the seat`() {
        // From (1.41366, -1.41478) the seat at the origin is toward (-0.70683, 0, 0.70739).
        val front = dockedPanelPose(0, screen).rotation.rotate(Vec3(0f, 0f, 1f))

        assertEquals(-0.70683f, front.x, TOLERANCE)
        assertEquals(0f, front.y, TOLERANCE)
        assertEquals(0.70739f, front.z, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-3f
    }
}
