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
package org.meshtastic.feature.settings.debugging

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The logcat viewer's refresh ownership: a refresh publishes its capture, a refresh superseded by a newer one cannot
 * publish over it even when its capture ignores cancellation and finishes last, starting a refresh cancels the one in
 * flight, and the snapshot holds the last published capture while the newest is in flight.
 *
 * Progress is driven with runCurrent(): the holder launches into backgroundScope, whose tasks are background work the
 * scheduler's advanceUntilIdle stops before, while runCurrent drains the tasks scheduled at the current virtual time.
 * Every refresh and completion is followed by runCurrent so each refresh is observed in start order.
 */
class LogcatSnapshotsTest {

    @Test
    fun `a refresh publishes its capture`() = runTest {
        val gate = CompletableDeferred(LogcatCapture.plain("first"))
        val snapshots = LogcatSnapshots(backgroundScope) { gate.await() }

        snapshots.refresh()
        runCurrent()

        assertEquals(LogcatCapture.plain("first"), snapshots.snapshot.value)
    }

    @Test
    fun `a superseded refresh cannot publish over the refresh that replaced it`() = runTest {
        // The gates pair with the refreshes in start order: the first refresh reads `stale`, the second `fresh`.
        val stale = CompletableDeferred<LogcatCapture>()
        val fresh = CompletableDeferred<LogcatCapture>()
        val gates = ArrayDeque(listOf(stale, fresh))
        val snapshots =
            LogcatSnapshots(backgroundScope) {
                // NonCancellable models the blocking capture read: cancelling the refresh cannot stop it, so the
                // superseded capture resumes and finishes after the one that replaced it.
                val gate = gates.removeFirst()
                withContext(NonCancellable) { gate.await() }
            }

        snapshots.refresh()
        runCurrent()
        snapshots.refresh()
        runCurrent()

        fresh.complete(LogcatCapture.plain("fresh"))
        runCurrent()
        assertEquals(LogcatCapture.plain("fresh"), snapshots.snapshot.value, "the replacement publishes first")

        stale.complete(LogcatCapture.plain("stale"))
        runCurrent()
        assertEquals(
            LogcatCapture.plain("fresh"),
            snapshots.snapshot.value,
            "the superseded capture finished last and must not publish over the refresh that replaced it",
        )
    }

    @Test
    fun `starting a refresh cancels the refresh in flight`() = runTest {
        var supersededCaptureObservedCancellation = false
        val gate = CompletableDeferred<LogcatCapture>()
        val snapshots =
            LogcatSnapshots(backgroundScope) {
                try {
                    gate.await()
                } catch (e: CancellationException) {
                    supersededCaptureObservedCancellation = true
                    throw e
                }
            }

        snapshots.refresh()
        runCurrent()
        snapshots.refresh()
        runCurrent()

        assertTrue(supersededCaptureObservedCancellation, "the superseded refresh's capture observed its cancellation")

        gate.complete(LogcatCapture.plain("second"))
        runCurrent()
        assertEquals(LogcatCapture.plain("second"), snapshots.snapshot.value)
    }

    @Test
    fun `the last published capture stays while a superseded capture finishes before the newest one lands`() = runTest {
        val first = CompletableDeferred(LogcatCapture.plain("first"))
        val superseded = CompletableDeferred<LogcatCapture>()
        val newest = CompletableDeferred<LogcatCapture>()
        // The gates pair with the refreshes in start order: the first refresh reads `first`.
        val gates = ArrayDeque(listOf(first, superseded, newest))
        val snapshots =
            LogcatSnapshots(backgroundScope) {
                // NonCancellable lets the superseded capture finish after its cancellation, the way the blocking
                // read on the I/O dispatcher does: the late completion must reach the publish decision itself, or
                // the held snapshot passes on the cancellation instead of the newest-ticket check.
                withContext(NonCancellable) { gates.removeFirst().await() }
            }

        snapshots.refresh()
        runCurrent()
        assertEquals(LogcatCapture.plain("first"), snapshots.snapshot.value)

        snapshots.refresh()
        runCurrent()
        snapshots.refresh()
        runCurrent()

        superseded.complete(LogcatCapture.plain("superseded"))
        runCurrent()
        assertEquals(
            LogcatCapture.plain("first"),
            snapshots.snapshot.value,
            "the snapshot holds the last published capture until the newest one lands",
        )

        newest.complete(LogcatCapture.plain("newest"))
        runCurrent()
        assertEquals(LogcatCapture.plain("newest"), snapshots.snapshot.value)
    }
}
