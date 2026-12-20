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

import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEG
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Where the card for a marker out the lookout's windows opens: from the viewer's own eye, at reading distance, just
 * right of the marker as the viewer sees it, and no lower than a little under level.
 */
object LookoutCardPlacement {
    /** How far from the eye the card hangs: past the rooms' 1.5 m clear zone, near enough to read. */
    const val DISTANCE = 1.5f

    /** The card never opens lower than this, in degrees below level, so it stays off the sill. */
    const val LOWEST_DEGREES = -2.0

    /** Room between the marker's edge and the card's, in degrees. */
    const val GAP_DEGREES = 1.0

    /** The card's center, with [eye] and [marker] in the same frame, y up. */
    fun center(eye: Vec3, marker: Vec3, markerWidthDegrees: Double, cardHalfWidth: Float): Vec3 {
        val dx = (marker.x - eye.x).toDouble()
        val dy = (marker.y - eye.y).toDouble()
        val dz = (marker.z - eye.z).toDouble()
        val azimuth = atan2(dx, -dz).degrees()
        val elevation = atan2(dy, hypot(dx, dz)).degrees()
        val cardHalfDegrees = atan((cardHalfWidth / DISTANCE).toDouble()).degrees()
        val toward =
            direction(
                azimuth = azimuth + markerWidthDegrees / 2 + GAP_DEGREES + cardHalfDegrees,
                elevation = max(elevation, LOWEST_DEGREES),
            )
        return Vec3(eye.x + toward.x * DISTANCE, eye.y + toward.y * DISTANCE, eye.z + toward.z * DISTANCE)
    }

    /** The unit direction [azimuth] degrees clockwise from straight ahead (-z) and [elevation] degrees above level. */
    fun direction(azimuth: Double, elevation: Double): Vec3 {
        val around = azimuth * DEG
        val up = elevation * DEG
        return Vec3((sin(around) * cos(up)).toFloat(), sin(up).toFloat(), (-cos(around) * cos(up)).toFloat())
    }

    private fun Double.degrees(): Double = this / DEG
}
