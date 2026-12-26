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
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchpadTapDetectorTest {

    private val taps = TouchpadTapDetector()

    @Test
    fun `a touch that rolls a little is a tap`() {
        taps.onMotion(MotionEvent.ACTION_DOWN, 100f, 50f)
        taps.onMotion(MotionEvent.ACTION_MOVE, 110f, 45f)

        assertTrue(taps.onMotion(MotionEvent.ACTION_UP, 110f, 45f))
    }

    @Test
    fun `a back swipe is not a tap`() {
        taps.onMotion(MotionEvent.ACTION_DOWN, 300f, 50f)
        taps.onMotion(MotionEvent.ACTION_MOVE, 200f, 50f)

        assertFalse(taps.onMotion(MotionEvent.ACTION_UP, 100f, 50f))
    }

    @Test
    fun `a swipe that returns to where it began is not a tap`() {
        taps.onMotion(MotionEvent.ACTION_DOWN, 100f, 50f)
        taps.onMotion(MotionEvent.ACTION_MOVE, 200f, 50f)

        assertFalse(taps.onMotion(MotionEvent.ACTION_UP, 100f, 50f))
    }

    @Test
    fun `a two finger touch is not a tap`() {
        taps.onMotion(MotionEvent.ACTION_DOWN, 100f, 50f)
        taps.onMotion(MotionEvent.ACTION_POINTER_DOWN, 100f, 50f)

        assertFalse(taps.onMotion(MotionEvent.ACTION_UP, 100f, 50f))
    }
}
