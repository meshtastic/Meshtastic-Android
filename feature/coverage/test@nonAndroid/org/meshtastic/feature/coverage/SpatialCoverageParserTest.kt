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
package org.meshtastic.feature.coverage

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpatialCoverageParserTest {
    private val file = SpatialCoverageFile(id = "layer", nodeNum = 7, isVisible = true, createdMillis = 1_000)

    private fun collection(rootProperties: String) =
        """
        { "type": "FeatureCollection", $rootProperties "features": [
            { "type": "Feature",
              "geometry": { "type": "MultiPolygon", "coordinates": [
                [[[-122.40, 47.60], [-122.30, 47.60], [-122.30, 47.70], [-122.40, 47.70], [-122.40, 47.60]],
                 [[-122.36, 47.64], [-122.34, 47.64], [-122.34, 47.66], [-122.36, 47.66], [-122.36, 47.64]]],
                [[[-122.20, 47.60], [-122.10, 47.60], [-122.10, 47.70], [-122.20, 47.60]]]
              ] },
              "properties": { "dbm": -110, "title": "≥ -110.0 dBm", "fill": "#ff0000", "stroke": "#00ff00" } },
            { "type": "Feature",
              "geometry": { "type": "Polygon",
                "coordinates": [[[-122.38, 47.62], [-122.32, 47.62], [-122.32, 47.68], [-122.38, 47.62]]] },
              "properties": { "dbm": -80.5, "fill": "#00ff00" } },
            { "type": "Feature",
              "geometry": { "type": "Polygon",
                "coordinates": [[[-122.37, 47.63], [-122.33, 47.63], [-122.33, 47.67], [-122.37, 47.63]]] },
              "properties": { "stroke": "#0000ff" } },
            { "type": "Feature", "geometry": { "type": "Point", "coordinates": [-122.35, 47.65] },
              "properties": { "fill": "#ffffff" } }
        ]}
    """

    @Test
    fun parsesPolygonsHolesColorsAndOrder() {
        val site = """"properties": { "latitude": 47.65, "longitude": -122.35, "radius_km": 20.0 },"""
        val estimate = assertNotNull(spatialCoverageEstimate(collection(site), file))

        assertEquals("layer", estimate.id)
        assertEquals(7, estimate.nodeNum)
        assertEquals(1_000L, estimate.createdMillis)
        assertEquals(20_000.0, estimate.rangeMeters)
        assertEquals(LatLon(47.65, -122.35), estimate.transmitter)
        // The point has no area; the band without a level sorts first.
        assertEquals(listOf(null, -110.0, -80.5), estimate.bands.map { it.dbm })
        val multi = estimate.bands[1]
        assertEquals(2, multi.polygons.size)
        assertEquals(1, multi.polygons[0].holes.size)
        assertEquals(LatLon(47.60, -122.40), multi.polygons[0].outer.first())
        assertEquals("≥ -110.0 dBm", multi.label)
        // fill wins over stroke, stroke when it's all there is.
        assertEquals(0xFF0000, multi.rgb)
        assertEquals(0x00FF00, estimate.bands[2].rgb)
        assertEquals(0x0000FF, estimate.bands[0].rgb)
        assertEquals(GeoBounds(south = 47.60, west = -122.40, north = 47.70, east = -122.10), estimate.bounds)
    }

    @Test
    fun filesWithoutASiteGetTheirCenterAndNoRange() {
        val estimate = assertNotNull(spatialCoverageEstimate(collection(""), file.copy(nodeNum = null)))

        assertNull(estimate.nodeNum)
        assertNull(estimate.rangeMeters)
        assertEquals(47.65, estimate.transmitter.latitude, 1e-9)
        assertEquals(-122.25, estimate.transmitter.longitude, 1e-9)
    }

    @Test
    fun aFileWithNothingToDrawIsNoEstimate() {
        val points =
            """{"type":"FeatureCollection","features":[
            {"type":"Feature","geometry":{"type":"Point","coordinates":[-122.35,47.65]},"properties":{"fill":"#ffffff"}}]}"""
        assertNull(spatialCoverageEstimate(points, file))
        assertNull(spatialCoverageEstimate("not json {", file))
    }

    @Test
    fun readsTheSiteAnEstimateIsSavedWith() {
        val site = Site("relay", 47.6, -122.2, 915.0, 30.0, -130.0, radiusKm = 12.5)
        val rings = 41
        val radials = 180
        val polar = PolarCoverage(site, radials, rings, 0.0, 12.5 / (rings - 1), DoubleArray(radials * rings) { -90.0 })
        val grid = polar.toGrid(resolution = 64)

        val estimate = assertNotNull(spatialCoverageEstimate(grid.toGeoJson(), file))

        assertEquals(LatLon(47.6, -122.2), estimate.transmitter)
        assertEquals(12_500.0, estimate.rangeMeters)
    }
}
