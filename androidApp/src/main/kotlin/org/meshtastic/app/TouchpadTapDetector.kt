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
package org.meshtastic.app

import android.view.MotionEvent
import kotlin.math.abs

/** Finds single taps in the strokes of a glasses touchpad. Swipes, Back included, are never taps. */
class TouchpadTapDetector {

    private var downX = 0f
    private var downY = 0f
    private var tapPossible = false

    /** True when this event completes a tap. */
    fun onMotion(actionMasked: Int, x: Float, y: Float): Boolean {
        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                tapPossible = true
            }

            MotionEvent.ACTION_MOVE -> tapPossible = tapPossible && isWithinSlop(x, y)

            MotionEvent.ACTION_UP -> {
                val tapped = tapPossible && isWithinSlop(x, y)
                tapPossible = false
                return tapped
            }

            // A second finger or a stroke the system took back.
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_CANCEL,
            -> tapPossible = false
        }
        return false
    }

    private fun isWithinSlop(x: Float, y: Float) = abs(x - downX) <= TAP_SLOP_PX && abs(y - downY) <= TAP_SLOP_PX

    private companion object {
        /** Raw touchpad pixels, from Google's audio glasses sample; the phone's touch slop is for another surface. */
        const val TAP_SLOP_PX = 26f
    }
}
