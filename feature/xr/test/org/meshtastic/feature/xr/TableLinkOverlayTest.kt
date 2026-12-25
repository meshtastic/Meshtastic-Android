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

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_table_link_hint_off_table
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TableLinkOverlayTest {
    private val nodes =
        listOf(SpatialNodeSnapshot(1, LatLon(47.61, -122.33)), SpatialNodeSnapshot(2, LatLon(47.62, -122.33)))

    // Regression: with both ends picked and one off the table the card asks for two taps, which drop the pair.
    @Test
    fun `a pair off the table is not asked for again`() {
        val ends = linkEnds(listOf(1, 2), nodes)

        assertEquals(Res.string.xr_table_link_hint_off_table, linkHint(first = null, ends, LinkCheck.OffTable))
        assertNull(linkHint(first = null, ends, check = null))
    }

    // Regression: closing in on one end leaves the other off the table, and the rod is still drawn out to it.
    @Test
    fun `a link stands on the table only while both its ends do`() {
        val ends = assertNotNull(linkEnds(listOf(1, 2), nodes))
        val back = assertNotNull(linkEnds(listOf(2, 1), nodes))

        // 0.01 degrees of latitude is about 1.1 km.
        assertTrue(ends.standOn(SpatialCircle(47.61, -122.33, 1500.0)))
        assertFalse(ends.standOn(SpatialCircle(47.61, -122.33, 800.0)))
        assertFalse(back.standOn(SpatialCircle(47.61, -122.33, 800.0)))
    }
}
