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
package org.meshtastic.core.ui.input

import org.meshtastic.proto.DisplayFrame
import kotlin.math.abs

// Firmware input_broker_event codes (src/input/InputBroker.h). USER_PRESS is
// what physical touch drivers emit for a tap, with touch coordinates attached.
const val INPUT_SELECT = 10
const val INPUT_SELECT_LONG = 11
const val INPUT_UP = 17
const val INPUT_DOWN = 18
const val INPUT_LEFT = 19
const val INPUT_RIGHT = 20
const val INPUT_BACK = 27
const val INPUT_USER_PRESS = 28

// ANYKEY carries a character in kb_char rather than a navigation code.
const val INPUT_ANYKEY = 0xFF

/** Scales a position along a mirrored screen drawn [extentPx] long back to one of the display's [devicePixels]. */
fun toDevicePixel(position: Float, extentPx: Int, devicePixels: Int): Int =
    (position / extentPx * devicePixels).toInt().coerceIn(0, (devicePixels - 1).coerceAtLeast(0))

/** The direction event for a completed drag, along its dominant axis; null under [threshold], as accidental. */
fun swipeInputEvent(dx: Float, dy: Float, threshold: Float): Int? = when {
    abs(dx) < threshold && abs(dy) < threshold -> null
    abs(dx) >= abs(dy) -> if (dx > 0) INPUT_RIGHT else INPUT_LEFT
    else -> if (dy > 0) INPUT_DOWN else INPUT_UP
}

/**
 * Whether a USER_PRESS without coordinates acts as the user button on a screen sending [format] frames: MUI, the only
 * RGB565 source, takes every USER_PRESS as a touch at its coordinates instead.
 */
fun userPressIsButton(format: DisplayFrame.Format?): Boolean = format != null && format != DisplayFrame.Format.RGB565
