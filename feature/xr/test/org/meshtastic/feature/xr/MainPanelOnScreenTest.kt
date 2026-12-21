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

import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The main panel must stand inside the room, in front of the screen's wall, or it draws behind the wall. */
class MainPanelOnScreenTest {

    private fun room(center: String, normal: String, right: String) = assertNotNull(
        CinemaAnchors.parse(
            """{"eyeHeight": 1.15, "boards": {"screen": {"center": $center, "normal": $normal, "right": $right,
               "size": [2.0, 1.2533]}}}""",
        ),
    )

    @Test
    fun `the fire lookout panel stands 0_3 m out from its shutters and covers them from the seat`() {
        // fire_lookout_anchors.json: the 2.0 m screen 1.35 m ahead over the shutter bays, which the glb puts at
        // x -0.995 to 0.995, y 0.9 to 2.1, z -1.44. At 1.05 m the panel is 1.05 / 1.35 of the anchor on its eye ray.
        val pose = assertNotNull(screenPanelPose(room("[0, 0.34, -1.35]", "[0, 0, 1]", "[1, 0, 0]")))

        assertEquals(0f, pose.position.x, TOLERANCE)
        assertEquals(1.4144f, pose.position.y, TOLERANCE)
        assertEquals(-1.05f, pose.position.z, TOLERANCE)
        assertEquals(1.5556f, pose.width, TOLERANCE)
        assertEquals(0.9748f, pose.height, TOLERANCE)
    }

    @Test
    fun `the ham shack panel covers the front wall's 2_6 m screen from the seat`() {
        // ham_shack_anchors.json: 2.6 by 1.6293 m at 2.6 m, 0.2 m over the eye; at 2.3 m that is 2.3 / 2.6 of it.
        val anchors =
            assertNotNull(
                CinemaAnchors.parse(
                    """{"eyeHeight": 1.15, "boards": {"screen": {"center": [0, 0.2, -2.6], "normal": [0, 0, 1],
                   "right": [1, 0, 0], "size": [2.6, 1.6293]}}}""",
                ),
            )
        val pose = assertNotNull(screenPanelPose(anchors))

        assertEquals(1.3269f, pose.position.y, TOLERANCE)
        assertEquals(-2.3f, pose.position.z, TOLERANCE)
        assertEquals(2.3f, pose.width, TOLERANCE)
        assertEquals(1.4413f, pose.height, TOLERANCE)
    }

    @Test
    fun `a screen on a side wall pushes the panel out along that wall's front`() {
        val pose = assertNotNull(screenPanelPose(room("[-2, 0, 0]", "[1, 0, 0]", "[0, 0, -1]")))

        assertEquals(-1.7f, pose.position.x, TOLERANCE)
        assertEquals(0f, pose.position.z, TOLERANCE)
    }

    @Test
    fun `a room without a screen anchor leaves the panel alone`() {
        val anchors =
            assertNotNull(
                CinemaAnchors.parse(
                    """{"eyeHeight": 1.15, "boards": {"traceRoute": {"center": [2, 0, 0], "normal": [-1, 0, 0],
                   "right": [0, 0, 1], "size": [0.9, 0.74]}}}""",
                ),
            )

        assertNull(screenPanelPose(anchors))
    }

    @Test
    fun `a panel too close in a room without a screen is pushed out to 1_2 m on its bearing`() {
        // 0.6 m along the 3-4-5 bearing: 0.36 east and 0.48 back becomes 0.72 and 0.96, 1.2 m away.
        val (x, z) = clampedInFront(0.36f, -0.48f)

        assertEquals(0.72f, x, TOLERANCE)
        assertEquals(-0.96f, z, TOLERANCE)
    }

    @Test
    fun `a panel too far in a room without a screen is pulled in to 1_5 m`() {
        val (x, z) = clampedInFront(0f, -3f)

        assertEquals(0f, x, TOLERANCE)
        assertEquals(-1.5f, z, TOLERANCE)
    }

    @Test
    fun `a panel already within reach stays where it is`() {
        val (x, z) = clampedInFront(0f, -1.3f)

        assertEquals(0f, x, TOLERANCE)
        assertEquals(-1.3f, z, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
