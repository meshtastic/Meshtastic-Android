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
package org.meshtastic.feature.map.terrain.tiles3d

import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEG
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point or vector in Earth-centered, Earth-fixed meters (WGS84). */
data class Ecef(val x: Double, val y: Double, val z: Double) {
    operator fun minus(other: Ecef) = Ecef(x - other.x, y - other.y, z - other.z)

    operator fun plus(other: Ecef) = Ecef(x + other.x, y + other.y, z + other.z)

    operator fun times(factor: Double) = Ecef(x * factor, y * factor, z * factor)

    infix fun dot(other: Ecef): Double = x * other.x + y * other.y + z * other.z
}

/** A WGS84 latitude and longitude in degrees with a height in meters above the ellipsoid. */
data class Geodetic(val latitude: Double, val longitude: Double, val height: Double)

/** WGS84 geodetic to ECEF conversions. */
object Wgs84 {
    const val SEMI_MAJOR_AXIS = 6_378_137.0
    const val FLATTENING = 1 / 298.257223563
    private const val ECCENTRICITY_SQUARED = FLATTENING * (2 - FLATTENING)
    private const val ITERATIONS = 6

    /** Smallest radius of curvature on the ellipsoid (meridional, at the equator). */
    const val MIN_RADIUS_OF_CURVATURE = SEMI_MAJOR_AXIS * (1 - ECCENTRICITY_SQUARED)

    fun toEcef(point: Geodetic): Ecef {
        val lat = point.latitude * DEG
        val lon = point.longitude * DEG
        val n = primeVerticalRadius(sin(lat))
        val r = (n + point.height) * cos(lat)
        return Ecef(r * cos(lon), r * sin(lon), (n * (1 - ECCENTRICITY_SQUARED) + point.height) * sin(lat))
    }

    /** Iterates tan(lat) = (z + e²N sin lat) / p, which stays well conditioned at the poles. */
    fun toGeodetic(point: Ecef): Geodetic {
        val p = sqrt(point.x * point.x + point.y * point.y)
        var lat = atan2(point.z, p * (1 - ECCENTRICITY_SQUARED))
        repeat(ITERATIONS) {
            val n = primeVerticalRadius(sin(lat))
            lat = atan2(point.z + ECCENTRICITY_SQUARED * n * sin(lat), p)
        }
        val sinLat = sin(lat)
        val height =
            p * cos(lat) + point.z * sinLat - SEMI_MAJOR_AXIS * sqrt(1 - ECCENTRICITY_SQUARED * sinLat * sinLat)
        return Geodetic(lat / DEG, atan2(point.y, point.x) / DEG, height)
    }

    private fun primeVerticalRadius(sinLat: Double) = SEMI_MAJOR_AXIS / sqrt(1 - ECCENTRICITY_SQUARED * sinLat * sinLat)
}

/**
 * The east-north-up frame tangent to the ellipsoid at [origin]. The scene maps ECEF to the table with `table = scale *
 * (e, u, -n)` of [toLocal], matching SpatialFrame's x east, y up, z south.
 */
class EnuFrame(val origin: Geodetic) {
    val originEcef: Ecef = Wgs84.toEcef(origin)
    val east: Ecef
    val north: Ecef
    val up: Ecef

    init {
        val lat = origin.latitude * PI / HALF_TURN_DEGREES
        val lon = origin.longitude * PI / HALF_TURN_DEGREES
        east = Ecef(-sin(lon), cos(lon), 0.0)
        north = Ecef(-sin(lat) * cos(lon), -sin(lat) * sin(lon), cos(lat))
        up = Ecef(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }

    /** An ECEF point as (east, north, up) meters from the origin. */
    fun toLocal(point: Ecef): Ecef = rotate(point - originEcef)

    /** An ECEF direction as (east, north, up), without the translation. */
    fun rotate(vector: Ecef): Ecef = Ecef(vector dot east, vector dot north, vector dot up)

    private companion object {
        const val HALF_TURN_DEGREES = 180.0
    }
}
