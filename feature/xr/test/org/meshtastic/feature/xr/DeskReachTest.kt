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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeskReachTest {
    private val desk = DeskExtents(width = 1.2f, depth = 0.8f)

    @Test
    fun `a table beside the desk lands inset by its radius so none of it hangs off the edge`() {
        // Half width 0.6 less radius 0.2 is 0.4; the table at x 1.0 is 0.6 from there.
        val reach = deskReach(1.0f, 0f, 0f, desk, radius = 0.2f, reach = 3f)
        assertSpot(0.4f, 0f, reach)
        assertEquals(0.6f, reach!!.distance, EPSILON)
    }

    @Test
    fun `a desk smaller than the table takes it at its middle`() {
        val reach = deskReach(0.5f, 0f, -0.5f, DeskExtents(0.3f, 0.3f), radius = 0.25f, reach = 3f)
        assertSpot(0f, 0f, reach)
    }

    @Test
    fun `a desk farther than the reach is not a target`() {
        // 3 to the side and 4 above: 5 away.
        assertNull(deskReach(3.6f, 4f, 0f, desk, radius = 0f, reach = 4.9f))
    }

    @Test
    fun `the nearest desk wins over one listed first`() {
        val far = DeskReach(DeskSpot(0f, 0f), 2f)
        val near = DeskReach(DeskSpot(0f, 0f), 0.5f)
        assertEquals(2, nearestDesk(listOf(far, null, near)))
        assertNull(nearestDesk(listOf(null, null)))
    }

    @Test
    fun `the chip stays while the table is anchored so it can always be let go`() {
        assertTrue(deskChipShown(started = false, anchored = true, canSnap = false, mayPrompt = false))
    }

    @Test
    fun `the chip hides once nothing can snap and the prompt was already spent`() {
        assertFalse(deskChipShown(started = true, anchored = false, canSnap = false, mayPrompt = false))
        assertTrue(deskChipShown(started = true, anchored = false, canSnap = false, mayPrompt = true))
        assertFalse(deskChipShown(started = false, anchored = false, canSnap = true, mayPrompt = true))
    }

    private fun assertSpot(x: Float, z: Float, reach: DeskReach?) {
        assertEquals(x, reach!!.spot.x, EPSILON)
        assertEquals(z, reach.spot.z, EPSILON)
    }
}

private const val EPSILON = 1e-5f
