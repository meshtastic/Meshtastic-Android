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
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

internal val SEATTLE = LatLon(47.6062, -122.3321)
private const val METERS_PER_LAT = Geodesy.METERS_PER_DEGREE_LATITUDE
private val METERS_PER_LON = METERS_PER_LAT * cos(SEATTLE.latitude * PI / 180)

/** The point [east] and [north] meters from [SEATTLE]. */
internal fun seattle(east: Double, north: Double) =
    LatLon(SEATTLE.latitude + north / METERS_PER_LAT, SEATTLE.longitude + east / METERS_PER_LON)

/** A rectangle [width] by [depth] meters, centered [east] and [north] meters from [SEATTLE]. */
internal fun block(
    width: Double,
    depth: Double = width,
    east: Double = 0.0,
    north: Double = 0.0,
    height: Double?,
    minHeight: Double = 0.0,
) = CityFootprint(
    listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (x, y) ->
        seattle(east + x * width / 2, north + y * depth / 2)
    },
    height,
    minHeight,
)

class RooftopSitesTest {
    private val cityBox = boxAround(0.1, 0.15)

    private fun boxAround(dLat: Double, dLon: Double) = GeoBounds(
        south = SEATTLE.latitude - dLat,
        west = SEATTLE.longitude - dLon,
        north = SEATTLE.latitude + dLat,
        east = SEATTLE.longitude + dLon,
    )

    private fun rooftop(side: Double, east: Double = 0.0, north: Double = 0.0, height: Double) =
        Rooftop(seattle(east, north), height, block(side, east = east, north = north, height = height).outline)

    /** Meters east and north of [b] from [a]. */
    private fun offset(a: LatLon, b: LatLon) =
        Meters((b.longitude - a.longitude) * METERS_PER_LON, (b.latitude - a.latitude) * METERS_PER_LAT)

    @Test
    fun `the tallest buildings come first and buildings with no height are left out`() {
        val rooftops =
            RooftopSites.tallest(
                listOf(
                    block(40.0, east = 0.0, height = 80.0),
                    block(40.0, east = 600.0, height = 200.0),
                    block(40.0, east = -600.0, height = 120.0),
                    block(40.0, east = 1_200.0, height = null),
                ),
            )
        assertEquals(listOf(200.0, 120.0, 80.0), rooftops.map { it.heightMeters })
    }

    @Test
    fun `a building beside a taller one is the same tower and is left out`() {
        val rooftops =
            RooftopSites.tallest(
                listOf(
                    block(40.0, height = 180.0),
                    // The podium, 60 m off the tower's middle.
                    block(40.0, east = 60.0, height = 40.0),
                    block(40.0, east = 400.0, height = 90.0),
                ),
            )
        assertEquals(listOf(180.0, 90.0), rooftops.map { it.heightMeters })
    }

    @Test
    fun `a roof too small to stand on like a spire is left out`() {
        val rooftops =
            RooftopSites.tallest(listOf(block(6.0, height = 300.0), block(30.0, east = 500.0, height = 150.0)))
        assertEquals(listOf(150.0), rooftops.map { it.heightMeters })
    }

    @Test
    fun `no more rooftops than asked for and each is on its own roof`() {
        val footprints = List(20) { block(30.0, east = it * 300.0, height = 50.0 + it) }
        val rooftops = RooftopSites.tallest(footprints, count = 5)
        assertEquals(5, rooftops.size)
        assertEquals(69.0, rooftops.first().heightMeters)
        for (rooftop in rooftops) {
            val own = footprints.single { it.heightMeters == rooftop.heightMeters }
            assertTrue(RooftopSites.isOnRoof(own.outline, rooftop.coordinate))
        }
    }

    @Test
    fun `a concave roof is stood on inside its outline where the corners average falls outside`() {
        // A U open to the north, 60 m wide with arms 20 m wide and 50 m long: its corners average to the gap.
        val corners = listOf(-30 to 0, 30 to 0, 30 to 50, 10 to 50, 10 to 20, -10 to 20, -10 to 50, -30 to 50)
        val outline = corners.map { (x, y) -> seattle(x.toDouble(), y.toDouble()) }
        assertFalse(RooftopSites.isOnRoof(outline, seattle(0.0, 30.0)))
        val rooftop = RooftopSites.tallest(listOf(CityFootprint(outline, 120.0))).single()
        assertTrue(RooftopSites.isOnRoof(outline, rooftop.coordinate))
    }

