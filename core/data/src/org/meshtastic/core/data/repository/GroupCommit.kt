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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Commits items that arrive together as one batch. The first writer in line commits everything waiting, up to
 * [maxBatch], while the rest wait for it, so nothing is delayed to fill a batch and [write] still returns only once its
 * item is committed. Items commit in the order [write] was called.
 */
internal class GroupCommit<T>(private val maxBatch: Int, private val commit: suspend (List<T>) -> Unit) {
    private class Pending<T>(val item: T) {
        val committed = CompletableDeferred<Unit>()
    }

    private val waiting = Channel<Pending<T>>(Channel.UNLIMITED)
    private val turn = Mutex()

    /** Commits [item]. A batch that fails rethrows its error to every writer with an item in it. */
    suspend fun write(item: T) {
        val pending = Pending(item)
        waiting.trySend(pending)
        try {
            turn.withLock {
                while (!pending.committed.isCompleted) {
                    currentCoroutineContext().ensureActive()
                    // The batch holds other writers' items, so this writer's cancellation must not stop it.
                    withContext(NonCancellable) { commitWaiting() }
                }
            }
            pending.committed.await()
        } catch (e: CancellationException) {
            pending.committed.cancel(e)
            throw e
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun commitWaiting() {
        val batch = buildList {
            while (size < maxBatch) {
                val next = waiting.tryReceive().getOrNull() ?: break
                if (!next.committed.isCompleted) add(next)
            }
        }
        try {
            commit(batch.map { it.item })
            batch.forEach { it.committed.complete(Unit) }
        } catch (e: Throwable) {
            // No writer's cancellation reaches this commit, so one thrown here is a failure. Passed on as it is, it
            // would end every writer in the batch as if it had been cancelled, and the loss would go unreported.
            val failure = if (e is CancellationException) IllegalStateException("The commit was cancelled", e) else e
            batch.forEach { it.committed.completeExceptionally(failure) }
        }
    }
}
