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
package org.meshtastic.core.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.safeCatching
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupCommitTest {
    private val batches = mutableListOf<List<Int>>()
    private var gate = CompletableDeferred(Unit)
    private var failure: Throwable? = null
    private val group =
        GroupCommit<Int>(maxBatch = 3) { batch ->
            batches += batch
            gate.await()
            failure?.let { throw it }
        }

    /** Starts a write of 0 that holds the commit open, so what follows queues behind it. */
    private fun TestScope.holdCommit() = launch {
        gate = CompletableDeferred()
        group.write(0)
    }
        .also { runCurrent() }

    @Test
    fun `writes that arrive during a commit share the next batches in order up to the limit`() = runTest {
        holdCommit()
        val writes = (1..4).map { launch { group.write(it) } }
        runCurrent()
        assertFalse(writes.any { it.isCompleted }, "a write returned before its commit")

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(listOf(0), listOf(1, 2, 3), listOf(4)), batches)
        assertTrue(writes.all { it.isCompleted })
    }

    @Test
    fun `a failed batch fails every write in it and the next write still commits`() = runTest {
        holdCommit().also { gate.complete(Unit) }.join()
        gate = CompletableDeferred()
        failure = IllegalStateException("disk full")
        val writes = (1..2).map { async { safeCatching { group.write(it) } } }
        runCurrent()
        val shared = async { safeCatching { group.write(3) } }
        runCurrent()
        gate.complete(Unit)

        assertEquals(listOf("disk full", "disk full"), writes.map { it.await().exceptionOrNull()?.message })
        assertEquals("disk full", shared.await().exceptionOrNull()?.message)
        failure = null
        group.write(4)
        assertEquals(listOf(4), batches.last())
    }

    @Test
    fun `a commit that was itself cancelled fails its writes instead of cancelling them`() = runTest {
        failure = CancellationException("pool closed")

        val error = safeCatching { group.write(1) }.exceptionOrNull()

        assertEquals("The commit was cancelled", error?.message)
    }

    @Test
    fun `cancelling the write that is committing still commits the others in its batch`() = runTest {
        val first = holdCommit()
        val leader = launch { group.write(1) }
        val follower = async { group.write(2) }
        runCurrent()
        val open = gate
        gate = CompletableDeferred()
        open.complete(Unit)
        runCurrent()
        assertEquals(listOf(1, 2), batches.last(), "the second batch is open")

        leader.cancel()
        gate.complete(Unit)

        follower.await()
        assertTrue(first.isCompleted)
    }

    @Test
    fun `a write cancelled while it waits is not committed`() = runTest {
        holdCommit()
        val cancelled = launch { group.write(1) }
        val kept = launch { group.write(2) }
        runCurrent()

        cancelled.cancel()
        runCurrent()
        gate.complete(Unit)
        kept.join()

        assertEquals(listOf(listOf(0), listOf(2)), batches)
    }
}
