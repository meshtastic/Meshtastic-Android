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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class SpatialCuesTest {
    private val gate = CueGate(minGapMillis = 1_000)
    private var started = 0

    private fun sound(cue: SpatialCue, nowMillis: Long, audioEnabled: Boolean = true, stream: Int = 1) =
        gate.sound(cue, nowMillis, audioEnabled) {
            started++
            stream
        }

    @Test
    fun `a burst of one cue sounds once until the gap has passed`() {
        sound(SpatialCue.MessageReceived, nowMillis = 5_000)
        sound(SpatialCue.MessageReceived, nowMillis = 5_001)
        sound(SpatialCue.MessageReceived, nowMillis = 5_999)
        assertEquals(1, started)

        sound(SpatialCue.MessageReceived, nowMillis = 6_000)
        assertEquals(2, started)
    }

    @Test
    fun `a cue is silent while spatial audio is off and does not hold back the next one`() {
        sound(SpatialCue.MessageReceived, nowMillis = 5_000, audioEnabled = false)
        assertEquals(0, started)

        sound(SpatialCue.MessageReceived, nowMillis = 5_001)
        assertEquals(1, started)
    }

    @Test
    fun `one cue does not hold back a different cue`() {
        sound(SpatialCue.MessageReceived, nowMillis = 5_000)
        sound(SpatialCue.RouteReturned, nowMillis = 5_001)

        assertEquals(2, started)
    }

    @Test
    fun `a cue that fails to start does not hold back the next one`() {
        sound(SpatialCue.MessageReceived, nowMillis = 5_000, stream = 0)
        sound(SpatialCue.MessageReceived, nowMillis = 5_001)

        assertEquals(2, started)
    }

    @Test
    fun `an unread count that rises sounds the message cue`() {
        val tracker = UnreadCueTracker()
        tracker.cue(UnreadMessages(myNodeNum = 1, count = 2))

        assertEquals(SpatialCue.MessageReceived, tracker.cue(UnreadMessages(myNodeNum = 1, count = 3)))
    }

    @Test
    fun `unread messages already there, read ones and a count still loading sound nothing`() {
        val tracker = UnreadCueTracker()

        assertNull(tracker.cue(null))
        assertNull(tracker.cue(UnreadMessages(myNodeNum = 1, count = 4)))
        assertNull(tracker.cue(UnreadMessages(myNodeNum = 1, count = 4)))
        assertNull(tracker.cue(UnreadMessages(myNodeNum = 1, count = 1)))
    }

    @Test
    fun `a count that drops out while loading keeps the count before it`() {
        val tracker = UnreadCueTracker()
        tracker.cue(UnreadMessages(myNodeNum = 1, count = 1))

        assertNull(tracker.cue(null))
        assertEquals(SpatialCue.MessageReceived, tracker.cue(UnreadMessages(myNodeNum = 1, count = 2)))
    }

    @Test
    fun `a count that rises with a new local node sounds nothing`() {
        val tracker = UnreadCueTracker()
        tracker.cue(UnreadMessages(myNodeNum = 1, count = 2))

        assertNull(tracker.cue(UnreadMessages(myNodeNum = 2, count = 5)))
        assertEquals(SpatialCue.MessageReceived, tracker.cue(UnreadMessages(myNodeNum = 2, count = 6)))
    }

    @Test
    fun `a new count that arrives before its node number is paired with that node`() = runTest(timeout = 10.seconds) {
        val myNodeNum = MutableStateFlow<Int?>(1)
        val counts = MutableStateFlow(0)
        val seen = mutableListOf<UnreadMessages>()
        backgroundScope.launch { settledUnreadMessages(myNodeNum, counts, settleMillis = 500).toList(seen) }
        advanceTimeBy(1_000)

        counts.value = 7
        advanceTimeBy(50)
        myNodeNum.value = 2
        advanceTimeBy(1_000)

        assertEquals(listOf(UnreadMessages(1, 0), UnreadMessages(2, 7)), seen)
    }
}
