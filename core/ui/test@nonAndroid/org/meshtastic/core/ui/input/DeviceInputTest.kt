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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Expected codes are firmware's input_broker_event values (src/input/InputBroker.h), written out as numbers. */
class DeviceInputTest {

    @Test
    fun aTapScalesFromTheDrawnSizeToDisplayPixels() {
        assertEquals(96, toDevicePixel(position = 384f, extentPx = 512, devicePixels = 128))
        assertEquals(16, toDevicePixel(position = 64f, extentPx = 256, devicePixels = 64))
    }

    @Test
    fun aTapOnTheFarEdgeStaysOnTheDisplay() {
        assertEquals(127, toDevicePixel(position = 512f, extentPx = 512, devicePixels = 128))
        assertEquals(0, toDevicePixel(position = -3f, extentPx = 512, devicePixels = 128))
    }

    @Test
    fun aSwipeSendsTheDirectionItMovedIn() {
        assertEquals(20, swipeInputEvent(dx = 120f, dy = 10f, threshold = 100f))
        assertEquals(19, swipeInputEvent(dx = -120f, dy = 10f, threshold = 100f))
        assertEquals(18, swipeInputEvent(dx = 10f, dy = 120f, threshold = 100f))
        assertEquals(17, swipeInputEvent(dx = 10f, dy = -120f, threshold = 100f))
    }

    @Test
    fun aDiagonalSwipeFollowsItsLongerAxis() {
        assertEquals(18, swipeInputEvent(dx = 110f, dy = 150f, threshold = 100f))
        assertEquals(19, swipeInputEvent(dx = -150f, dy = -110f, threshold = 100f))
    }

    @Test
    fun aDragShorterThanTheThresholdSendsNothing() {
        assertNull(swipeInputEvent(dx = 99f, dy = -99f, threshold = 100f))
    }

    // firmware tftSetup.cpp muiInjectInputEvent: USER_PRESS on MUI (RGB565 frames) is injectTouch(touchX, touchY).
    @Test
    fun aUserPressIsAButtonOnlyOnAScreenKnownNotToBeMui() {
        assertTrue(userPressIsButton(DisplayFrame.Format.MONO_VLSB))
        assertFalse(userPressIsButton(DisplayFrame.Format.RGB565))
        assertFalse(userPressIsButton(null))
    }
}
