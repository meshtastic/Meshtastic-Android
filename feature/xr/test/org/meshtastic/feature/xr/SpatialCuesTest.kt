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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialCuesTest {
    @Test
    fun `a burst of one cue sounds once until the gap has passed`() {
        val gate = CueGate(minGapMillis = 1_000)

        assertTrue(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_000, audioEnabled = true))
        assertFalse(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_001, audioEnabled = true))
        assertFalse(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_999, audioEnabled = true))
        assertTrue(gate.admit(SpatialCue.MessageReceived, nowMillis = 6_000, audioEnabled = true))
    }

    @Test
    fun `a cue is silent while spatial audio is off and does not hold back the next one`() {
        val gate = CueGate(minGapMillis = 1_000)

        assertFalse(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_000, audioEnabled = false))
        assertTrue(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_001, audioEnabled = true))
    }

    @Test
    fun `one cue does not hold back a different cue`() {
        val gate = CueGate(minGapMillis = 1_000)

        assertTrue(gate.admit(SpatialCue.MessageReceived, nowMillis = 5_000, audioEnabled = true))
        assertTrue(gate.admit(SpatialCue.RouteReturned, nowMillis = 5_001, audioEnabled = true))
    }

    @Test
    fun `an unread count that rises sounds the message cue`() {
        val tracker = UnreadCueTracker()
        tracker.cue(2)

        assertEquals(SpatialCue.MessageReceived, tracker.cue(3))
    }

    @Test
    fun `unread messages already there, read ones and a count still loading sound nothing`() {
        val tracker = UnreadCueTracker()

        assertNull(tracker.cue(null))
        assertNull(tracker.cue(4))
        assertNull(tracker.cue(4))
        assertNull(tracker.cue(1))
        // A count that drops out while loading is not a fall to zero: the next rise is measured from 1.
        assertNull(tracker.cue(null))
        assertNull(tracker.cue(1))
    }
}
