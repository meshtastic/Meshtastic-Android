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

import org.meshtastic.feature.xr.ChirpyExpression.HAPPY
import org.meshtastic.feature.xr.ChirpyExpression.HEARTS
import org.meshtastic.feature.xr.ChirpyExpression.NEUTRAL
import org.meshtastic.feature.xr.ChirpyExpression.SLEEPY
import org.meshtastic.feature.xr.ChirpyExpression.SURPRISED
import org.meshtastic.feature.xr.ChirpyMoodEvent.ALERT
import org.meshtastic.feature.xr.ChirpyMoodEvent.BATTERY_OK
import org.meshtastic.feature.xr.ChirpyMoodEvent.CONNECTION_LOST
import org.meshtastic.feature.xr.ChirpyMoodEvent.CONNECTION_RESTORED
import org.meshtastic.feature.xr.ChirpyMoodEvent.DIRECT_MESSAGE
import org.meshtastic.feature.xr.ChirpyMoodEvent.LOW_BATTERY
import org.meshtastic.feature.xr.ChirpyMoodEvent.MESSAGE
import org.meshtastic.feature.xr.ChirpyMoodEvent.NODE_JOINED
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Expected values come from the approved design table: priorities, holds, cooldowns and the 20 s clip gap. */
class ChirpyMoodTest {
    private var mood = ChirpyMood()

    private fun fire(event: ChirpyMoodEvent, atMs: Long): ChirpyReaction? {
        val (next, reaction) = reduceChirpyMood(mood, event, atMs)
        mood = next
        return reaction
    }

    private fun shownAt(atMs: Long): ChirpyExpression = mood.settle(atMs).expression

    @Test
    fun `a DM preempts a held message and a lower event is dropped during the hold`() {
        assertEquals(ChirpyReaction(HAPPY, CHIRPY_HOP, 3_000L), fire(MESSAGE, 0L))
        assertEquals(HEARTS, fire(DIRECT_MESSAGE, 1_000L)?.expression)
        assertNull(fire(NODE_JOINED, 2_000L))
        assertEquals(HEARTS, shownAt(5_999L))
    }

    @Test
    fun `a hold reverts to neutral and then a lower event shows`() {
        fire(MESSAGE, 0L)
        assertNull(fire(NODE_JOINED, 1_000L))
        assertEquals(NEUTRAL, shownAt(3_000L))
        assertEquals(HAPPY, fire(NODE_JOINED, 3_000L)?.expression)
    }

    @Test
    fun `connection loss holds sleepy until restored and an alert returns to sleepy`() {
        assertEquals(ChirpyReaction(SLEEPY, null, null), fire(CONNECTION_LOST, 0L))
        assertEquals(SLEEPY, shownAt(1_000_000L))
        assertNull(fire(DIRECT_MESSAGE, 10_000L))
        assertEquals(SURPRISED, fire(ALERT, 20_000L)?.expression)
        assertEquals(SLEEPY, shownAt(25_000L))
        assertNull(fire(DIRECT_MESSAGE, 26_000L))
        assertEquals(HAPPY, fire(CONNECTION_RESTORED, 30_000L)?.expression)
        assertEquals(NEUTRAL, shownAt(33_000L))
    }

    @Test
    fun `a restore that follows no loss is dropped`() {
        assertNull(fire(CONNECTION_RESTORED, 0L))
        assertEquals(NEUTRAL, mood.expression)
    }

    @Test
    fun `node joins show at most once a minute`() {
        assertEquals(HAPPY, fire(NODE_JOINED, 0L)?.expression)
        assertNull(fire(NODE_JOINED, 59_999L))
        assertEquals(HAPPY, fire(NODE_JOINED, 60_000L)?.expression)
    }

    @Test
    fun `body clips play at most once per twenty seconds while expressions still change`() {
        assertEquals(CHIRPY_HOP, fire(MESSAGE, 0L)?.clip)
        val muted = fire(MESSAGE, 10_000L)
        assertEquals(HAPPY, muted?.expression)
        assertNull(muted?.clip)
        assertEquals(CHIRPY_HOP, fire(MESSAGE, 20_000L)?.clip)
    }

    @Test
    fun `a low battery dropped during a hold shows once the hold ends`() {
        fire(DIRECT_MESSAGE, 0L)
        assertNull(fire(LOW_BATTERY, 1_000L))
        assertEquals(SLEEPY, shownAt(5_000L))
        mood = mood.settle(5_000L)
        assertEquals(NEUTRAL, shownAt(10_000L))
    }

    @Test
    fun `a battery that recovers during a hold no longer shows as low`() {
        fire(DIRECT_MESSAGE, 0L)
        assertNull(fire(LOW_BATTERY, 1_000L))
        assertNull(fire(BATTERY_OK, 2_000L))
        assertEquals(NEUTRAL, shownAt(5_000L))
    }
}
