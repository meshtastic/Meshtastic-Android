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

import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SpatialBearingMarkersTest {
    // One degree of arc on the 6371 km sphere: 6371000 * pi / 180.
    private val oneDegreeMeters = 111_194.93

    private val origin = LatLon(0.0, 0.0)

    private fun own(accuracy: Double = 10.0, age: Duration = 1.minutes, altitude: Double? = null) =
        BearingOwnFix(origin, altitude, accuracy, age)

    private fun node(num: Int, latitude: Double, longitude: Double = 0.0, heard: Long = 0, uncertainty: Double = 0.0) =
        BearingNode(num, LatLon(latitude, longitude), null, uncertainty, heard)

    private fun assertVec(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, 1e-4f, "x of $actual")
        assertEquals(expected.y, actual.y, 1e-4f, "y of $actual")
        assertEquals(expected.z, actual.z, 1e-4f, "z of $actual")
    }

    @Test
    fun `a node one degree north is due north one degree of arc away`() {
        val north = LatLon(1.0, 0.0)
        assertEquals(0.0, SpatialBearingMarkers.bearingDegrees(origin, north), 1e-9)
        assertEquals(180.0, SpatialBearingMarkers.bearingDegrees(north, origin), 1e-9)
        assertEquals(oneDegreeMeters, SpatialBearingMarkers.distanceMeters(origin, north), 1.0)
    }

    @Test
    fun `a node one degree east on the equator is due east`() {
        val east = LatLon(0.0, 1.0)
        assertEquals(90.0, SpatialBearingMarkers.bearingDegrees(origin, east), 1e-9)
        assertEquals(oneDegreeMeters, SpatialBearingMarkers.distanceMeters(origin, east), 1.0)
    }

    @Test
    fun `across the antimeridian the bearing takes the short way`() {
        val west = LatLon(0.0, 179.5)
        val east = LatLon(0.0, -179.5)
        assertEquals(90.0, SpatialBearingMarkers.bearingDegrees(west, east), 1e-9)
        assertEquals(270.0, SpatialBearingMarkers.bearingDegrees(east, west), 1e-9)
        assertEquals(oneDegreeMeters, SpatialBearingMarkers.distanceMeters(west, east), 1.0)
    }

    @Test
    fun `LAX to JFK matches the Aviation Formulary worked example`() {
        // Ed Williams' Aviation Formulary: LAX 33 57N 118 24W to JFK 40 38N 73 47W, 0.623585 rad (2144 nm), course 66.
        val lax = LatLon(33.95, -118.4)
        val jfk = LatLon(40.0 + 38.0 / 60, -(73.0 + 47.0 / 60))
        assertEquals(66.0, SpatialBearingMarkers.bearingDegrees(lax, jfk), 0.5)
        assertEquals(0.623585 * 6_371_000, SpatialBearingMarkers.distanceMeters(lax, jfk), 1_000.0)
    }

    @Test
    fun `elevation needs both heights and rises one to one at 45 degrees`() {
        assertEquals(45.0, assertNotNullDouble(SpatialBearingMarkers.elevationDegrees(1_000.0, 100.0, 1_100.0)), 1e-9)
        assertEquals(-45.0, assertNotNullDouble(SpatialBearingMarkers.elevationDegrees(1_000.0, 1_100.0, 100.0)), 1e-9)
        assertNull(SpatialBearingMarkers.elevationDegrees(1_000.0, null, 100.0))
        assertNull(SpatialBearingMarkers.elevationDegrees(1_000.0, 100.0, null))
    }

    @Test
    fun `room direction puts north forward and east right at north yaw zero`() {
        assertVec(Vec3(0f, 0f, -1f), SpatialBearingMarkers.roomDirection(0f, 0.0))
        assertVec(Vec3(1f, 0f, 0f), SpatialBearingMarkers.roomDirection(0f, 90.0))
        assertVec(Vec3(0f, 0f, 1f), SpatialBearingMarkers.roomDirection(0f, 180.0))
        // North a quarter turn left of forward puts it at -x and east straight ahead.
        assertVec(Vec3(-1f, 0f, 0f), SpatialBearingMarkers.roomDirection((PI / 2).toFloat(), 0.0))
        assertVec(Vec3(0f, 0f, -1f), SpatialBearingMarkers.roomDirection((PI / 2).toFloat(), 90.0))
    }

    @Test
    fun `a node as high above as it is far north points 45 degrees up`() {
        val distance = 0.01 * oneDegreeMeters
        val high = BearingNode(7, LatLon(0.01, 0.0), distance, 0.0, 0)
        val marker = SpatialBearingMarkers.markers(own(altitude = 0.0), listOf(high), northYaw = 0f).single()
        val half = (sqrt(2.0) / 2).toFloat()
        assertEquals(45.0, assertNotNullDouble(marker.elevationDegrees), 0.01)
        assertVec(Vec3(0f, half, -half), marker.direction)
        assertVec(Vec3(1f, 1f + half * 2, 3f - half * 2), marker.position(Vec3(1f, 1f, 3f), 2f))
    }

    @Test
    fun `calibration survives a new session anchor yaw`() {
        val calibration = SpatialNorthCalibration.fromTable(anchorYaw = 0.3f, tableYaw = 0.5f, mapYaw = 1.0f)
        assertEquals(1.5f, calibration.northYaw(0.3f), 1e-5f)
        assertEquals(-0.8f, calibration.northYaw(-2.0f), 1e-5f)
        assertEquals((4.2 - 2 * PI).toFloat(), calibration.northYaw(3.0f), 1e-5f)
    }

    @Test
    fun `after calibration a node due north lies where map north points`() {
        // Table turned a quarter turn left of the room's forward with the map unspun: map north points at room -x.
        val calibration =
            SpatialNorthCalibration.fromTable(anchorYaw = 0.2f, tableYaw = (PI / 2).toFloat(), mapYaw = 0f)
        val northYaw = calibration.northYaw(0.2f)
        val marker = SpatialBearingMarkers.markers(own(), listOf(node(1, 0.1)), northYaw).single()
        assertVec(Vec3(-1f, 0f, 0f), marker.direction)
    }

    @Test
    fun `no markers without a fresh accurate own fix`() {
        val nodes = listOf(node(1, 0.1))
        val gate = BearingMarkerGate()
        assertEquals(1, SpatialBearingMarkers.markers(own(accuracy = 150.0), nodes, 0f, gate).size)
        assertTrue(SpatialBearingMarkers.markers(own(accuracy = 150.5), nodes, 0f, gate).isEmpty())
        assertEquals(1, SpatialBearingMarkers.markers(own(age = 10.minutes), nodes, 0f, gate).size)
        assertTrue(SpatialBearingMarkers.markers(own(age = 10.minutes + 1.seconds), nodes, 0f, gate).isEmpty())
        assertTrue(SpatialBearingMarkers.markers(own(accuracy = Double.NaN), nodes, 0f, gate).isEmpty())
        assertTrue(SpatialBearingMarkers.markers(null, nodes, 0f, gate).isEmpty())
    }

    @Test
    fun `nodes nearer than the minimum distance are hidden`() {
        val gate = BearingMarkerGate(minDistanceMeters = 1_000.0)
        // 0.009 degrees is 1000.75 m and 0.0089 degrees is 989.63 m.
        val shown =
            SpatialBearingMarkers.markers(own(accuracy = 0.0), listOf(node(1, 0.009), node(2, 0.0089)), 0f, gate)
        assertEquals(listOf(1), shown.map { it.num })
    }

    @Test
    fun `position error from both ends widens the minimum distance`() {
        // (60 + 40) / tan(10 degrees) = 567.13 m; 0.0050 degrees is 555.97 m and 0.0052 degrees is 578.21 m.
        val nodes = listOf(node(1, 0.0050, uncertainty = 40.0), node(2, 0.0052, uncertainty = 40.0))
        val shown = SpatialBearingMarkers.markers(own(accuracy = 60.0), nodes, 0f, BearingMarkerGate())
        assertEquals(listOf(2), shown.map { it.num })
    }

    @Test
    fun `the cap keeps the most recently heard and the nearer on a tie`() {
        val nodes = listOf(node(1, 0.1, heard = 100), node(2, 0.2, heard = 300), node(3, 0.3, heard = 200))
        val capped = SpatialBearingMarkers.markers(own(), nodes, 0f, BearingMarkerGate(maxMarkers = 2))
        assertEquals(listOf(2, 3), capped.map { it.num })

        val tied = listOf(node(4, 0.4, heard = 500), node(5, 0.2, heard = 500))
        val one = SpatialBearingMarkers.markers(own(), tied, 0f, BearingMarkerGate(maxMarkers = 1))
        assertEquals(listOf(5), one.map { it.num })
    }

    private fun markerAt(num: Int, bearing: Double) =
        BearingMarker(num, bearing, 1_000.0, null, SpatialBearingMarkers.roomDirection(0f, bearing), 0)

    @Test
    fun `labels within the declutter angle stack and others stay on the first row`() {
        val markers = listOf(markerAt(1, 10.0), markerAt(2, 12.0), markerAt(3, 13.5), markerAt(4, 30.0))
        val stacks = SpatialBearingMarkers.declutter(markers, 4.0).map { it.labelStack }
        assertEquals(listOf(0, 1, 2, 0), stacks)
    }

    @Test
    fun `a chain of near markers reuses a row its far end leaves free`() {
        // 10 to 13 and 13 to 16 are 3 degrees apart but 10 to 16 is 6, so the third label can share the first row.
        val markers = listOf(markerAt(1, 10.0), markerAt(2, 13.0), markerAt(3, 16.0))
        assertEquals(listOf(0, 1, 0), SpatialBearingMarkers.declutter(markers, 4.0).map { it.labelStack })
    }

    @Test
    fun `markers either side of north are near each other`() {
        val markers = listOf(markerAt(1, 359.0), markerAt(2, 1.0))
        assertEquals(listOf(0, 1), SpatialBearingMarkers.declutter(markers, 4.0).map { it.labelStack })
    }

    @Test
    fun `the comet leaves the table and arcs up to the marker`() {
        val start = Vec3(0f, 0f, 0f)
        val end = Vec3(2f, 0f, 0f)
        assertVec(start, SpatialBearingMarkers.cometPoint(start, end, 0f))
        assertVec(end, SpatialBearingMarkers.cometPoint(start, end, 1f))
        // Bezier at t: (1-t)^2 start + 2(1-t)t control + t^2 end, control at (1, 0.5, 0) for a 2 m flight.
        assertVec(Vec3(1f, 0.25f, 0f), SpatialBearingMarkers.cometPoint(start, end, 0.5f))
        assertVec(Vec3(0.5f, 0.1875f, 0f), SpatialBearingMarkers.cometPoint(start, end, 0.25f))
        assertVec(end, SpatialBearingMarkers.cometPoint(start, end, 1.5f))
        assertVec(start, SpatialBearingMarkers.cometPoint(start, end, -0.5f))
    }

    private fun assertNotNullDouble(value: Double?): Double = assertNotNull(value)
}
