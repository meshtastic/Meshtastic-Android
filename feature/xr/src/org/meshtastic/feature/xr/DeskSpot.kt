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
package org.meshtastic.feature.xr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/** Where on a plane, in the plane's frame, a dropped entity settles: [x] and [z] on its surface. */
data class DeskSpot(val x: Float, val z: Float)

/**
 * Where an entity dropped at ([x], [y], [z]) in a plane's frame settles on it, or null when the drop is off the plane.
 *
 * The plane's frame has +y along its normal and extends [width] along x and [depth] along z, centered. This is the rule
 * SceneCore's anchorable movable applies, with a floor added below the plane as well as the ceiling above it.
 */
fun deskSpot(x: Float, y: Float, z: Float, width: Float, depth: Float): DeskSpot? {
    val onPlane = abs(x) < width / 2f && abs(z) < depth / 2f && abs(y) < DESK_SNAP_HEIGHT_METERS
    return if (onPlane) DeskSpot(x, z) else null
}

/**
 * The turn about the plane's normal, in degrees, that takes the -z forward to the entity's forward ([forwardX],
 * [forwardZ]) laid flat on the plane, so a tipped entity lands level with its heading kept. Zero when it faces straight
 * along the normal.
 */
fun levelYawDegrees(forwardX: Float, forwardZ: Float): Float =
    if (abs(forwardX) < FLAT_EPSILON && abs(forwardZ) < FLAT_EPSILON) {
        0f
    } else {
        // A right-handed turn of θ about +y takes (0, 0, -1) to (-sin θ, 0, -cos θ).
        atan2(-forwardX, -forwardZ) * DEGREES_PER_RADIAN
    }

/** SceneCore's `MovableComponent.MAX_PLANE_ANCHOR_DISTANCE`: how far off a plane a drop may be and still snap. */
const val DESK_SNAP_HEIGHT_METERS = 0.2f

private const val FLAT_EPSILON = 1e-4f

private val DEGREES_PER_RADIAN = 180f / PI.toFloat()
