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

import org.meshtastic.core.model.Node
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CinemaBoardsTest {
    // The lighthouse's anchors from CinemaAnchorsTest, with the roster's board dropped.
    private val lighthouse =
        """
        {
          "boards": {
            "nodeStatus": {"center": [-2.2989, 0.385, -0.166], "normal": [0.9659, 0.0, 0.2588],
                           "right": [0.2588, 0.0, -0.9659], "size": [0.95, 0.633]},
            "screen": {"center": [0.0, 0.36, -1.63], "normal": [0.0, 0.0, 1.0],
                       "right": [1.0, 0.0, 0.0], "size": [2.0, 1.2533]},
            "traceRoute": {"center": [2.2989, 0.385, -0.166], "normal": [-0.9659, 0.0, 0.2588],
                           "right": [0.2588, 0.0, 0.9659], "size": [0.9, 0.74]}
          },
          "eyeHeight": 1.15
        }
        """
            .trimIndent()

    @Test
    fun `each live board stands on its own print and a board whose print the room lacks is left out`() {
        val poses = wallBoardPoses(assertNotNull(CinemaAnchors.parse(lighthouse)))

        assertEquals(setOf(WallBoard.TraceRoute, WallBoard.Telemetry), poses.keys)
        // Center plus 1 cm along the normal, raised by the 1.15 m eye height.
        val route = assertNotNull(poses[WallBoard.TraceRoute]).position
        assertNear(2.2989f - 0.009659f, route.x)
        assertNear(1.535f, route.y)
        assertNear(-0.166f + 0.002588f, route.z)
        assertNear(0.9f, assertNotNull(poses[WallBoard.TraceRoute]).width)
        val telemetry = assertNotNull(poses[WallBoard.Telemetry]).position
        assertNear(-2.2989f + 0.009659f, telemetry.x)
        assertNear(0.95f, assertNotNull(poses[WallBoard.Telemetry]).width)
    }

    @Test
    fun `a picked node drives both boards`() {
        val nodes =
            listOf(Node(num = OURS, lastHeard = 900), Node(num = 2, lastHeard = 500), Node(num = 3, lastHeard = 800))

        assertEquals(CinemaBoardNodes(tracked = 2, telemetry = 2), cinemaBoardNodes(2, OURS, nodes))
    }

    @Test
    fun `with no pick telemetry shows our radio and the tracker the newest heard other node`() {
        val nodes =
            listOf(
                Node(num = OURS, lastHeard = 900),
                Node(num = 2, lastHeard = 500),
                Node(num = 3, lastHeard = 800),
                Node(num = 4, lastHeard = 950, isIgnored = true),
            )

        assertEquals(CinemaBoardNodes(tracked = 3, telemetry = OURS), cinemaBoardNodes(null, OURS, nodes))
        // A pick of our own radio, or of a node no longer in the DB, still tracks another node.
        assertEquals(CinemaBoardNodes(tracked = 3, telemetry = OURS), cinemaBoardNodes(OURS, OURS, nodes))
        assertEquals(CinemaBoardNodes(tracked = 3, telemetry = OURS), cinemaBoardNodes(99, OURS, nodes))
    }

    private fun assertNear(expected: Float, actual: Float) =
        assertTrue(abs(expected - actual) < 1e-4f, "expected $expected, was $actual")

    private companion object {
        const val OURS = 1
    }
}
