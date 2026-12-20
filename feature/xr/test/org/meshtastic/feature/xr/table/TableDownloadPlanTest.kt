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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TableDownloadPlanTest {
    // Inside tile x 2^(z-1), y 2^(z-1) - 1 at every zoom 0 through 15, so one tile per zoom: 16 in all.
    private val small = GeoBounds(south = 0.0001, west = 0.0001, north = 0.0002, east = 0.0002)

    @Test
    fun `zooms reach the building zoom when every tile fits`() {
        assertEquals(0..15, TableDownloadPlan.zooms(small, maxTiles = 16))
    }

    @Test
    fun `zooms stop one short when the deepest zoom would pass the tile limit`() {
        assertEquals(0..14, TableDownloadPlan.zooms(small, maxTiles = 15))
    }

    @Test
    fun `no zooms when not even zoom 0 fits`() {
        assertNull(TableDownloadPlan.zooms(small, maxTiles = 0))
    }

    @Test
    fun `no offer when a region holds the table as deep as a download would`() {
        val region = TableRegion(GeoBounds(-1.0, -1.0, 1.0, 1.0), maxZoom = 15)
        assertNull(TableDownloadPlan.offer(small, listOf(region), maxTiles = 16))
    }

    @Test
    fun `offers when the covering region stops short of the building zoom`() {
        val region = TableRegion(GeoBounds(-1.0, -1.0, 1.0, 1.0), maxZoom = 14)
        assertEquals(0..15, TableDownloadPlan.offer(small, listOf(region), maxTiles = 16))
    }

    @Test
    fun `offers when a deep region only overlaps the table`() {
        val region = TableRegion(GeoBounds(-1.0, -1.0, 0.00015, 1.0), maxZoom = 15)
        assertEquals(0..15, TableDownloadPlan.offer(small, listOf(region), maxTiles = 16))
    }

    @Test
    fun `an ended download from elsewhere leaves the offer to the regions`() {
        assertEquals(
            TableDownloadChip.Hidden,
            TableDownloadPlan.chip(TableDownloadProgress.Done, startedHere = false, offered = false),
        )
        assertEquals(
            TableDownloadChip.Offer,
            TableDownloadPlan.chip(TableDownloadProgress.Failed, startedHere = false, offered = true),
        )
    }

    @Test
    fun `a download started here shows how it ended`() {
        assertEquals(
            TableDownloadChip.Done,
            TableDownloadPlan.chip(TableDownloadProgress.Done, startedHere = true, offered = false),
        )
        assertEquals(
            TableDownloadChip.Retry,
            TableDownloadPlan.chip(TableDownloadProgress.Failed, startedHere = true, offered = true),
        )
    }

    @Test
    fun `a running download shows over the offer`() {
        assertEquals(
            TableDownloadChip.Running,
            TableDownloadPlan.chip(TableDownloadProgress.Running(1, 2), startedHere = false, offered = true),
        )
    }

    @Test
    fun `area wraps longitudes past the antimeridian into the downloader range`() {
        val wrapped = GeoBounds(south = 10.0, west = 179.0, north = 11.0, east = -179.0)
        assertEquals(wrapped, TableDownloadPlan.area(GeoBounds(south = 10.0, west = 179.0, north = 11.0, east = 181.0)))
        assertEquals(
            wrapped,
            TableDownloadPlan.area(GeoBounds(south = 10.0, west = -181.0, north = 11.0, east = -179.0)),
        )
    }

    @Test
    fun `a table across the antimeridian counts both edge columns`() {
        // Zoom 0 is 1 tile; zoom 1 is columns 1 and 0 in row 0, so 3 tiles by zoom 1 and only zoom 0 fits in 2.
        val across = GeoBounds(south = 10.0, west = 179.0, north = 11.0, east = 181.0)
        assertEquals(0..0, TableDownloadPlan.zooms(TableDownloadPlan.area(across), maxTiles = 2))
    }
}
