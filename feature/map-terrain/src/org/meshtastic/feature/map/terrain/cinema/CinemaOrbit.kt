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
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.normalized
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.map.terrain.spatial.unaryMinus
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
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
object CinemaOrbit {
    const val ALTITUDE_KM = 420.0
    const val EARTH_RADIUS_KM = 6371.0

    /** One trip round Earth. */
    const val PERIOD_SECONDS = PERIOD_MINUTES * SECONDS_PER_MINUTE

    /** The panel's speed runs from real time to this many times faster. */
    const val MAXIMUM_SPEED = 10

    /** The clouds drift over the ground a little faster than it turns. */
    const val CLOUD_RATE = 1.06

    /** How far out the globe's center is drawn; Earth is to scale for this distance. */
    const val GLOBE_DISTANCE = 1_200f
    val globeRadius: Float = GLOBE_DISTANCE * (EARTH_RADIUS_KM / (EARTH_RADIUS_KM + ALTITUDE_KM)).toFloat()
    val cloudRadius: Float = globeRadius * ((EARTH_RADIUS_KM + CLOUD_HEIGHT_KM) / EARTH_RADIUS_KM).toFloat()
    val airRadius: Float = globeRadius * ((EARTH_RADIUS_KM + AIR_HEIGHT_KM) / EARTH_RADIUS_KM).toFloat()

    /** The point on the ground under the station when the room opens, and the way north runs from it. */
    const val NADIR_LATITUDE = 25.0
    const val NADIR_LONGITUDE = -78.0
    val north: Vec3 = Vec3(NORTH_EASTWARD, 0f, -1f).normalized()

    /** The way the station flies over the ground, in degrees east of north. */
    const val TRACK_HEADING_DEGREES = 45.0

    /** A unit vector [azimuth] degrees clockwise from the front and [elevation] degrees up. */
    fun direction(azimuth: Double, elevation: Double): Vec3 {
        val a = azimuth.radians()
        val e = elevation.radians()
        return Vec3((sin(a) * cos(e)).toFloat(), sin(e).toFloat(), (-cos(a) * cos(e)).toFloat())
    }

    /** Earth's center: up and behind the seat, so its edge crosses the cupola's front windows. */
    val earthDirection: Vec3 = direction(azimuth = EARTH_AZIMUTH, elevation = EARTH_ELEVATION)

    private val up: Vec3 = -earthDirection
    private val northHere: Vec3 = (north - up * north.dot(up)).normalized()
    private val eastHere: Vec3 = northHere.cross(up)

    /** The unit vector toward the sun: over the ground under the station by day, just past Earth's edge by night. */
    fun sunDirection(side: CinemaEarthSide): Vec3 {
        val day = direction(azimuth = DAY_SUN_AZIMUTH, elevation = DAY_SUN_ELEVATION)
        if (side == CinemaEarthSide.DAY) return day
        val across = (day - earthDirection * day.dot(earthDirection)).normalized()
        val angle = NIGHT_SUN_PAST_EARTH_DEGREES.radians()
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
    fun groundOrientation(angle: Double): Quat =
        Quat.axisAngle(spinAxis, (angle % (2 * PI)).toFloat()) * orientation

    /** The cloud shell's rotation about the globe's center, in stage axes, once the ground has turned [angle]. */
    fun cloudOrientation(angle: Double): Quat = groundOrientation(angle * CLOUD_RATE)

    /** The point on the ground straight under the station once the globe has turned [angle] radians. */
    fun nadir(angle: Double): LatLon {
        val point = groundOrientation(angle).inverse().rotate(up)
        val latitude = asin(point.y.toDouble().coerceIn(-1.0, 1.0))
        return LatLon(latitude.degrees(), atan2(-point.z.toDouble(), point.x.toDouble()).degrees())
    }

    /** One trip's ground track from the opening nadir, as [samples] even steps and the point that closes the loop. */
    fun groundTrack(samples: Int): List<LatLon> = (0..samples).map { nadir(2 * PI * it / samples) }
}

private fun Double.radians(): Double = this * PI / HALF_TURN_DEGREES

private fun Double.degrees(): Double = this * HALF_TURN_DEGREES / PI

private const val HALF_TURN_DEGREES = 180.0
private const val PERIOD_MINUTES = 92.0
private const val SECONDS_PER_MINUTE = 60
private const val CLOUD_HEIGHT_KM = 8
private const val AIR_HEIGHT_KM = 70
private const val NORTH_EASTWARD = 0.35f
private const val EARTH_AZIMUTH = 180.0
private const val EARTH_ELEVATION = 64.0
private const val DAY_SUN_AZIMUTH = -50.0
private const val DAY_SUN_ELEVATION = -10.0
private const val NIGHT_SUN_PAST_EARTH_DEGREES = 72.0