    @Test
    fun `a tower drawn only in parts is found in the second pass over a shorter plain building`() =
        runTest(timeout = 10.seconds) {
            val plain = block(40.0, east = -500.0, height = 260.0)
            val tier = block(27.0, height = 286.0)
            val lowerTier = block(35.0, height = 280.0)
            val reads = ArrayList<Pair<GeoBounds, Int>>()
            val found =
                RooftopSites.search(cityBox, maxTiles = 160) { bounds, maxTiles ->
                    reads += bounds to maxTiles
                    // The whole box is read coarsely, without the parts; a small box finely, with them.
                    if (bounds == cityBox) listOf(plain) else listOf(plain, tier, lowerTier)
                }
            assertEquals(listOf(286.0, 260.0), found.tallest.map { it.heightMeters })
            assertEquals(listOf(160, RooftopSites.REFINE_TILES), reads.map { it.second })
        }

    @Test
    fun `boxes round neighboring rooftops are joined and a rooftop far off keeps its own`() {
        val rooftops =
            RooftopSites.tallest(
                listOf(
                    block(40.0, height = 200.0),
                    block(40.0, east = 500.0, height = 180.0),
                    block(40.0, east = 8_000.0, height = 150.0),
                ),
            )
        val boxes = RooftopSites.refineBoxes(rooftops, cityBox)
        assertEquals(2, boxes.size)
        for (rooftop in rooftops) {
            val c = rooftop.coordinate
            assertTrue(boxes.any { c.latitude in it.south..it.north && c.longitude in it.west..it.east })
        }
        assertTrue(
            boxes.all {
                it.west >= cityBox.west &&
                    it.east <= cityBox.east &&
                    it.south >= cityBox.south &&
                    it.north <= cityBox.north
            },
        )
    }

    @Test
    fun `a rooftop past the search box edge gets no box so none is inside out`() {
        val box = boxAround(0.01, 0.01)
        val rooftops =
            RooftopSites.tallest(listOf(block(40.0, height = 200.0), block(40.0, east = 3_000.0, height = 250.0)))
        val boxes = RooftopSites.refineBoxes(rooftops, box)
        assertEquals(1, boxes.size)
        assertTrue(boxes.all { it.west <= it.east && it.south <= it.north })
    }

    @Test
    fun `a roof is measured in square meters`() {
        assertTrue(abs(RooftopSites.roofArea(block(20.0, height = 10.0).outline) - 400) < 4)
        assertEquals(0.0, RooftopSites.roofArea(listOf(SEATTLE)))
    }

    @Test
    fun `the search is cut to twelve kilometers round the map center and never grows the box`() {
        val wide = RooftopSites.searchBox(boxAround(2.0, 2.0), SEATTLE)
        // 12 km is 12000 / 111320 degrees of latitude, and that over cos 47.6062 degrees of longitude.
        assertEquals(0.10780, wide.north - SEATTLE.latitude, 1e-5)
        assertEquals(0.10780, SEATTLE.latitude - wide.south, 1e-5)
        assertEquals(0.15987, wide.east - SEATTLE.longitude, 1e-4)
        val small = boxAround(0.01, 0.01)
        assertEquals(small, RooftopSites.searchBox(small))
    }

    @Test
    fun `a sky deck hangs out from the face whose view the other towers block least`() {
        val tower = rooftop(40.0, height = 250.0)
        // Tall towers to the south and the east; the west and north are open, the west a little less.
        val others =
            listOf(
                tower,
                rooftop(30.0, north = -300.0, height = 220.0),
                rooftop(30.0, east = 300.0, height = 200.0),
                rooftop(30.0, east = -900.0, height = 150.0),
            )
        val deck = assertNotNull(RooftopSites.deck(tower, others))
        assertTrue(deck.facing < 1 || deck.facing > 359, "${deck.facing}")
        // The seat is over the street, the overhang out from the middle of the north face.
        val seat = offset(tower.coordinate, deck.coordinate)
        assertEquals(0.0, seat.east, 0.5)
        assertEquals(20 + RooftopSites.DECK_OVERHANG_METERS, seat.north, 0.5)
    }

