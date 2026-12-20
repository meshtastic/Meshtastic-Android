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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.get
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CinemaAnchorsTest {
    // The lighthouse's thumb_anchors.json from the 2026-12-18 conversion, reseated 0.45 m forward, comment dropped.
    private val lighthouse =
        """
        {
          "boards": {
            "nodeStatus": {"center": [-2.2989, 0.385, -0.166], "normal": [0.9659, 0.0, 0.2588],
                           "right": [0.2588, 0.0, -0.9659], "size": [0.95, 0.633]},
            "screen": {"center": [0.0, 0.36, -1.63], "normal": [0.0, 0.0, 1.0],
                       "right": [1.0, 0.0, 0.0], "size": [2.0, 1.2533]},
            "teamStatus": {"center": [-1.6829, 0.385, -1.2329], "normal": [0.7071, 0.0, 0.7071],
                           "right": [0.7071, 0.0, -0.7071], "size": [0.95, 0.633]},
            "traceRoute": {"center": [2.2989, 0.385, -0.166], "normal": [-0.9659, 0.0, 0.2588],
                           "right": [0.2588, 0.0, 0.9659], "size": [0.9, 0.74]}
          },
          "eyeHeight": 1.15
        }
        """
            .trimIndent()

    @Test
    fun `seated poses sit on the lighthouse boards raised by the eye height and turned to face the seat`() {
        val anchors = assertNotNull(CinemaAnchors.parse(lighthouse))

        // The screen faces straight back at the seat: 1.15 m up, 1 cm proud of the wall.
        val screen = assertNotNull(anchors.pose(CinemaBoard.Screen))
        assertVec(Vec3(0f, 1.51f, -1.62f), screen.position)
        assertQuat(Quat(0f, 0f, 0f, 1f), screen.orientation)
        assertEquals(2.0f, screen.width)
        assertEquals(1.2533f, screen.height)

        // The roster's normal is 45 degrees left of +z: a yaw of +45, so (0, sin 22.5, 0, cos 22.5).
        val roster = assertNotNull(anchors.pose(CinemaBoard.TeamStatus))
        assertVec(Vec3(-1.6829f + 0.007071f, 1.535f, -1.2329f + 0.007071f), roster.position)
        assertQuat(Quat(0f, 0.38268f, 0f, 0.92388f), roster.orientation)

        // The two side boards turn 75 degrees each way: (0, +-sin 37.5, 0, cos 37.5).
        val status = assertNotNull(anchors.pose(CinemaBoard.NodeStatus))
        assertQuat(Quat(0f, 0.60876f, 0f, 0.79335f), status.orientation)
        assertEquals(0.95f, status.width)
        assertEquals(0.633f, status.height)
        val trace = assertNotNull(anchors.pose(CinemaBoard.TraceRoute))
        assertVec(Vec3(2.2989f - 0.009659f, 1.535f, -0.166f + 0.002588f), trace.position)
        assertQuat(Quat(0f, -0.60876f, 0f, 0.79335f), trace.orientation)
        assertEquals(0.9f, trace.width)
        assertEquals(0.74f, trace.height)
    }

    @Test
    fun `standing raises only the screen and leaves the baked boards on their prints`() {
        val anchors = assertNotNull(CinemaAnchors.parse(lighthouse))
        for (board in CinemaBoard.entries - CinemaBoard.Screen) {
            assertEquals(anchors.pose(board), anchors.pose(board, CinemaPosture.Standing), "$board moved")
        }
        val screen = assertNotNull(anchors.pose(CinemaBoard.Screen, CinemaPosture.Standing))
        assertVec(Vec3(0f, 1.81f, -1.62f), screen.position)
    }

    @Test
    fun `a board behind the seat turns half way round and a direction need not be unit length`() {
        val json =
            """{"eyeHeight": 1.15, "boards": {"teamStatus": {"center": [0, 0, 2.5], "normal": [0, 0, -3],
               "right": [-2, 0, 0], "size": [1, 0.5]}}}"""
        val board = assertNotNull(CinemaAnchors.parse(json)?.pose(CinemaBoard.TeamStatus))
        assertQuat(Quat(0f, 1f, 0f, 0f), board.orientation)
        assertVec(Vec3(0f, 1.15f, 2.49f), board.position)
    }

    @Test
    fun `a file apple rejects reads as no anchors`() {
        val good = """"center": [0, 0, -2], "normal": [0, 0, 1], "right": [1, 0, 0], "size": [1, 1]"""
        fun withScreen(screen: String) = """{"eyeHeight": 1.15, "boards": {"screen": {$screen}}}"""
        assertNotNull(CinemaAnchors.parse(withScreen(good)))
        val bad =
            listOf(
                withScreen(good.replace("[1, 1]", "[1, 1, 1]")),
                withScreen(good.replace("[0, 0, -2]", "[0, -2]")),
                withScreen(good.replace("[0, 0, 1]", "[0, 0, 0]")),
                """{"boards": {"screen": {$good}}}""",
                """{"eyeHeight": "high", "boards": {}}""",
                withScreen(good).dropLast(1),
                "",
            )
        for (text in bad) assertNull(CinemaAnchors.parse(text), text)
    }

    private fun assertVec(expected: Vec3, actual: Vec3) {
        val close =
            abs(expected.x - actual.x) < TOLERANCE &&
                abs(expected.y - actual.y) < TOLERANCE &&
                abs(expected.z - actual.z) < TOLERANCE
        assertTrue(close, "expected $expected, got $actual")
    }

    /** q and -q are the same turn. */
    private fun assertQuat(expected: Quat, actual: Quat) {
        val sign =
            if (expected.x * actual.x + expected.y * actual.y + expected.z * actual.z + expected.w * actual.w < 0) {
                -1
            } else {
                1
            }
        val close =
            abs(expected.x - sign * actual.x) < TOLERANCE &&
                abs(expected.y - sign * actual.y) < TOLERANCE &&
                abs(expected.z - sign * actual.z) < TOLERANCE &&
                abs(expected.w - sign * actual.w) < TOLERANCE
        assertTrue(close, "expected $expected, got $actual")
    }

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
