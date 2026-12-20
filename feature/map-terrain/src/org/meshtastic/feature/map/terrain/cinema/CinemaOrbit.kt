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

import org.meshtastic.feature.map.terrain.spatial.LatLon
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
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Which side of Earth is under the space station's cupola: the sunlit ground, or the dark side and its city lights. */
enum class CinemaEarthSide {
    DAY,
    NIGHT,
}

/** What the cinema panel sets for the space station's Earth, with the system's Reduce Motion. */
data class CinemaOrbitSettings(
    val side: CinemaEarthSide = CinemaEarthSide.DAY,
    val speed: Int = 1,
    val reduceMotion: Boolean = false,
)

/** A globe's mesh: three floats a position and a normal, two a texture coordinate (v up from the south pole). */
class CinemaGlobeMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val coordinates: FloatArray,
    val indices: IntArray,
)

/**
 * Where Earth and the sun are outside the space station's cupola and how fast the ground goes by, in the cinema stage's
 * axes: the seat at the origin, the front at -z, right +x, up +y, in meters.
 */
@Suppress("MagicNumber", "TooManyFunctions") // The numbers are the painted cupola's own, each named by its constant.
object CinemaOrbit {
    const val ALTITUDE_KM = 420.0
    const val EARTH_RADIUS_KM = 6371.0

    /** One trip round Earth. */
    const val PERIOD_SECONDS = 92.0 * 60

    /** The panel's speed runs from real time to this many times faster. */
    const val MAXIMUM_SPEED = 10

    /** The clouds drift over the ground a little faster than it turns. */
    const val CLOUD_RATE = 1.06

    /** How far out the globe's center is drawn; Earth is to scale for this distance. */
    const val GLOBE_DISTANCE = 1_200f
    val globeRadius: Float = GLOBE_DISTANCE * (EARTH_RADIUS_KM / (EARTH_RADIUS_KM + ALTITUDE_KM)).toFloat()
    val cloudRadius: Float = globeRadius * ((EARTH_RADIUS_KM + 8) / EARTH_RADIUS_KM).toFloat()
    val airRadius: Float = globeRadius * ((EARTH_RADIUS_KM + 70) / EARTH_RADIUS_KM).toFloat()

    /** The point on the ground under the station when the room opens, and the way north runs from it. */
    const val NADIR_LATITUDE = 25.0
    const val NADIR_LONGITUDE = -78.0
    val north: Vec3 = Vec3(0.35f, 0f, -1f).normalized()

    /** The way the station flies over the ground, in degrees east of north. */
    const val TRACK_HEADING_DEGREES = 45.0

    /** A unit vector [azimuth] degrees clockwise from the front and [elevation] degrees up. */
    fun direction(azimuth: Double, elevation: Double): Vec3 {
        val a = azimuth.radians()
        val e = elevation.radians()
        return Vec3((sin(a) * cos(e)).toFloat(), sin(e).toFloat(), (-cos(a) * cos(e)).toFloat())
    }

    /** Earth's center: up and behind the seat, so its edge crosses the cupola's front windows. */
    val earthDirection: Vec3 = direction(azimuth = 180.0, elevation = 64.0)

    private val up: Vec3 = -earthDirection
    private val northHere: Vec3 = (north - up * north.dot(up)).normalized()
    private val eastHere: Vec3 = northHere.cross(up)

    /** The unit vector toward the sun: over the ground under the station by day, just past Earth's edge by night. */
    fun sunDirection(side: CinemaEarthSide): Vec3 {
        val day = direction(azimuth = -50.0, elevation = -10.0)
        if (side == CinemaEarthSide.DAY) return day
        val across = (day - earthDirection * day.dot(earthDirection)).normalized()
        val angle = 72.0.radians()
        return (earthDirection * cos(angle).toFloat() + across * sin(angle).toFloat()).normalized()
    }

    /** The panel's speed, kept from 1 (real time) to [MAXIMUM_SPEED]. */
    fun speed(value: Int): Int = value.coerceIn(1, MAXIMUM_SPEED)

    /** How fast the globe turns, in radians a second: once round in the period at speed 1, still with Reduce Motion. */
    fun radiansPerSecond(settings: CinemaOrbitSettings): Double =
        if (settings.reduceMotion) 0.0 else 2 * PI / PERIOD_SECONDS * speed(settings.speed)

    /**
     * The globe's turn in radians, [seconds] on from [angle]; it is never wrapped, so the clouds' turn stays smooth.
     */
    fun advance(angle: Double, seconds: Double, settings: CinemaOrbitSettings): Double =
        angle + radiansPerSecond(settings) * seconds

    /** A point on the unit globe in its own axes: north +y, longitude 0 along +x, 90° east along -z. */
    fun surfacePoint(latitude: Double, longitude: Double): Vec3 {
        val lat = latitude.radians()
        val lon = longitude.radians()
        return Vec3((cos(lat) * cos(lon)).toFloat(), sin(lat).toFloat(), (-cos(lat) * sin(lon)).toFloat())
    }

    /** Where a coordinate falls on an equirectangular texture, as u from longitude -180 and v up from the south. */
    fun textureCoordinate(latitude: Double, longitude: Double): Pair<Float, Float> =
        ((longitude + 180) / 360).toFloat() to ((latitude + 90) / 180).toFloat()

