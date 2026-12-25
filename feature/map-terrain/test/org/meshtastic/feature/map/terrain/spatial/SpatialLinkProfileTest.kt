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
package org.meshtastic.feature.map.terrain.spatial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SpatialLinkProfileTest {
    private val flat = List(97) { 0.0 }

    // Regression: a link whose Fresnel zone is in the ground reads clear, or one that grazes the ground reads marginal.
    @Test
    fun `low antennas lose Fresnel clearance before losing line of sight`() {
        val low = linkProfile(LinkSpan(1335.84, 2.0, 2.0, 915.0), flat)
        assertEquals(LinkVerdict.Marginal, low.verdict)
        assertTrue(low.worst.clearance > 0)
        assertTrue(low.worst.fraction < 0.6)
        assertEquals(LinkVerdict.Blocked, linkProfile(LinkSpan(1335.84, 0.0, 0.0, 915.0), flat).verdict)
    }

    // Regression: the 60% rule's threshold moves, or a line under the ground where the zone has no radius reads clear.
    @Test
    fun `a sample is clear at six tenths of the zone and blocked once the line is in the ground`() {
        assertEquals(LinkVerdict.Clear, ProfileSample(0.5, 0.0, 6.0, 10.0).verdict)
        assertEquals(LinkVerdict.Marginal, ProfileSample(0.5, 0.0, 0.0, 10.0).verdict)
        assertEquals(LinkVerdict.Blocked, ProfileSample(0.0, 5.0, 4.0, 0.0).verdict)
    }

    // Regression: a zero frequency, a mast under the ground or a single ground point gives a profile of NaNs.
    @Test
    fun `a link that cannot be checked fails explicitly`() {
        assertFailsWith<IllegalArgumentException> { linkProfile(LinkSpan(1000.0, 2.0, 2.0, 0.0), flat) }
        assertFailsWith<IllegalArgumentException> { linkProfile(LinkSpan(1000.0, -1.0, 2.0, 915.0), flat) }
        assertFailsWith<IllegalArgumentException> { linkProfile(LinkSpan(1000.0, 2.0, 2.0, 915.0), listOf(0.0)) }
    }
}
