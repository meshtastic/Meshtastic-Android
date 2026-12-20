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
package org.meshtastic.feature.xr.showcase

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Apple's `ShowcaseSceneController.handle`: the sender at 1, the radio at 0.7, 0.3 s per sender, 1.5 s decay. */
class ShowcaseRackPulseTest {
    @Test
    fun `a packet lights the sender fully and the connected radio at seven tenths`() {
        val pulse = ShowcaseRackPulse()
        pulse.heard(from = 5, radio = 1, nowSeconds = 10.0)
        assertEquals(mapOf(5 to 1f, 1 to 0.7f), pulse.boosts(10.0))
    }

    @Test
    fun `a packet from the radio itself lights it once at full`() {
        val pulse = ShowcaseRackPulse()
        pulse.heard(from = 1, radio = 1, nowSeconds = 10.0)
        assertEquals(mapOf(1 to 1f), pulse.boosts(10.0))
    }

    @Test
    fun `a second packet from one sender inside its gap does not restart its pulse`() {
        val pulse = ShowcaseRackPulse()
        pulse.heard(from = 5, radio = null, nowSeconds = 10.0)
        pulse.heard(from = 5, radio = null, nowSeconds = 11.4)
        pulse.heard(from = 5, radio = null, nowSeconds = 11.6)
        // Restarted at 11.4, not 11.6: exp(-0.1 / 1.5) at 11.5.
        assertEquals(exp(-0.1 / 1.5).toFloat(), pulse.boosts(11.5).getValue(5), 1e-5f)
    }

    @Test
    fun `a pulse fades and is dropped once under the floor`() {
        val pulse = ShowcaseRackPulse()
        pulse.heard(from = 5, radio = null, nowSeconds = 0.0)
        // 1.5 * ln(50) = 5.87 s takes 1 under 0.02.
        assertEquals(exp(-1.0).toFloat(), pulse.boosts(1.5).getValue(5), 1e-5f)
        assertTrue(pulse.boosts(6.0).isEmpty())
        assertTrue(!pulse.active)
    }
}
