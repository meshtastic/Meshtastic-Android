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

/** The main panel must lie on the room's screen anchor at its size, as apple's cinema fits its screen. */
class MainPanelOnScreenTest {

    private fun room(center: String, normal: String, right: String) = assertNotNull(
        CinemaAnchors.parse(
            """{"eyeHeight": 1.15, "boards": {"screen": {"center": $center, "normal": $normal, "right": $right,
               "size": [2.0, 1.2533]}}}""",
        ),
    )

    @Test
    fun `the fire lookout panel lies on its screen anchor at the anchor's size`() {
        // fire_lookout_anchors.json: a 2.0 by 1.2533 m screen 1.35 m ahead, 0.34 m over the 1.15 m eye. On the
        // floor-origin frame that is y 1.49, and 0.01 m out along its +z front: z -1.34.
        val pose = assertNotNull(screenPanelPose(room("[0, 0.34, -1.35]", "[0, 0, 1]", "[1, 0, 0]")))

        assertEquals(0f, pose.position.x, TOLERANCE)
        assertEquals(1.49f, pose.position.y, TOLERANCE)
        assertEquals(-1.34f, pose.position.z, TOLERANCE)
        assertEquals(2.0f, pose.width, TOLERANCE)
        assertEquals(1.2533f, pose.height, TOLERANCE)
    }

    @Test
    fun `the city rooftop panel covers its 2_4 m front wall screen exactly`() {
        // city_rooftop_anchors.json: 2.4 by 1.504 m at 2.67 m, 0.34 m over the eye.
        val anchors =
            assertNotNull(
                CinemaAnchors.parse(
                    """{"eyeHeight": 1.15, "boards": {"screen": {"center": [0, 0.34, -2.67], "normal": [0, 0, 1],
                   "right": [1, 0, 0], "size": [2.4, 1.504]}}}""",
                ),
            )
        val pose = assertNotNull(screenPanelPose(anchors))

        assertEquals(1.49f, pose.position.y, TOLERANCE)
        assertEquals(-2.66f, pose.position.z, TOLERANCE)
        assertEquals(2.4f, pose.width, TOLERANCE)
        assertEquals(1.504f, pose.height, TOLERANCE)
    }

    @Test
    fun `a screen on a side wall stands the panel out along that wall's front`() {
        val pose = assertNotNull(screenPanelPose(room("[-2, 0, 0]", "[1, 0, 0]", "[0, 0, -1]")))

        assertEquals(-1.99f, pose.position.x, TOLERANCE)
        assertEquals(0f, pose.position.z, TOLERANCE)
    }

    @Test
    fun `the main panel is scaled by the tighter of its width and height fits`() {
        // The 0.889 m wide panel on city_rooftop's 2.4 by 1.504 m screen: 2.4 / 0.889 = 2.69966 against
        // 1.504 / 0.5556 = 2.70698, so the width fits and the height leaves a sliver.
        assertEquals(2.69966f, screenFit(2.4f, 1.504f, 0.889f, 0.5556f), TOLERANCE)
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
