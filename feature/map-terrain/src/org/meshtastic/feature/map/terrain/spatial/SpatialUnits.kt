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

/** Unit factors the spatial and cinema code share. */
object SpatialUnits {
    /** Radians per degree. */
    const val DEG = PI / 180

    /** Degrees per radian. */
    const val DEGREES = 180 / PI

    /** Floats per x, y, z vertex. */
    const val XYZ = 3

    /** Nanoseconds per second, for frame clocks. */
    const val NANOS_PER_SECOND = 1_000_000_000.0
}
