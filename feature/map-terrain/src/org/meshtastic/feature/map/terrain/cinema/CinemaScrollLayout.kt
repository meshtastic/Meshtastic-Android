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

/**
 * A castle tower board drawn as a parchment scroll between two wooden rollers, fitted to its anchor, which covers the
 * whole scroll, rollers and knobs included. Rolling it up winds the parchment onto the bottom roller as that rides up
 * to the top one; the scroll keeps its full size either way. Lengths are meters, y from the anchor's center, up.
 */
data class CinemaScrollLayout(val width: Float, val height: Float) {
    /** The parchment's width: the rollers' knobbed ends reach [OVERHANG_FRACTION] of it past each side. */
    val parchmentWidth: Float = width / (1 + 2 * OVERHANG_FRACTION)

    /** How thick each roller is. */
    val roller: Float = parchmentWidth * ROLLER_FRACTION

    /** The parchment's height when fully let down. */
    val parchmentHeight: Float = height - 2 * roller

    /** The center of the top roller, which stays put. */
    val topRollerY: Float = height / 2 - roller / 2

    /** The top of the parchment, just under the top roller. */
    val parchmentTop: Float = height / 2 - roller

    /** How much parchment shows when [unrolled] of it is let down, 0 rolled up to 1 let down. */
    fun shownHeight(unrolled: Float): Float = parchmentHeight * unrolled.coerceIn(0f, 1f)

    /** The center of the bottom roller when [unrolled] of the parchment is let down. */
    fun bottomRollerY(unrolled: Float): Float = parchmentTop - shownHeight(unrolled) - roller / 2

    companion object {
        /**
         * A roller's thickness, as a fraction of the parchment's width; `castle_tower.py` sizes the anchors with it.
         */
        const val ROLLER_FRACTION = 0.045f

        /** How far a roller reaches past each side, as a fraction of the parchment's width. */
        const val OVERHANG_FRACTION = 0.055f

        /** How long rolling up or letting down takes, eased in and out. */
        const val ROLL_MILLIS = 600
    }
}
