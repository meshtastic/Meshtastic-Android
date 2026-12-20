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

import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialCoverageTextureTest {
    private val box = GeoBounds(south = 47.55, west = -122.40, north = 47.65, east = -122.30)
    private val frame = SpatialFrame(box)
    private val center = LatLon(47.60, -122.35)
    private val size = 64

    private fun square(c: LatLon, halfDegrees: Double) = listOf(
        LatLon(c.latitude - halfDegrees, c.longitude - halfDegrees),
        LatLon(c.latitude - halfDegrees, c.longitude + halfDegrees),
        LatLon(c.latitude + halfDegrees, c.longitude + halfDegrees),
        LatLon(c.latitude + halfDegrees, c.longitude - halfDegrees),
        LatLon(c.latitude - halfDegrees, c.longitude - halfDegrees),
    )

    private fun band(dbm: Double, rgb: Int, halfDegrees: Double, holeHalfDegrees: Double? = null) = SpatialCoverageBand(
        dbm,
        null,
        rgb,
        listOf(
            SpatialCoveragePolygon(
                square(center, halfDegrees),
                listOfNotNull(holeHalfDegrees?.let { square(center, it) }),
            ),
        ),
    )

    private fun estimate(
        vararg bands: SpatialCoverageBand,
        range: Double? = 3_000.0,
        node: Int? = 1,
        created: Long = 0,
    ) = SpatialCoverageEstimate("id", node, center, range, box, created, bands.toList())

    private fun render(vararg estimates: SpatialCoverageEstimate) =
        assertNotNull(SpatialCoverageTexture.render(estimates.toList(), frame, size, size))

    /** The pixel a coordinate lands on. */
    private fun SpatialCoverageImage.at(coordinate: LatLon): Int {
        val (x, y) = SpatialCoverageTexture.canvasPoint(coordinate, frame, width, height)
        return argb[min(y.toInt(), height - 1) * width + min(x.toInt(), width - 1)]
    }

    private fun east(meters: Double) = LatLon(
        center.latitude,
        center.longitude + meters / (Geodesy.METERS_PER_DEGREE_LATITUDE * cos(center.latitude * PI / 180)),
    )

    private fun north(degrees: Double) = LatLon(center.latitude + degrees, center.longitude)

    @Test
    fun `bounds corners land on the image corners with north at the top`() {
        val (westX, northY) = SpatialCoverageTexture.canvasPoint(LatLon(box.north, box.west), frame, size, size)
        val (eastX, southY) = SpatialCoverageTexture.canvasPoint(LatLon(box.south, box.east), frame, size, size)
        assertEquals(0.0, westX, 1e-6)
        assertEquals(0.0, northY, 1e-6)
        assertEquals(64.0, eastX, 1e-6)
        assertEquals(64.0, southY, 1e-6)
    }

    @Test
    fun `canvas points match the terrain texture coordinates`() {
        val grid = SpatialHeightGrid(2, 2, FloatArray(4), BooleanArray(4), baseElevation = 0f, maxElevation = 0f)
        val geometry =
            SpatialTerrainGeometry(grid, SpatialModelTransform(frame, baseElevation = 0.0, maxElevation = 0.0))
        // Vertices well inside the disk keep their grid coordinate.
        val vertices = listOf(geometry.columns / 2 to geometry.rows / 2, geometry.columns / 3 to geometry.rows / 2 + 5)
        for ((i, j) in vertices) {
            val latitude = box.north - (box.north - box.south) * j / (geometry.rows - 1)
            val longitude = box.west + (box.east - box.west) * i / (geometry.columns - 1)
            val (x, y) = SpatialCoverageTexture.canvasPoint(LatLon(latitude, longitude), frame, size, size)
            val index = j * geometry.columns + i
            // The terrain's v runs up from the south edge; image rows run down from the north edge.
            assertEquals(geometry.textureCoordinates[index * 2], (x / size).toFloat(), 1e-4f)
            assertEquals(geometry.textureCoordinates[index * 2 + 1], (1 - y / size).toFloat(), 1e-4f)
        }
    }

    @Test
    fun `band is opaque inside and shadow fills the rest of the range`() {
        val image = render(estimate(band(-100.0, BLUE, halfDegrees = 0.01)))
        assertEquals(OPAQUE_BLUE, image.at(center))
        assertEquals(SHADOW, image.at(east(2_000.0)))
        // The corners of the box are past the 3 km range.
        assertEquals(0, image.argb[0])
        assertEquals(0, image.argb[size * size - 1])
    }

    @Test
    fun `holes stay shadow`() {
        val image = render(estimate(band(-100.0, RED, halfDegrees = 0.015, holeHalfDegrees = 0.005)))
        assertEquals(SHADOW, image.at(center))
        assertEquals(OPAQUE_RED, image.at(north(0.01)))
    }

    @Test
    fun `no range means no shadow`() {
        val image = render(estimate(band(-100.0, RED, halfDegrees = 0.01), range = null))
        assertEquals(0, image.at(east(2_000.0)))
    }

    @Test
    fun `stronger band paints over weaker`() {
        val image = render(estimate(band(-120.0, RED, halfDegrees = 0.02), band(-90.0, BLUE, halfDegrees = 0.008)))
        assertEquals(OPAQUE_BLUE, image.at(center))
        assertEquals(OPAQUE_RED, image.at(north(0.014)))
    }

    @Test
    fun `the weakest band is outlined in a darker shade`() {
        val image = render(estimate(band(-100.0, BLUE, halfDegrees = 0.01), range = null))
        // 60% of 0xFF is 0x99.
        assertEquals(0xFF000099.toInt(), image.at(LatLon(center.latitude, center.longitude - 0.01)))
    }

    @Test
    fun `the newest estimate is on top and its shadow darkens the older one`() {
        val older = estimate(band(-100.0, RED, halfDegrees = 0.02), range = null, created = 1)
        val newer = estimate(band(-100.0, BLUE, halfDegrees = 0.008), created = 2)
        val image = render(newer, older)
        assertEquals(OPAQUE_BLUE, image.at(center))
        // 45% black over opaque red: red falls to 255 * (255 - 115) / 255 = 140.
        assertEquals(0xFF8C0000.toInt(), image.at(north(0.014)))
    }

    @Test
    fun `nothing to draw gives no image`() {
        assertNull(SpatialCoverageTexture.render(emptyList(), frame, size, size))
    }

    @Test
    fun `range ring is round and closed`() {
        val ring = SpatialCoverageTexture.rangeRing(center, radiusMeters = 5_000.0, segments = 64)
        assertEquals(65, ring.size)
        assertEquals(ring.first(), ring.last())
        val circle = SpatialCircle(center.latitude, center.longitude, radiusMeters = 0.0)
        assertTrue(ring.all { abs(circle.distanceMeters(it) - 5_000.0) < 25.0 })
    }

    @Test
    fun `the drape in selected mode holds only the selected node`() {
        val mine = estimate(band(-100.0, RED, halfDegrees = 0.01), node = 1, created = 1)
        val theirs = estimate(band(-90.0, BLUE, halfDegrees = 0.01), node = 2, created = 2)
        val all = listOf(mine, theirs)

        fun drape(mode: SpatialCoverageMode, selected: Int) =
            SpatialCoverageTexture.drape(all, mode, selected, frame, width = 96, height = size)

        val drape = assertNotNull(drape(SpatialCoverageMode.SELECTED, selected = 1))
        assertEquals(96, drape.image.width)
        assertEquals(OPAQUE_RED, drape.image.at(center))
        assertEquals(listOf(-100.0), drape.legend.map { it.dbm })
        assertNull(drape(SpatialCoverageMode.OFF, selected = 1))
        assertNull(drape(SpatialCoverageMode.SELECTED, selected = 3))
    }

    private companion object {
        const val RED = 0xFF0000
        const val BLUE = 0x0000FF
        const val OPAQUE_RED = 0xFFFF0000.toInt()
        const val OPAQUE_BLUE = 0xFF0000FF.toInt()

        /** 45% black: 0.45 * 255 = 114.75, stored as 115. */
        const val SHADOW = 0x73000000
    }
}
