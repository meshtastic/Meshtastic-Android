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

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.cross
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.get
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CinemaOrbitTest {
    private val up = -CinemaOrbit.earthDirection
    private val nadirPoint = CinemaOrbit.surfacePoint(CinemaOrbit.NADIR_LATITUDE, CinemaOrbit.NADIR_LONGITUDE)

    private fun rate(speed: Int, reduceMotion: Boolean = false) =
        CinemaOrbit.radiansPerSecond(CinemaOrbitSettings(speed = speed, reduceMotion = reduceMotion))

    @Test
    fun `the speed runs from real time to ten times and Reduce Motion holds the globe still`() {
        assertEquals(1, CinemaOrbit.speed(0))
        assertEquals(4, CinemaOrbit.speed(4))
        assertEquals(10, CinemaOrbit.speed(40))
        assertEquals(2 * PI, rate(1) * 92 * 60, 1e-9)
        assertEquals(rate(1) * 10, rate(10), 1e-12)
        assertEquals(rate(1) * 10, rate(40), 1e-12)
        assertEquals(0.0, rate(10, reduceMotion = true))
    }

    @Test
    fun `a change of speed carries on from where the globe is and Reduce Motion leaves it there`() {
        val quarter = CinemaOrbit.advance(0.0, 23.0 * 60, CinemaOrbitSettings())
        assertEquals(PI / 2, quarter, 1e-9)
        val faster = CinemaOrbit.advance(quarter, 2.3 * 60, CinemaOrbitSettings(speed = 10))
        assertEquals(PI, faster, 1e-9)
        assertEquals(faster, CinemaOrbit.advance(faster, 600.0, CinemaOrbitSettings(speed = 10, reduceMotion = true)))
    }

    @Test
    fun `the globe spans what Earth does from 420 km and stays out past the cupola's sphere`() {
        val distance = CinemaOrbit.GLOBE_DISTANCE
        val angularRadius = asin(CinemaOrbit.globeRadius / distance) * 180 / PI.toFloat()
        // asin(6371 / 6791) in degrees.
        assertEquals(69.7437f, angularRadius, 0.01f)
        for (radius in listOf(CinemaOrbit.globeRadius, CinemaOrbit.cloudRadius, CinemaOrbit.airRadius)) {
            assertTrue(distance - radius > 50)
            assertTrue(sqrt(distance * distance - radius * radius) < 980)
        }
        assertTrue(CinemaOrbit.globeRadius < CinemaOrbit.cloudRadius)
        assertTrue(CinemaOrbit.cloudRadius < CinemaOrbit.airRadius)
    }

    @Test
    fun `Earth is up and behind the seat with the ground under the station facing it and north to the front`() {
        assertTrue(CinemaOrbit.earthDirection.y > 0.85f && CinemaOrbit.earthDirection.z > 0)
        val nadir = CinemaOrbit.orientation.rotate(nadirPoint)
        assertTrue(nadir.dot(up) > 0.9999f)
        val north = CinemaOrbit.surfacePoint(CinemaOrbit.NADIR_LATITUDE + 1, CinemaOrbit.NADIR_LONGITUDE)
        val northward = CinemaOrbit.orientation.rotate(north) - nadir
        assertTrue(northward.normalized().dot(CinemaOrbit.north) > 0.9f)
        val east = CinemaOrbit.surfacePoint(CinemaOrbit.NADIR_LATITUDE, CinemaOrbit.NADIR_LONGITUDE + 1)
        val eastward = (CinemaOrbit.orientation.rotate(east) - nadir).normalized()
        // East is to the right of north for someone looking down at the ground: not a mirrored globe.
        assertTrue(northward.normalized().cross(up).dot(eastward) > 0.99f)
    }

    @Test
    fun `by day the sun lights the ground under the station and by night that side is dark with a dawn at the edge`() {
        assertTrue(up.dot(CinemaOrbit.sunDirection(CinemaEarthSide.DAY)) > 0.3f)
        val night = CinemaOrbit.sunDirection(CinemaEarthSide.NIGHT)
        assertTrue(up.dot(night) < -0.2f)
        val edge = acos(CinemaOrbit.globeRadius / CinemaOrbit.GLOBE_DISTANCE)
        val across = (night - up * night.dot(up)).normalized()
        val edgeNormal = up * cos(edge) + across * sin(edge)
        assertTrue(edgeNormal.dot(night) > 0)
    }

    @Test
    fun `turning about the spin axis runs the ground under the station back along its track`() {
        val axis = CinemaOrbit.spinAxis
        assertEquals(0f, axis.dot(up), 1e-4f)
        val moved = Quat.axisAngle(axis, 0.01f).rotate(up)
        val northHere = (CinemaOrbit.north - up * CinemaOrbit.north.dot(up)).normalized()
        assertTrue((moved - up).dot(northHere) < 0)
    }

    @Test
    fun `the station flies north-east from the Bahamas along a great circle`() {
        assertEquals(25.0, CinemaOrbit.nadir(0.0).latitude, 0.01)
        assertEquals(-78.0, CinemaOrbit.nadir(0.0).longitude, 0.01)
        // The point 30° and 90° along the great circle that leaves 25°N 78°W heading 45° east of north.
        val sixth = CinemaOrbit.nadir(PI / 6)
        assertEquals(43.348, sixth.latitude, 0.01)
        assertEquals(-48.910, sixth.longitude, 0.01)
        val quarter = CinemaOrbit.nadir(PI / 2)
        assertEquals(39.856, quarter.latitude, 0.01)
        assertEquals(34.910, quarter.longitude, 0.01)
    }

    @Test
    fun `the ground track closes after one trip and peaks where a great circle through the Bahamas does`() {
        val track = CinemaOrbit.groundTrack(360)
        assertEquals(361, track.size)
        assertEquals(track.first().latitude, track.last().latitude, 0.01)
        assertEquals(track.first().longitude, track.last().longitude, 0.01)
        // acos(cos 25° × sin 45°), the highest latitude of a great circle crossing 25°N at a 45° heading.
        assertEquals(50.144, track.maxOf { it.latitude }, 0.01)
        assertEquals(-50.144, track.minOf { it.latitude }, 0.01)
    }

    @Test
    fun `the clouds drift ahead of the ground and keep their lead past a whole turn`() {
        val angle = 2 * PI + 0.1
        val ground = CinemaOrbit.groundOrientation(angle).rotate(nadirPoint)
        val clouds = CinemaOrbit.cloudOrientation(angle).rotate(nadirPoint)
        assertEquals(0.1f, acos(ground.dot(up)), 1e-3f)
        // 1.06 × (2π + 0.1) less one whole turn.
        assertEquals(0.4830f, acos(clouds.dot(up)), 1e-3f)
    }

    @Test
    fun `the globe's mesh faces out and lays the texture with north at the top`() {
        val shape = CinemaGlobe.sphere(radius = 2f, segments = 24, rings = 12)
        val vertices = 25 * 13
        assertEquals(vertices * 3, shape.positions.size)
        assertEquals(vertices * 3, shape.normals.size)
        assertEquals(vertices * 2, shape.coordinates.size)
        // Two triangles a cell, less the one that would be a sliver in each cell of the two pole rings.
        assertEquals((24 * 12 * 2 - 2 * 24) * 3, shape.indices.size)
        fun position(index: Int) =
            Vec3(shape.positions[index * 3], shape.positions[index * 3 + 1], shape.positions[index * 3 + 2])
        for (t in shape.indices.indices step 3) {
            val p = (0..2).map { position(shape.indices[t + it]) }
            assertTrue((p[1] - p[0]).cross(p[2] - p[0]).dot(p[0] + p[1] + p[2]) > 0)
        }
        assertEquals(0f to 1f, CinemaGlobe.textureCoordinate(latitude = 90.0, longitude = -180.0))
        assertEquals(1f to 0f, CinemaGlobe.textureCoordinate(latitude = -90.0, longitude = 180.0))
        assertEquals(1f, CinemaOrbit.surfacePoint(latitude = 90.0, longitude = 0.0).y)
    }

    @Test
    fun `the air glows at the globe's edge as seen from the seat and not over its middle`() {
        val width = 256
        val height = 128
        for (side in CinemaEarthSide.entries) {
            val pixels = CinemaGlobe.airGlow(side, width)
            assertEquals(width * height * 4, pixels.size)
            val latitude = asin(up.y.toDouble()) * 180 / PI
            val longitude = atan2(-up.z.toDouble(), up.x.toDouble()) * 180 / PI
            val x = minOf(((longitude + 180) / 360 * width).toInt(), width - 1)
            val y = minOf(((90 - latitude) / 180 * height).toInt(), height - 1)
            assertTrue((pixels[(y * width + x) * 4 + 3].toInt() and 0xFF) < 10)
            assertTrue(pixels.indices.any { it % 4 == 3 && (pixels[it].toInt() and 0xFF) > 100 })
        }
    }

    @Test
    fun `the night shade is clear under the sun and dark opposite it`() {
        // Apple's twilight runs from -0.25 to 0.2 of the sun's height: the subsolar point is full day and the
        // antisolar point full night, which keeps out NIGHT_SHADE of the light, 0.85 * 255 = 216.
        val width = 256
        val height = width / 2
        for (side in CinemaEarthSide.entries) {
            val pixels = CinemaGlobe.nightShade(side, width)
            val sun = CinemaOrbit.sunDirection(side)
            fun alphaToward(d: Vec3): Int {
                val latitude = asin(d.y.toDouble()) * 180 / PI
                val longitude = atan2(-d.z.toDouble(), d.x.toDouble()) * 180 / PI
                val x = minOf(((longitude + 180) / 360 * width).toInt(), width - 1)
                val y = minOf(((90 - latitude) / 180 * height).toInt(), height - 1)
                return pixels[(y * width + x) * 4 + 3].toInt() and 0xFF
            }
            assertEquals(0, alphaToward(sun))
            assertEquals(216, alphaToward(-sun))
        }
    }
}