    @Test
    fun `with nothing round it a sky deck hangs off the widest face and none off a roof with no outline`() {
        // 60 m east to west, 20 m north to south: the north and south faces are the wide ones.
        val outline = block(60.0, 20.0, height = 200.0).outline
        val deck = assertNotNull(RooftopSites.deck(Rooftop(SEATTLE, 200.0, outline), emptyList()))
        assertTrue(abs(deck.facing) < 1 || abs(deck.facing - 180) < 1, "${deck.facing}")
        assertNull(RooftopSites.deck(Rooftop(SEATTLE, 200.0), emptyList()))
    }

    @Test
    fun `a tower close enough to be left out of the picker still blocks a sky deck view`() =
        runTest(timeout = 10.seconds) {
            val tower = block(40.0, height = 250.0)
            val neighbor = block(30.0, north = -70.0, height = 230.0)
            val found = RooftopSites.search(boxAround(0.01, 0.01)) { _, _ -> listOf(tower, neighbor) }
            assertEquals(listOf(250.0), found.tallest.map { it.heightMeters })
            assertEquals(listOf(250.0, 230.0), found.neighbors.map { it.heightMeters })
            val deck = assertNotNull(RooftopSites.deck(found.tallest.single(), found.neighbors))
            assertTrue(abs(deck.facing - 180) > 45, "${deck.facing}")
        }

    @Test
    fun `a building under half the tower height like its podium does not count against a face`() {
        val tower = rooftop(40.0, height = 250.0)
        val alone = assertNotNull(RooftopSites.deck(tower, emptyList()))
        // Off the face the deck hangs from alone: a tower there turns the deck away, a podium does not.
        val south = offset(tower.coordinate, alone.coordinate) * 3.0
        fun beside(height: Double) = rooftop(30.0, east = south.east, north = south.north, height = height)
        assertEquals(alone, RooftopSites.deck(tower, listOf(beside(100.0))))
        assertTrue(abs(assertNotNull(RooftopSites.deck(tower, listOf(beside(250.0)))).facing - alone.facing) > 45)
    }

    @Test
    fun `the point behind a sky deck seat is inside the tower it hangs off`() {
        val tower = rooftop(40.0, height = 250.0)
        val deck = assertNotNull(RooftopSites.deck(tower, listOf(tower)))
        assertFalse(RooftopSites.isOnRoof(tower.outline, deck.coordinate))
        assertTrue(RooftopSites.isOnRoof(tower.outline, RooftopSites.towerBehind(deck.coordinate, deck.facing)))
    }

    @Test
    fun `the face is the overhang back from the seat and the point inside the tower further back`() {
        val seat = LatLon(47.6045, -122.3305)
        val face = RooftopSites.faceBehind(seat, 90.0)
        val inside = RooftopSites.towerBehind(seat, 90.0)
        val metersPerLon = METERS_PER_LAT * cos(seat.latitude * PI / 180)
        assertEquals(RooftopSites.DECK_OVERHANG_METERS, (seat.longitude - face.longitude) * metersPerLon, 0.01)
        assertEquals(seat.latitude, face.latitude, 1e-9)
        assertTrue(inside.longitude < face.longitude)
    }

    @Test
    fun `two far apart basemap regions are each searched and the gap between them is not`() =
        runTest(timeout = 10.seconds) {
            val west = GeoBounds(south = 40.0, west = -120.0, north = 40.2, east = -119.8)
            val east = GeoBounds(south = 40.0, west = -80.0, north = 40.2, east = -79.8)
            val boxes = mutableListOf<GeoBounds>()
            DownloadedRegions.rooftops(listOf(west, east), center = null) { box, _ ->
                boxes += box
                emptyList()
            }
            // The old midpoint box sat at -99.9, inside neither download.
            assertEquals(2, boxes.size)
            assertTrue(boxes.none { -99.9 in it.west..it.east })
            assertTrue(boxes.any { it.west >= west.west && it.east <= west.east })
            assertTrue(boxes.any { it.west >= east.west && it.east <= east.east })
        }
}
