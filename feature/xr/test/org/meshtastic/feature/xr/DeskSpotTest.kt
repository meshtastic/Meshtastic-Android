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

import kotlin.math.abs
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The plane rule read from SceneCore 1.0.1's `MovableComponent`: inside half the extents, under 0.2 m off. */
class DeskSpotTest {
    @Test
    fun `a drop over a 1 by 0_6 m table settles on its surface below the drop`() {
        assertEquals(DeskSpot(0.1f, -0.2f), deskSpot(0.1f, 0.05f, -0.2f, width = 1f, depth = 0.6f))
    }

    // Extents are the plane's full size, so the edge is at half of them.
    @Test
    fun `a drop past half the width or half the depth misses the table`() {
        assertEquals(
            listOf(null, null, DeskSpot(0.49f, 0.29f)),
            listOf(
                deskSpot(0.51f, 0f, 0f, width = 1f, depth = 0.6f),
                deskSpot(0f, 0f, -0.31f, width = 1f, depth = 0.6f),
                deskSpot(0.49f, 0f, 0.29f, width = 1f, depth = 0.6f),
            ),
        )
    }

    @Test
    fun `a drop 0_2 m or more above the table misses it and one just under snaps`() {
        assertEquals(
            listOf(null, DeskSpot(0f, 0f)),
            listOf(deskSpot(0f, 0.2f, 0f, width = 1f, depth = 1f), deskSpot(0f, 0.19f, 0f, width = 1f, depth = 1f)),
        )
    }

    // Dragging the table under a desk must not pop it up onto the desk.
    @Test
    fun `a drop well under the table misses it`() {
        assertNull(deskSpot(0f, -0.3f, 0f, width = 1f, depth = 1f))
    }

    // A right-handed turn of θ about +y takes forward (0, 0, -1) to (-sin θ, 0, -cos θ); adding 0 folds -0 into 0.
    @Test
    fun `the level heading is the turn from -z to the forward laid flat`() {
        val headings =
            listOf(
                levelYawDegrees(0f, -1f),
                levelYawDegrees(-1f, 0f),
                levelYawDegrees(1f, 0f),
                levelYawDegrees(-0.5f, -0.5f),
                abs(levelYawDegrees(0f, 1f)),
            )

        assertEquals(listOf(0f, 90f, -90f, 45f, 180f), headings.map { round(it * 1000f) / 1000f + 0f })
    }

    @Test
    fun `an entity facing straight along the normal lands with no turn`() {
        assertEquals(0f, levelYawDegrees(0f, 0f))
    }
}
