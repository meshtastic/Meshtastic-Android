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
package org.meshtastic.core.common.util

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Earth constants and spherical math the map, coverage and terrain code share. */
object Geodesy {
    /** Mean Earth radius, meters (IUGG). */
    const val EARTH_RADIUS_M = 6_371_008.8

    /** Radius for radio-horizon and line-of-sight drop: the Earth grown by the standard 4/3 refraction factor. */
    const val EFFECTIVE_EARTH_RADIUS_M = EARTH_RADIUS_M * 4.0 / 3.0

    /** Flat-earth meters per degree of latitude, good for the short offsets map overlays use. */
    const val METERS_PER_DEGREE_LATITUDE = 111_320.0

    /** Radius of the sphere Web Mercator projects, meters (EPSG:3857). */
    const val WEB_MERCATOR_RADIUS_M = 6_378_137.0

    /** Circumference of the Web Mercator sphere, meters. */
    const val WEB_MERCATOR_EQUATOR_M = 2 * PI * WEB_MERCATOR_RADIUS_M

    private const val DEGREES_PER_RADIAN = 180.0 / PI
    private const val METERS_PER_KM = 1000.0
    private const val FULL_TURN_DEGREES = 360.0
    private const val HALF = 2.0

    /**
     * The (latitude, longitude) reached by walking [distanceMeters] from the start along [bearingDegrees] on a sphere.
     */
    fun destination(
        latitude: Double,
        longitude: Double,
        bearingDegrees: Double,
        distanceMeters: Double,
    ): Pair<Double, Double> {
        val angular = distanceMeters / EARTH_RADIUS_M
        val bearing = bearingDegrees / DEGREES_PER_RADIAN
        val lat1 = latitude / DEGREES_PER_RADIAN
        val lon1 = longitude / DEGREES_PER_RADIAN
        val lat2 = asin(sin(lat1) * cos(angular) + cos(lat1) * sin(angular) * cos(bearing))
        val lon2 = lon1 + atan2(sin(bearing) * sin(angular) * cos(lat1), cos(angular) - sin(lat1) * sin(lat2))
        return lat2 * DEGREES_PER_RADIAN to lon2 * DEGREES_PER_RADIAN
    }

    /** Great-circle distance between two points, meters (haversine). */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) / DEGREES_PER_RADIAN
        val dLon = (lon2 - lon1) / DEGREES_PER_RADIAN
        val sinLat = sin(dLat / HALF)
        val sinLon = sin(dLon / HALF)
        val a = sinLat * sinLat + cos(lat1 / DEGREES_PER_RADIAN) * cos(lat2 / DEGREES_PER_RADIAN) * sinLon * sinLon
        return HALF * EARTH_RADIUS_M * asin(max(-1.0, min(1.0, sqrt(a))))
    }

    /** [distanceMeters] in kilometers. */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        distanceMeters(lat1, lon1, lat2, lon2) / METERS_PER_KM

    /** Initial great-circle bearing from the first point to the second, degrees clockwise from north in 0..360. */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = lat1 / DEGREES_PER_RADIAN
        val p2 = lat2 / DEGREES_PER_RADIAN
        val dl = (lon2 - lon1) / DEGREES_PER_RADIAN
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (atan2(y, x) * DEGREES_PER_RADIAN + FULL_TURN_DEGREES) % FULL_TURN_DEGREES
    }
}
