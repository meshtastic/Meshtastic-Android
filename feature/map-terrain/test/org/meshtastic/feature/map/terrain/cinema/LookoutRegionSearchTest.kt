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

import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.LatLon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

// Tile columns at zoom 10 by hand: x = floor((longitude + 180) / 360 * 1024).
class LookoutRegionSearchTest {
    private class Recording : ElevationTileSource {
        val columns = mutableSetOf<Int>()

        override suspend fun elevationTile(z: Int, x: Int, y: Int): ElevationTile? {
            if (z == LookoutSearch.GRID_ZOOM) columns += x
            return null
        }

        override suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds? = null

        override suspend fun finestDataZoom(): Int = LookoutSearch.GRID_ZOOM
    }

    @Test
    fun `two far apart regions are scanned without the ground between them`() = runTest(timeout = 10.seconds) {
        val west = GeoBounds(south = 40.0, west = -120.0, north = 40.2, east = -119.8)
        val east = GeoBounds(south = 40.0, west = -80.0, north = 40.2, east = -79.8)
        val summits = Recording()
        val headlands = Recording()
        DownloadedRegions.summits(listOf(west, east), summits)
        DownloadedRegions.headlands(listOf(west, east), headlands)
        assertEquals(setOf(170, 171, 284, 285), summits.columns)
        assertEquals(setOf(170, 171, 284, 285), headlands.columns)
    }

    @Test
    fun `sites 2 km apart across the antimeridian keep the lookout spacing`() {
        // 0.02 degrees of longitude at the equator is 0.02 * 111320 = 2226 m, inside the 3 km spacing.
        val west = LookoutSite(LatLon(0.0, 179.99), 500f, LookoutSiteKind.SUMMIT)
        val east = LookoutSite(LatLon(0.0, -179.99), 400f, LookoutSiteKind.SUMMIT)
        assertEquals(listOf(west), DownloadedRegions.spaced(listOf(west, east)))
    }

    @Test
    fun `a rooftop two overlapping regions both find is offered once`() = runTest(timeout = 10.seconds) {
        val region = GeoBounds(south = 40.0, west = -120.0, north = 40.2, east = -119.8)
        val tower =
            CityFootprint(
                outline =
                listOf(
                    LatLon(40.1, -119.9),
                    LatLon(40.1, -119.89974),
                    LatLon(40.1002, -119.89974),
                    LatLon(40.1002, -119.9),
                ),
                heightMeters = 100.0,
            )
        val search = DownloadedRegions.rooftops(listOf(region, region), center = null) { _, _ -> listOf(tower) }
        assertEquals(1, search?.tallest?.size)
        assertEquals(1, search?.neighbors?.size)
    }

    @Test
    fun `a region across the antimeridian is scanned on both sides`() = runTest(timeout = 10.seconds) {
        val source = Recording()
        DownloadedRegions.summits(listOf(GeoBounds(south = 0.0, west = 179.5, north = 0.5, east = -179.5)), source)
        assertEquals(setOf(1022, 1023, 0, 1), source.columns)
    }
}