    /** The globe's turn before it has moved: the nadir point faces the seat, with north running along [north]. */
    val orientation: Quat = run {
        val lat = NADIR_LATITUDE.radians()
        val lon = NADIR_LONGITUDE.radians()
        val up0 = surfacePoint(NADIR_LATITUDE, NADIR_LONGITUDE)
        val north0 = Vec3((-sin(lat) * cos(lon)).toFloat(), cos(lat).toFloat(), (sin(lat) * sin(lon)).toFloat())
        Quat.between(from = listOf(north0.cross(up0), north0, up0), to = listOf(eastHere, northHere, up))
    }

    /** The stage axis the globe turns about, so the ground under the station runs back along its track. */
    val spinAxis: Vec3 = run {
        val heading = TRACK_HEADING_DEGREES.radians()
        val track = northHere * cos(heading).toFloat() + eastHere * sin(heading).toFloat()
        track.cross(up).normalized()
    }

    /** The ground globe's rotation about its center, in stage axes, once it has turned [angle] radians. */
    fun groundOrientation(angle: Double): Quat = turned(angle)

    /** The cloud shell's rotation about the globe's center, in stage axes, once the ground has turned [angle]. */
    fun cloudOrientation(angle: Double): Quat = turned(angle * CLOUD_RATE)

    private fun turned(angle: Double): Quat = Quat.axisAngle(spinAxis, (angle % (2 * PI)).toFloat()) * orientation

    /** The point on the ground straight under the station once the globe has turned [angle] radians. */
    fun nadir(angle: Double): LatLon {
        val point = groundOrientation(angle).inverse().rotate(up)
        val latitude = asin(point.y.toDouble().coerceIn(-1.0, 1.0))
        return LatLon(latitude.degrees(), atan2(-point.z.toDouble(), point.x.toDouble()).degrees())
    }

    /** One trip's ground track from the opening nadir, as [samples] even steps and the point that closes the loop. */
    fun groundTrack(samples: Int): List<LatLon> = (0..samples).map { nadir(2 * PI * it / samples) }

    /** A globe of [radius] with an equirectangular texture laid over it and its triangles' fronts facing out. */
    fun sphere(radius: Float, segments: Int = 160, rings: Int = 80): CinemaGlobeMesh {
        val row = segments + 1
        val count = row * (rings + 1)
        val positions = FloatArray(count * 3)
        val normals = FloatArray(count * 3)
        val coordinates = FloatArray(count * 2)
        for (ring in 0..rings) {
            val latitude = 90 - 180.0 * ring / rings
            for (segment in 0..segments) {
                val longitude = -180 + 360.0 * segment / segments
                val vertex = ring * row + segment
                val normal = surfacePoint(latitude, longitude)
                for (axis in 0..2) {
                    normals[vertex * 3 + axis] = normal[axis]
                    positions[vertex * 3 + axis] = normal[axis] * radius
                }
                val (u, v) = textureCoordinate(latitude, longitude)
                coordinates[vertex * 2] = u
                coordinates[vertex * 2 + 1] = v
            }
        }
        val indices = ArrayList<Int>(segments * (rings - 1) * 6)
        for (ring in 0 until rings) {
            for (segment in 0 until segments) {
                val a = ring * row + segment
                val b = a + row
                // Down a ring, then east: counterclockwise seen from outside. The rings at the poles are single fans.
                if (ring > 0) indices += listOf(a, b, a + 1)
                if (ring < rings - 1) indices += listOf(a + 1, b, b + 1)
            }
        }
        return CinemaGlobeMesh(positions, normals, coordinates, indices.toIntArray())
    }

    /**
     * The air's glow for the shell at [airRadius], which does not turn: RGBA rows from the north, [width] by half that,
     * bright at the globe's edge as seen from the seat where the sun lights it, blue by day and red toward night.
     */
    fun airGlow(side: CinemaEarthSide, width: Int = 1024): ByteArray {
        val height = width / 2
        val center = earthDirection * GLOBE_DISTANCE
        val sun = sunDirection(side)
        val blue = Vec3(0.3f, 0.55f, 1.0f)
        val red = Vec3(0.95f, 0.4f, 0.15f)
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) {
            val latitude = 90 - 180 * (y + 0.5) / height
            for (x in 0 until width) {
                val normal = surfacePoint(latitude, -180 + 360 * (x + 0.5) / width)
                val facing = normal.dot((-(center + normal * airRadius)).normalized())
                val lit = smoothstep(-0.25f, 0.2f, normal.dot(sun))
                val amount = if (facing > 0) minOf((1 - facing).pow(7) * lit * 1.4f, 1f) else 0f
                if (amount <= 0.002f) continue
                val color = red + (blue - red) * smoothstep(0f, 0.6f, lit)
                val i = (y * width + x) * 4
                for (channel in 0..2) pixels[i + channel] = (color[channel] * 255).toInt().toByte()
                pixels[i + 3] = (amount * 255).toInt().toByte()
            }
        }
        return pixels
    }

    private fun smoothstep(low: Float, high: Float, value: Float): Float {
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun Double.radians(): Double = this * PI / 180

    private fun Double.degrees(): Double = this * 180 / PI
}
