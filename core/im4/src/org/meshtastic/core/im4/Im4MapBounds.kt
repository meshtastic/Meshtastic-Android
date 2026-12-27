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
@file:Suppress("MagicNumber")

package org.meshtastic.core.im4

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

private const val E7 = 1e-7

/** Where an image lies on the map, in degrees. When [east] is less than [west] it crosses the 180th meridian. */
data class Im4MapBounds(val north: Double, val west: Double, val south: Double, val east: Double) {
    /** The latitude and longitude of the center of cell ([x], [y]) of a [width] by [height] image. */
    fun center(x: Int, y: Int, width: Int, height: Int): Pair<Double, Double> {
        val top = mercatorY(north)
        val latitude = latitude(top + (mercatorY(south) - top) * (y + 0.5) / height)
        val longitude = west + longitudeSpan(west, east) * (x + 0.5) / width
        return latitude to if (longitude > 180) longitude - 360 else longitude
    }

    companion object {
        /**
         * The bounds a sender gives as three edges in 1e-7 degrees. The fourth follows from the image's shape, whose
         * cells are square in Web Mercator. Null when the edges name no area or it runs off the projection.
         */
        fun of(northE7: Int, westE7: Int, eastE7: Int, width: Int, height: Int): Im4MapBounds? {
            val north = northE7 * E7
            val west = westE7 * E7
            val east = eastE7 * E7
            val onGlobe = north in -90.0..90.0 && west in -180.0..180.0 && east in -180.0..180.0
            if (!onGlobe || westE7 == eastE7 || width < 1 || height < 1) return null
            val top = mercatorY(north)
            val bottom = top + longitudeSpan(west, east) / 360 * height / width
            return if (top > 0 && bottom < 1) Im4MapBounds(north, west, latitude(bottom), east) else null
        }
    }
}

private fun longitudeSpan(west: Double, east: Double) = if (east > west) east - west else east - west + 360

private fun mercatorY(latitude: Double): Double {
    val t = tan(latitude * PI / 180)
    return (1 - ln(t + sqrt(t * t + 1)) / PI) / 2
}

private fun latitude(y: Double) = atan(sinh(PI * (1 - 2 * y))) * 180 / PI
