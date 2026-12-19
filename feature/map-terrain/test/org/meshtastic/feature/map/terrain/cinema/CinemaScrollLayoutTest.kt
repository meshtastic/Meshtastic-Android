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

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class CinemaScrollLayoutTest {
    // The castle's roster anchor; castle_tower.py made it from a 1.1 by 0.733 m parchment (ROSTER).
    private val roster = CinemaScrollLayout(width = 1.221f, height = 0.832f)

    @Test
    fun `a castle anchor gives back the parchment the render script sized it from`() {
        assertClose(1.1f, roster.parchmentWidth)
        assertClose(0.733f, roster.parchmentHeight)
        // The trace route scroll, TRACE in castle_tower.py: 1.04 by 0.851 m.
        val trace = CinemaScrollLayout(width = 1.1544f, height = 0.9446f)
        assertClose(1.04f, trace.parchmentWidth)
        assertClose(0.851f, trace.parchmentHeight)
    }

    @Test
    fun `the bottom roller rides from the anchor's foot up to the top roller as the scroll rolls up`() {
        // Roller 0.0495 m. Let down, its bottom edge is the anchor's: -0.416 + 0.02475.
        assertClose(-0.39125f, roster.bottomRollerY(1f))
        assertClose(0.733f, roster.shownHeight(1f))
        // Rolled up, it sits one roller under the top one, at 0.39125.
        assertClose(0.34175f, roster.bottomRollerY(0f))
        assertClose(0.39125f, roster.topRollerY)
        assertClose(0f, roster.shownHeight(0f))
        // Half way, half the parchment shows.
        assertClose(-0.02475f, roster.bottomRollerY(0.5f))
        // Past either end it stops.
        assertClose(-0.39125f, roster.bottomRollerY(1.5f))
    }

    private fun assertClose(expected: Float, actual: Float) =
        assertTrue(abs(expected - actual) < 1e-4f, "expected $expected, got $actual")
}
