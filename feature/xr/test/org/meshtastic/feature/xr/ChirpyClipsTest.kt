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
import kotlin.test.assertNull

class ChirpyClipsTest {
    private val all = listOf(CHIRPY_IDLE, CHIRPY_WAVE, CHIRPY_HOP)

    @Test
    fun `opening Full Space waves and a message hops`() {
        assertEquals("wave", chirpyClip(ChirpyEvent.FullSpaceOpened, all))
        assertEquals("hop", chirpyClip(ChirpyEvent.MessageArrived, all))
    }

    @Test
    fun `a model without the wanted clip falls back to the other one-shot and never to idle`() {
        assertEquals("wave", chirpyClip(ChirpyEvent.MessageArrived, listOf("idle", "wave")))
        assertEquals("hop", chirpyClip(ChirpyEvent.FullSpaceOpened, listOf("idle", "hop")))
        assertNull(chirpyClip(ChirpyEvent.MessageArrived, listOf("idle")))
    }

    @Test
    fun `Chirpy stands past the left edge of a one meter panel`() {
        // Half of 1.0 m plus 0.12 m clearance, to the left.
        assertEquals(-0.62f, chirpyPerch(1.0f, 0.6f).x, 1e-6f)
        assertEquals(-0.92f, chirpyPerch(1.6f, 1.0f).x, 1e-6f)
    }

    @Test
    fun `Chirpy keeps his clearance on a panel shrunk onto a room's screen`() {
        // A 1.0 m panel at half scale: 0.5 m plus 0.12 m of clearance, which is 0.24 m in the panel's own space.
        assertEquals(-0.74f, chirpyPerch(1.0f, 0.6f, 0.5f).x, 1e-6f)
    }

    @Test
    fun `Chirpy stands on the panel's bottom edge whatever its height`() {
        // Half the panel's height below its center: the edge the screen anchor keeps clear of the sill.
        assertEquals(-0.3f, chirpyPerch(1.0f, 0.6f).y, 1e-6f)
        assertEquals(-0.5f, chirpyPerch(1.6f, 1.0f).y, 1e-6f)
    }
}
