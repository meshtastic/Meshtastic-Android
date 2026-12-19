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

import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals

class SpatialPlaceLabelsTest {
    /** A hundred points to the degree, x east and y south. */
    private val point: (LatLon) -> Vec2 = { Vec2((it.longitude * 100).toFloat(), (-it.latitude * 100).toFloat()) }

    /** Ten points a letter and ten high: a two-letter name is 20 by 10. */
    private val measure: (String, PlaceStyle) -> Vec2 = { text, _ -> Vec2(text.length * 10f, 10f) }

    private fun label(
        name: String,
        kind: PlaceKind = PlaceKind.Town,
        east: Double = 0.0,
        south: Double = 0.0,
        minZoom: Double = 5.0,
        rank: Int = 5,
    ) = PlaceLabel(name, LatLon(-south, east), kind, minZoom, rank)

    private fun placed(
        labels: List<PlaceLabel>,
        zoom: Double = 10.0,
        radius: Float = 500f,
        maxLabels: Int = 48,
        maxWidth: Float = Float.POSITIVE_INFINITY,
    ) = SpatialPlaceLabels.place(labels, zoom, radius, point, measure, maxLabels, maxWidth).map { it.text }

    @Test
    fun `a city takes the spot over a town of higher population rank`() {
        val labels = listOf(label("Bb", PlaceKind.Town, east = 0.1, rank = 9), label("Aa", PlaceKind.City, rank = 1))

        assertEquals(listOf("Aa"), placed(labels))
    }

    @Test
    fun `within a kind the bigger place takes the spot`() {
        val labels = listOf(label("Abe", rank = 3), label("Zed", rank = 8))

        assertEquals(listOf("Zed"), placed(labels))
    }

    @Test
    fun `a name inside another's padding is dropped and one clear of it is kept`() {
        // Boxes 20 wide with 4 of padding each: centers under 28 apart crowd.
        val labels = listOf(label("Aa"), label("Bb", east = 0.27), label("Cc", east = 0.29))

        assertEquals(listOf("Aa", "Cc"), placed(labels))
    }

    @Test
    fun `a name with a corner past the disk share is left out`() {
        // The limit is 94 of 100. In: far corner at 90 by 5. Out: center at 90 but far corner at 15 by 95.
        val labels = listOf(label("In", east = 0.8), label("Out", south = 0.9))

        assertEquals(listOf("In"), placed(labels, radius = 100f))
    }

    @Test
    fun `a name is held back until the map zoom reaches its min zoom`() {
        val labels = listOf(label("Aa", minZoom = 9.5))

        assertEquals(emptyList<String>(), placed(labels, zoom = 9.4))
        assertEquals(listOf("Aa"), placed(labels, zoom = 9.5))
    }

    @Test
    fun `no more names are placed than the cap`() {
        val labels = listOf("Aa", "Bb", "Cc", "Dd", "Ee").mapIndexed { i, name -> label(name, east = i * 0.5) }

        assertEquals(listOf("Aa", "Bb", "Cc"), placed(labels, maxLabels = 3))
    }

    @Test
    fun `a name too wide to print takes no space from the names after it`() {
        // The 100-wide city would crowd the town 30 away; at the 50 limit it is skipped. A 50-wide name still fits.
        val labels =
            listOf(
                label("Aaaaaaaaaa", PlaceKind.City),
                label("Bb", east = 0.3),
                label("Ccccc", east = 2.0),
            )

        assertEquals(listOf("Bb", "Ccccc"), placed(labels, maxWidth = 50f))
    }

    @Test
    fun `tiles are read one zoom past the style zoom and lower when over the tile budget`() {
        // 360 / 1024 degrees across 1024 points is the zoom 12 map: 256 points to the tile.
        val zoomTwelve = GeoBounds(south = 0.0, west = 0.0, north = 0.3515625, east = 0.3515625)
        assertEquals(12.0, SpatialPlaceLabels.styleZoom(zoomTwelve), 1e-9)

        // A little narrower, and off the tile edges: 8 by 8 tiles at zoom 13.
        val bounds = GeoBounds(south = 0.001, west = 0.0, north = 0.35, east = 0.35)
        assertEquals(13, SpatialPlaceLabels.tileZoom(bounds, 0..15))
        assertEquals(12, SpatialPlaceLabels.tileZoom(bounds, 0..15, maxTiles = 63))
        assertEquals(11, SpatialPlaceLabels.tileZoom(bounds, 8..11))
        assertEquals(14, SpatialPlaceLabels.tileZoom(bounds, 14..15))
    }
}
