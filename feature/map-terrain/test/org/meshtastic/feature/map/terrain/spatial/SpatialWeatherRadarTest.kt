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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SpatialWeatherRadarTest {
    private val box = GeoBounds(south = 47.55, west = -122.40, north = 47.65, east = -122.30)
    private val seattle = LatLon(47.61, -122.33)
    private val honolulu = LatLon(21.31, -157.86)
    private val image = RadarRaster(2, 2, IntArray(4))

    private fun query(url: String): Map<String, String> =
        url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }

    /** The textbook Web Mercator projection, y up. */
    private fun mercatorX(longitude: Double) = EARTH_RADIUS * longitude * PI / 180

    private fun mercatorY(latitude: Double) = EARTH_RADIUS * ln(tan(PI / 4 + latitude * PI / 360))

    @Test
    fun `request asks for the cells of the box with padding to draw smooth at the drape size`() {
        val plan = SpatialWeatherRadar.plan(SpatialFrame(box), refreshPeriod = 42)
        val query = query(plan.url)
        assertEquals(1024, max(plan.width, plan.height))
        // 0.1 degrees each way is ten 0.01 degree cells, plus four of padding on each side.
        val cells = assertNotNull(plan.cells)
        assertEquals(10 to 10, cells.columns to cells.rows)
        assertEquals("18" to "18", query["WIDTH"] to query["HEIGHT"])
        // Four cells west of -122.40 is -122.44, four east of -122.30 is -122.26, at 111319.49079327357 m a degree.
        val bbox = assertNotNull(query["BBOX"]).split(',')
        assertEquals("-13629958.45" to "-13609920.94", bbox[0] to bbox[2])
        val pad = (mercatorY(box.north) - mercatorY(box.south)) / 10 * 4
        assertTrue(abs(bbox[1].toDouble() - (mercatorY(box.south) - pad)) < 0.011, bbox[1])
        assertTrue(abs(bbox[3].toDouble() - (mercatorY(box.north) + pad)) < 0.011, bbox[3])
        assertEquals("conus_bref_qcd", query["LAYERS"])
        assertEquals("EPSG:3857", query["SRS"])
        assertEquals("42", query["period"])
        assertTrue(plan.url.startsWith("https://opengeo.ncep.noaa.gov/geoserver/conus/conus_bref_qcd/ows?"))
    }

    @Test
    fun `a table wider than the drape asks for the drape size`() {
        val wide = GeoBounds(south = 40.0, west = -125.0, north = 49.0, east = -110.0)
        val plan = SpatialWeatherRadar.plan(SpatialFrame(wide), refreshPeriod = 1)
        // 15 degrees is 1500 cells, more than the drape's pixels.
        assertNull(plan.cells)
        // 15 degrees of longitude over 0.220898 rad of Mercator latitude is 1.18516 wide for each high.
        assertEquals(1024 to 864, plan.width to plan.height)
        val query = query(plan.url)
        assertEquals("1024" to "864", query["WIDTH"] to query["HEIGHT"])
        assertEquals("-13914936.35", assertNotNull(query["BBOX"]).substringBefore(','))
    }

    @Test
    fun `image lines up with the terrain texture`() {
        val frame = SpatialFrame(box)
        val bounds = SpatialWeatherRadar.mercatorBounds(box)
        for (
        point in
        listOf(seattle, LatLon(box.north, box.west), LatLon(box.south, box.east), LatLon(47.56, -122.31))
        ) {
            val (u, v) = frame.mercatorFraction(point.latitude, point.longitude)
            // The server draws the bounds edge to edge, linear in Mercator meters, top row north.
            assertTrue(abs((mercatorX(point.longitude) - bounds.minX) / bounds.width - u) < 1e-6)
            assertTrue(abs((bounds.maxY - mercatorY(point.latitude)) / bounds.height - v) < 1e-6)
        }
    }

    @Test
    fun `coverage is the box around the lower 48`() {
        assertTrue(SpatialWeatherRadar.covers(seattle))
        assertTrue(SpatialWeatherRadar.covers(LatLon(25.76, -80.19)))
        // South of 24, north of 50, west of -125 and east of -66, each out on one side only.
        assertFalse(SpatialWeatherRadar.covers(LatLon(23.11, -82.37)))
        assertFalse(SpatialWeatherRadar.covers(LatLon(51.05, -114.07)))
        assertFalse(SpatialWeatherRadar.covers(LatLon(40.0, -130.0)))
        assertFalse(SpatialWeatherRadar.covers(LatLon(32.30, -64.78)))
    }

    @Test
    fun `offered only in the lower 48`() {
        assertTrue(SpatialWeatherRadar.isOffered(seattle, countryCode = "US", deviceCountry = "DE"))
        // Inside the box, but not the US.
        assertFalse(SpatialWeatherRadar.isOffered(LatLon(49.28, -123.12), countryCode = "CA", deviceCountry = "US"))
        assertFalse(SpatialWeatherRadar.isOffered(LatLon(32.51, -117.04), countryCode = "MX", deviceCountry = "US"))
        // The US, but not the lower 48.
        assertFalse(SpatialWeatherRadar.isOffered(honolulu, countryCode = "US", deviceCountry = "US"))
        assertFalse(SpatialWeatherRadar.isOffered(LatLon(61.22, -149.90), countryCode = "US", deviceCountry = "US"))
        // No country answer yet.
        assertFalse(SpatialWeatherRadar.isOffered(seattle, countryCode = null, deviceCountry = "US"))
        // No location: the device's region decides.
        assertTrue(SpatialWeatherRadar.isOffered(null, countryCode = null, deviceCountry = "US"))
        assertFalse(SpatialWeatherRadar.isOffered(null, countryCode = null, deviceCountry = "CA"))
    }

    @Test
    fun `fetches only when shown offered online and in coverage`() {
        fun fetch(show: Boolean = true, offered: Boolean = true, online: Boolean = true, center: LatLon = seattle) =
            SpatialWeatherRadar.shouldFetch(show, offered, online, center)
        assertTrue(fetch())
        assertFalse(fetch(show = false))
        assertFalse(fetch(offered = false))
        assertFalse(fetch(online = false))
        // The device is in the lower 48; the table is not.
        assertFalse(fetch(center = honolulu))
    }

    @Test
    fun `key changes with the terrain the period and the gate`() {
        val key = SpatialWeatherRadar.key(revision = 3, refreshPeriod = 100, fetch = true)
        assertEquals(key, SpatialWeatherRadar.key(3, 100, true))
        assertNotEquals(key, SpatialWeatherRadar.key(4, 100, true))
        assertNotEquals(key, SpatialWeatherRadar.key(3, 101, true))
        assertNotEquals(key, SpatialWeatherRadar.key(3, 100, false))
    }

    @Test
    fun `refresh period changes every five minutes`() {
        assertEquals(10, SpatialWeatherRadar.refreshPeriod(3_000))
        assertEquals(10, SpatialWeatherRadar.refreshPeriod(3_299))
        assertEquals(11, SpatialWeatherRadar.refreshPeriod(3_300))
    }

    @Test
    fun `cache serves the same box and period and keeps the last image for one more`() {
        val cache = SpatialWeatherRadarCache(box, refreshPeriod = 100, image)
        assertSame(image, cache.current(box, 100))
        // A new period fetches again...
        assertNull(cache.current(box, 101))
        // ...and if that fetch fails, the last image stays up for the same box, for one period.
        assertSame(image, cache.fallback(box, 100))
        assertSame(image, cache.fallback(box, 101))
        // Two periods on it is too old.
        assertNull(cache.fallback(box, 102))
        // Rain from another box is never draped.
        val elsewhere = GeoBounds(south = 47.5, west = -122.5, north = 47.8, east = -122.2)
        assertNull(cache.current(elsewhere, 100))
        assertNull(cache.fallback(elsewhere, 101))
    }

    @Test
    fun `a failed fetch keeps the last image or retries once then clears`() {
        val cache = SpatialWeatherRadarCache(box, refreshPeriod = 100, image)
        fun after(cache: SpatialWeatherRadarCache?, period: Long, retried: Boolean) =
            SpatialWeatherRadar.afterFailedFetch(cache, box, period, retried)
        // The last image is a period old at most: it stays up, no retry.
        assertEquals(RadarRecovery.Keep(image), after(cache, 101, retried = false))
        assertEquals(RadarRecovery.Keep(image), after(cache, 101, retried = true))
        // Nothing to keep: the first failure tries again soon...
        assertEquals(RadarRecovery.Retry, after(null, 101, retried = false))
        assertEquals(RadarRecovery.Retry, after(cache, 102, retried = false))
        // ...and a second failure clears until the next period.
        assertEquals(RadarRecovery.Clear, after(null, 101, retried = true))
        assertEquals(RadarRecovery.Clear, after(cache, 102, retried = true))
    }

    private companion object {
        const val EARTH_RADIUS = 6_378_137.0
    }
}
