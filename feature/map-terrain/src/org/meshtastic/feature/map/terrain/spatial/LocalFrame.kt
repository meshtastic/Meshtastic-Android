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
import org.meshtastic.feature.map.terrain.cinema.Meters
import kotlin.math.cos
import kotlin.math.round

/**
 * A flat-earth frame in meters east and north of [origin], accurate to well under a meter over a city or a table's
 * reach. Longitude differences wrap across ±180, so a point just over the antimeridian lands a short way east or west.
 */
class LocalFrame(val origin: LatLon) {
    /** Meters per degree of longitude at the origin's latitude. */
    val metersPerDegreeLongitude: Double = Geodesy.METERS_PER_DEGREE_LATITUDE * cos(origin.latitude * SpatialUnits.DEG)

    /** Meters east of the origin at [longitude], the short way round. */
    fun east(longitude: Double): Double = wrappedDegrees(longitude - origin.longitude) * metersPerDegreeLongitude

    /** Meters north of the origin at [latitude]. */
    fun north(latitude: Double): Double = (latitude - origin.latitude) * Geodesy.METERS_PER_DEGREE_LATITUDE

    /** [coordinate] in meters east and north of the origin. */
    fun of(coordinate: LatLon): Meters = Meters(east(coordinate.longitude), north(coordinate.latitude))

    /** The coordinate [east] and [north] meters from the origin. */
    fun coordinate(east: Double, north: Double): LatLon = LatLon(
        origin.latitude + north / Geodesy.METERS_PER_DEGREE_LATITUDE,
        origin.longitude + east / metersPerDegreeLongitude,
    )

    /** The coordinate at [point] meters from the origin. */
    fun coordinate(point: Meters): LatLon = coordinate(point.east, point.north)

    companion object {
        private const val TURN = 360.0

        /** [degrees] of longitude as the shortest signed angle, in -180..180. */
        fun wrappedDegrees(degrees: Double): Double = degrees - TURN * round(degrees / TURN)
    }
}
