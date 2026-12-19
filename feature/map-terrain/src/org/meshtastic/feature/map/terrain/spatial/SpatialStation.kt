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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The space station that floats over the 3D map's mesh and turns slowly round its middle. */
object SpatialStation {
    /** How long one turn round the mesh takes. */
    const val ORBIT_PERIOD_SECONDS = 240.0

    /** How far out from the map's middle the turn is, as a share of the map's radius. */
    const val ORBIT_SHARE = 0.3f

    /** How far over the highest ground or roof it floats, in room meters. */
    const val CLEARANCE = 0.1f

    /** The room it needs above and below its middle, in room meters. */
    const val HALF_HEIGHT = 0.024f

    /** The most the station grows as the map zooms in, so it never fills the table. */
    const val MAXIMUM_GROWTH = 3f

    /** How much bigger than at the whole mesh the station is drawn at [zoom]: as much as the map, up to the cap. */
    fun growth(zoom: Double): Float = if (zoom.isFinite()) min(max(zoom.toFloat(), 1f), MAXIMUM_GROWTH) else 1f

    /**
     * How high the station's middle floats, in model units ([counterScale] of them a room meter): [CLEARANCE] over the
     * highest of the terrain and the roofs, and under [ceiling] where there is one, though never into what it is over.
     */
    fun height(terrainTop: Float, roofTop: Float?, counterScale: Float, ceiling: Float? = null): Float {
        val top = max(terrainTop, roofTop ?: Float.NEGATIVE_INFINITY)
        val wanted = top + CLEARANCE * counterScale
        if (ceiling == null) return wanted
        return max(min(wanted, ceiling - HALF_HEIGHT * counterScale), top + HALF_HEIGHT * counterScale)
    }

    /** The orbit's radius in the station's own units, for a map of [diskRadius] with the station drawn at [scale]. */
    fun orbitRadius(diskRadius: Float, scale: Float): Float = ORBIT_SHARE * diskRadius / scale

    /** The orbit's angle in radians, [seconds] on from [angle]; Reduce Motion holds it where it is. */
    fun advance(angle: Double, seconds: Double, reduceMotion: Boolean): Double =
        if (reduceMotion) angle else (angle + 2 * PI / ORBIT_PERIOD_SECONDS * seconds) % (2 * PI)

    /**
     * Where the station is at [angle] on an orbit of [radius], from the map's middle with y up: it starts on +x and
     * goes counterclockwise seen from above, and its yaw about +y is the angle itself.
     */
    fun orbitPosition(angle: Double, radius: Float): Vec3 =
        Vec3(radius * cos(angle).toFloat(), 0f, -radius * sin(angle).toFloat())
}
