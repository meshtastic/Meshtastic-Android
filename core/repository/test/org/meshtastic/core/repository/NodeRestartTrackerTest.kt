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
package org.meshtastic.core.repository

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NodeRestartTrackerTest {

    @Test
    fun `expectRestart opens the window`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)

        tracker.expectRestart()

        assertTrue(tracker.restartExpected.value)
    }

    @Test
    fun `onConnected closes the window`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        tracker.expectRestart()

        tracker.onConnected()

        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `window expires if the node never comes back`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        tracker.expectRestart(window = 10.seconds)

        advanceTimeBy(9.seconds)
        runCurrent()
        assertTrue(tracker.restartExpected.value)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `overlapping windows keep their own lifetimes`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        tracker.expectRestart(window = 10.seconds)

        advanceTimeBy(8.seconds)
        runCurrent()
        tracker.expectRestart(window = 10.seconds)

        // The first window's own deadline (10s after it opened) passes; the second one (until 18s) stays open.
        advanceTimeBy(3.seconds)
        runCurrent()
        assertTrue(
            tracker.restartExpected.value,
            "the first window expiring must not close the later one",
        )

        advanceTimeBy(8.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value, "the second window expires at its own deadline")
    }

    @Test
    fun `cancelling the newer of two windows keeps the earlier one open`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        // A settings save armed its window; a firmware flow arms its own before that reboot has landed.
        val settings = tracker.expectRestart(window = 10.seconds)
        advanceTimeBy(2.seconds)
        runCurrent()
        val firmware = tracker.expectRestart(window = 10.seconds)

        // The firmware action is refused: its window closes, and the pending settings reboot stays expected.
        firmware.cancel()
        assertTrue(tracker.restartExpected.value, "the earlier window keeps its own lifetime")

        advanceTimeBy(9.seconds)
        runCurrent()
        assertFalse(
            tracker.restartExpected.value,
            "the earlier window expires at its original deadline",
        )
        settings.cancel()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `cancelling the window closes it before the expiry`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val window = tracker.expectRestart(window = 10.seconds)

        advanceTimeBy(2.seconds)
        runCurrent()
        assertTrue(tracker.restartExpected.value)

        window.cancel()

        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `a stale window handle does not close a newer window`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val first = tracker.expectRestart(window = 10.seconds)
        tracker.expectRestart(window = 10.seconds)

        first.cancel()

        assertTrue(tracker.restartExpected.value, "the newer window stays open")

        advanceTimeBy(11.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `a connection closes every open window`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        tracker.expectRestart(window = 5.seconds)
        advanceTimeBy(2.seconds)
        runCurrent()
        tracker.expectRestart(window = 50.seconds)
        assertTrue(tracker.restartExpected.value)

        tracker.onConnected()

        assertFalse(tracker.restartExpected.value)

        // The closed windows' expiries must not resurrect the state.
        advanceTimeBy(60.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `re-arming after a connection opens a fresh window`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val stale = tracker.expectRestart(window = 5.seconds)
        tracker.onConnected()
        assertFalse(tracker.restartExpected.value)

        tracker.expectRestart(window = 10.seconds)
        stale.cancel()

        assertTrue(tracker.restartExpected.value, "a stale handle must not affect a later window")

        advanceTimeBy(6.seconds)
        runCurrent()
        assertTrue(
            tracker.restartExpected.value,
            "the stale window's five-second deadline must not close the fresh ten-second window",
        )

        advanceTimeBy(5.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value, "the fresh window expires at its own deadline")
    }

    @Test
    fun `a zero-length window expires on the next dispatch`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val window = tracker.expectRestart(Duration.ZERO)
        assertTrue(tracker.restartExpected.value)

        runCurrent()

        assertFalse(
            tracker.restartExpected.value,
            "a zero-length window expires without advancing the clock",
        )
        window.cancel()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `repeated arm-and-cancel cycles do not stick`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        repeat(3) {
            val window = tracker.expectRestart(window = 10.seconds)
            advanceTimeBy(1.seconds)
            runCurrent()
            assertTrue(tracker.restartExpected.value)

            window.cancel()
            assertFalse(tracker.restartExpected.value)
        }

        // Two overlapping windows closed in reverse order still settle empty.
        val first = tracker.expectRestart(window = 10.seconds)
        val second = tracker.expectRestart(window = 10.seconds)
        second.cancel()
        assertTrue(tracker.restartExpected.value)
        first.cancel()
        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `cancelling an expired window is harmless`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val window = tracker.expectRestart(window = 10.seconds)

        advanceTimeBy(11.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value)

        window.cancel()

        assertFalse(tracker.restartExpected.value)
    }

    @Test
    fun `an immediate collector can cancel an armed window during publication`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val stale = tracker.expectRestart(window = 10.seconds)
        stale.cancel()
        var reentered = false
        val collector =
            backgroundScope.launch(
                UnconfinedTestDispatcher(testScheduler),
                start = CoroutineStart.UNDISPATCHED,
            ) {
                tracker.restartExpected.collect { expected ->
                    if (expected && !reentered) {
                        reentered = true
                        stale.cancel()
                        tracker.onConnected()
                    }
                }
            }

        val armed = tracker.expectRestart(window = 5.seconds)
        runCurrent()

        assertTrue(reentered, "the collector resumed inline while the tracker published")
        assertFalse(tracker.restartExpected.value, "the reentrant cancellation settled the armed window")
        armed.cancel()
        collector.cancel()
    }

    @Test
    fun `a window armed during cancellation survives stale handles and old expiries`() = runTest {
        val tracker = NodeRestartTracker(backgroundScope)
        val stale = tracker.expectRestart(window = 5.seconds)
        stale.cancel()
        var triggerReentry = false
        var reentered = false
        var replacement: NodeRestartTracker.RestartWindow? = null
        val collector =
            backgroundScope.launch(
                UnconfinedTestDispatcher(testScheduler),
                start = CoroutineStart.UNDISPATCHED,
            ) {
                tracker.restartExpected.collect { expected ->
                    if (!expected && triggerReentry && !reentered) {
                        reentered = true
                        stale.cancel()
                        replacement = tracker.expectRestart(window = 10.seconds)
                    }
                }
            }
        val current = tracker.expectRestart(window = 5.seconds)

        triggerReentry = true
        tracker.onConnected()
        runCurrent()

        assertTrue(reentered, "the collector rearmed while the cancellation published")
        val kept = assertNotNull(replacement)
        assertTrue(tracker.restartExpected.value, "the rearmed window stays expected")
        stale.cancel()
        current.cancel()
        assertTrue(tracker.restartExpected.value, "stale handles cannot close the rearmed window")

        advanceTimeBy(6.seconds)
        runCurrent()
        assertTrue(tracker.restartExpected.value, "the old five-second expiry cannot close it")

        advanceTimeBy(5.seconds)
        runCurrent()
        assertFalse(tracker.restartExpected.value, "the rearmed window expires at its own ten-second deadline")
        kept.cancel()
        collector.cancel()
    }
}
