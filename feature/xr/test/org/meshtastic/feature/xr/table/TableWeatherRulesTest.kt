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
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.MercatorBox
import org.meshtastic.feature.map.terrain.spatial.RadarCells
import org.meshtastic.feature.map.terrain.spatial.RadarRaster
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TableWeatherRulesTest {
    private val seattle = SpatialFrame(GeoBounds(47.5, -122.5, 47.7, -122.2))
    private val london = SpatialFrame(GeoBounds(51.4, -0.3, 51.6, 0.1))

    // Regression: the table fetches radar with the chip off, offline, or for a table outside NOAA's coverage.
    @Test
    fun `radar is asked for only while on offered online and covered`() {
        assertEquals(seattle, TableWeatherRules.radarFrame(true, true, true, seattle))
        assertNull(TableWeatherRules.radarFrame(false, true, true, seattle))
        assertNull(TableWeatherRules.radarFrame(true, false, true, seattle))
        assertNull(TableWeatherRules.radarFrame(true, true, false, seattle))
        assertNull(TableWeatherRules.radarFrame(true, true, true, london))
        assertNull(TableWeatherRules.radarFrame(true, true, true, null))
    }

    // Regression: coverage ignores the node whose card is open, drapes for a node other than the connected radio with
    // none open, stays with a node that is gone, or a high node number loses its sign.
    @Test
    fun `coverage follows the open card then the connected radio as a signed node number`() {
        val nodes =
            listOf(
                SpatialNodeSnapshot(0x12345678L, LatLon(47.6, -122.3)),
                SpatialNodeSnapshot(0xDEADBEEFL, LatLon(47.6, -122.3), isConnectedRadio = true),
            )
        // 0xDEADBEEF - 2^32 = 3735928559 - 4294967296
        assertEquals(-559038737, TableWeatherRules.coverageNode(picked = null, nodes))
        assertEquals(0x12345678, TableWeatherRules.coverageNode(picked = 0x12345678L, nodes))
        assertEquals(-559038737, TableWeatherRules.coverageNode(picked = 0x12345678L, nodes.drop(1)))
        assertNull(TableWeatherRules.coverageNode(picked = null, nodes.take(1)))
    }

    // Regression: the smoothing reads the padding as rain inside the box, or drops the cells' color.
    @Test
    fun `smoothing keeps the box interior and ignores the far padding`() {
        val cells = RadarCells(columns = 2, rows = 2, padded = MercatorBox(0.0, 0.0, 1.0, 1.0))
        val side = 2 + 2 * RadarCells.PADDING
        val blue = 0xFF0000FF.toInt()
        val red = 0xFFFF0000.toInt()
        val inside = RadarCells.PADDING until RadarCells.PADDING + 2
        val argb = IntArray(side * side) { if (it / side in inside && it % side in inside) blue else red }
        val out = TableRadarSmoothing.smooth(RadarRaster(side, side, argb), cells, 8, 8)!!
        // Output pixel 3 maps to cell coordinate PADDING + 3.5 * 2 / 8 - 0.5 = PADDING + 0.375: between the two blue
        // cells, so pure blue; the padding only reaches the outermost pixels.
        assertEquals(blue, out.argb[3 * 8 + 3])
        assertEquals(blue, out.argb[4 * 8 + 4])
        assertNull(TableRadarSmoothing.smooth(RadarRaster(side - 1, side, IntArray((side - 1) * side)), cells, 8, 8))
    }

    // Regression: a clear cell next to rain darkens the rain's color instead of only thinning its alpha.
    @Test
    fun `half covered pixel keeps the rain color at half alpha`() {
        val cells = RadarCells(columns = 2, rows = 1, padded = MercatorBox(0.0, 0.0, 1.0, 1.0))
        val width = 2 + 2 * RadarCells.PADDING
        val height = 1 + 2 * RadarCells.PADDING
        val green = 0xFF00FF00.toInt()
        val argb = IntArray(width * height) { if (it % width >= RadarCells.PADDING + 1) green else 0 }
        // One output column over both: center at PADDING + 0.5, halfway between clear and green.
        val out = TableRadarSmoothing.smooth(RadarRaster(width, height, argb), cells, 1, 1)!!
        // alpha 0.5 * 255 = 127.5 rounds to 128; green over alpha stays 255.
        assertEquals((128 shl 24) or 0x00FF00, out.argb[0])
    }
}
