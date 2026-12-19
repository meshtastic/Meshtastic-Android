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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CinemaModelStandLayoutTest {
    /** A handheld radio: 10 cm tall, 6 cm wide on its stand. */
    private val handheld = CinemaModelStandLayout.Size(height = 0.1f, halfWidth = 0.03f)

    /** A 300 pt card, about 22 cm wide. */
    private val cardWidth = 0.22f

    @Test
    fun `at real size the card hangs a hand's width out with its bottom at half the model's height`() {
        val offset = CinemaModelStandLayout.cardOffset(handheld, zoom = 1f, cardWidth = cardWidth, cardHeight = 0.2f)
        assertClose(0.2f, offset.x)
        assertClose(0.05f + 0.1f, offset.y)
        assertEquals(0f, offset.z)
    }

    @Test
    fun `a flat tracker gets the same room beside it as a small radio`() {
        val tracker = CinemaModelStandLayout.Size(height = 0.012f, halfWidth = 0.025f)
        val offset = CinemaModelStandLayout.cardOffset(tracker, zoom = 1f, cardWidth = cardWidth, cardHeight = 0.2f)
        assertClose(0.04f + 0.1f, offset.y)
    }

    @Test
    fun `made larger the model never runs into the card and the card's bottom stays within reach`() {
        for (zoom in listOf(1f, 2f, 3f, 4f, 5f)) {
            val offset = CinemaModelStandLayout.cardOffset(handheld, zoom, cardWidth, cardHeight = 0.45f)
            assertTrue(
                offset.x - cardWidth / 2 >= handheld.halfWidth * zoom + 0.04f - 1e-6f,
                "card hits model at $zoom",
            )
            val bottom = offset.y - 0.45f / 2
            assertTrue(bottom <= 0.1f + 1e-6f && bottom >= 0.05f - 1e-6f, "card bottom $bottom at $zoom")
        }
    }

    @Test
    fun `the zoom is held between real size and five times it`() {
        assertEquals(1f, CinemaModelStandLayout.clampZoom(0.2f))
        assertEquals(3f, CinemaModelStandLayout.clampZoom(3f))
        assertEquals(5f, CinemaModelStandLayout.clampZoom(12f))
        assertEquals(1f, CinemaModelStandLayout.clampZoom(Float.NaN))
    }

    @Test
    fun `the stand stands a little below the eye and rises for a standing viewer`() {
        assertVec(Vec3(-0.35f, 1.05f, -0.6f), CinemaModelStandLayout.place())
        assertVec(Vec3(-0.35f, 1.35f, -0.6f), CinemaModelStandLayout.place(posture = CinemaPosture.Standing))
    }

    @Test
    fun `the stand turns its front toward the seat`() {
        // atan2(0.35, 0.6) = 0.52807 rad, so (0, sin 0.26404, 0, cos 0.26404).
        val turn = CinemaModelStandLayout.facing(CinemaModelStandLayout.place())
        assertClose(0f, turn.x)
        assertClose(0.26098f, turn.y)
        assertClose(0f, turn.z)
        assertClose(0.96534f, turn.w)
    }

    private fun assertClose(expected: Float, actual: Float) =
        assertTrue(abs(expected - actual) < 1e-4f, "expected $expected, got $actual")

    private fun assertVec(expected: Vec3, actual: Vec3) {
        assertClose(expected.x, actual.x)
        assertClose(expected.y, actual.y)
        assertClose(expected.z, actual.z)
    }
}
