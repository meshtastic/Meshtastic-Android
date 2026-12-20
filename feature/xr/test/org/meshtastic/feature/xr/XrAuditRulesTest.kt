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

import androidx.xr.scenecore.SpatialEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Android XR design and permission rules the shell follows, from the developer guides' numbers. */
class XrAuditRulesTest {

    @Test
    fun `a label too small to read grows to 14 dp at its distance times the font scale`() {
        // 14 dp at 1 m is 14 x 0.868 mm = 12.152 mm, so a 5 mm glyph grows 2.4304 times, and twice that at 2x text.
        assertEquals(2.4304f, labelScale(glyphMeters = 0.005f, viewingMeters = 1f, fontScale = 1f), 1e-4f)
        assertEquals(4.8608f, labelScale(glyphMeters = 0.005f, viewingMeters = 1f, fontScale = 2f), 1e-4f)
    }

    @Test
    fun `a label already large enough is never shrunk`() {
        assertEquals(1f, labelScale(glyphMeters = 0.02f, viewingMeters = 1f, fontScale = 1f))
    }

    @Test
    fun `after a refusal the system shows no prompt so asking again opens settings`() {
        assertEquals(HandTrackingAsk.SETTINGS, handTrackingAsk(granted = false, refused = true, showRationale = false))
        assertEquals(HandTrackingAsk.PROMPT, handTrackingAsk(granted = false, refused = true, showRationale = true))
        assertEquals(HandTrackingAsk.PROMPT, handTrackingAsk(granted = false, refused = false, showRationale = false))
        assertEquals(HandTrackingAsk.NONE, handTrackingAsk(granted = true, refused = true, showRationale = false))
    }

    @Test
    fun `the passthrough button comes back round to the system choice`() {
        val steps = generateSequence(0, ::nextPassthroughStep).take(5).map(::passthroughOpacity).toList()
        val system = SpatialEnvironment.NO_PASSTHROUGH_OPACITY_PREFERENCE
        assertEquals(listOf(system, 0f, system), listOf(steps[0], steps[2], steps[3]))
        assertTrue(steps[1] > 0f && steps[1] < 1f)
        // Three presses lead back to the system choice, so the fourth dims again.
        assertEquals(steps[1], steps[4])
    }
}
