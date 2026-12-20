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

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Kept sites are found again when a download is added or removed, as apple's site cache does. */
class LookoutSiteCacheTest {
    private val a = GeoBounds(46.0, -122.0, 47.0, -121.0)
    private val b = GeoBounds(36.0, -119.0, 37.0, -118.0)
    private val sites =
        listOf(
            LookoutSite(LatLon(46.85, -121.76), 4392f, LookoutSiteKind.SUMMIT),
            LookoutSite(LatLon(46.27, -124.05), 31f, LookoutSiteKind.COAST, facing = 270.0),
        )

    @Test
    fun `sites come back for the same downloads in any order`() {
        val text = LookoutSiteCache.encode(LookoutSiteCache.key(listOf(a, b)), sites)
        assertEquals(sites, LookoutSiteCache.decode(text, LookoutSiteCache.key(listOf(b, a))))
    }

    @Test
    fun `adding a download searches again`() {
        val text = LookoutSiteCache.encode(LookoutSiteCache.key(listOf(a)), sites)
        assertNull(LookoutSiteCache.decode(text, LookoutSiteCache.key(listOf(a, b))))
    }
}
