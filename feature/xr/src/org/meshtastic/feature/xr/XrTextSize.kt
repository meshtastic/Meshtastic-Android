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

import kotlin.math.max

/**
 * How much to enlarge a label drawn in the scene whose glyphs are [glyphMeters] tall, so they read as at least Android
 * XR's 14 dp text at [viewingMeters], times the user's [fontScale]. Never shrinks a label.
 */
internal fun labelScale(glyphMeters: Float, viewingMeters: Float, fontScale: Float): Float {
    if (glyphMeters <= 0f) return 1f
    val floor = viewingMeters * MILLIMETERS_PER_DP_PER_METER * MIN_TEXT_DP / MILLIMETERS_PER_METER * fontScale
    return max(1f, floor / glyphMeters)
}

/** How far the user is taken to be from the terrain table's labels: the panel's 1.75 m, less the table's reach. */
internal const val TABLE_VIEWING_METERS = 1.2f

private const val MILLIMETERS_PER_DP_PER_METER = 0.868f
private const val MIN_TEXT_DP = 14f
private const val MILLIMETERS_PER_METER = 1000f
