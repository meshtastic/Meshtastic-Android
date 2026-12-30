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
package org.meshtastic.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * One composer submission's authorization to clear the draft text it carries, owned by the send reserved for that
 * submission.
 *
 * Two submissions of the same text produce distinct instances, so object identity distinguishes an older submission
 * from a newer one even when the text repeats. [text] is the exact submitted text and [priorStoredDraft] is the stored
 * draft the composer last observed for the same backing storage and conversation, when known; both are safe to read
 * across threads. [markSaveStarted] records where the send's admitted save starts, classifying later cancellations as
 * possibly committed. [admitInsert] atomically wins the insert admission at the database transaction entry, and
 * [interruptSave] abandons an insert that has not entered yet or reports the result of one already in progress, which
 * [markSaveCommitted] and [markSaveFailed] record definitively. [invalidate] permanently retires the draft clear, after
 * which text and prior stay null and gated clears do nothing, while an invalidated token still admits an insert that
 * has not been abandoned or resolved.
 */
class DraftClear(text: String, priorStoredDraft: String? = null) {
    /** How an interrupted send's admitted insert stands when its caller stops waiting. */
    enum class SaveInterruption {
        /** The insert admission was abandoned before the transaction entered; no later insert can win it. */
        ABANDONED,

        /** The insert transaction won admission and has not recorded its commit or rollback yet. */
        IN_TRANSACTION,

        /** The insert transaction committed before the interruption was recorded. */
        COMMITTED,

        /** The admitted insert transaction rolled back and recorded its failure. */
        FAILED,
    }

    private enum class InsertState {
        OPEN,
        IN_TRANSACTION,
        COMMITTED,
        FAILED,
        ABANDONED,
    }

    private data class State(
        val text: String,
        val priorStoredDraft: String?,
        val saveStarted: Boolean = false,
        val insertState: InsertState = InsertState.OPEN,
        val retired: Boolean = false,
    ) {
        val saveCommitted: Boolean
            get() = insertState == InsertState.COMMITTED
    }

    private val state = MutableStateFlow(State(text, priorStoredDraft))

    /** The still-live state, or null once [invalidate] retired the token. */
    private val live: State?
        get() = state.value.takeUnless { it.retired }

    /** The submitted text while this token is live, or null after [invalidate]. */
    val text: String?
        get() = live?.text

    /**
     * The exact stored draft this submission's composer had observed for the same storage and conversation before newer
     * keystrokes replaced it, or null when unknown or after [invalidate]. Matched exactly so a value written by someone
     * else cannot be cleared by approximation. [resolvePriorStoredDraft] fills an unknown value after the send started.
     */
    val priorStoredDraft: String?
        get() = live?.priorStoredDraft

    /**
     * Supplies a stored draft observed for this submission after the send started — for example read back from the
     * admitted database when the composer had no observation yet. Never overwrites a known value, and a retired token
     * stays retired.
     */
    fun resolvePriorStoredDraft(prior: String) {
        state.update { current ->
            if (!current.retired && current.priorStoredDraft == null) {
                current.copy(priorStoredDraft = prior)
            } else {
                current
            }
        }
    }

    /**
     * Whether the send's admitted durable save has started. The admitted queued save marks this after its final
     * cancellation check, immediately before its noncancellable commit region, so every suspension the send went
     * through before that entry stays classifiable as pre-save and a cancellation there may safely re-arm the draft
     * this token carries. From the mark on, [admitInsert] and [interruptSave] classify whether the transaction entry
     * won admission and whether an interrupted transaction is still in progress. Monotonic and safe to read across
     * threads: it survives [invalidate], so a finishing send can still classify its own cancellation.
     */
    val saveStarted: Boolean
        get() = state.value.saveStarted

    /** Records that the admitted durable save is starting. Monotonic; idempotent. */
    fun markSaveStarted() {
        state.update { it.copy(saveStarted = true) }
    }

    /**
     * Atomically wins this token's insert admission for the database transaction that is starting. Called as the
     * transaction's first step, before the row or draft write: a callback still waiting for its transaction when the
     * caller recorded [interruptSave] loses and must insert nothing. Returns false when this token never admitted the
     * insert or already resolved it; an invalidated token still admits its intended insert and only suppresses the
     * draft clear.
     */
    fun admitInsert(): Boolean {
        while (true) {
            val current = state.value
            if (current.insertState != InsertState.OPEN) return false
            if (state.compareAndSet(current, current.copy(insertState = InsertState.IN_TRANSACTION))) return true
        }
    }

    /**
     * Whether the admitted durable save positively committed its transaction. Recorded only after the admitted database
     * write's insert and conditional draft clear have both committed, so a cancellation or failure past the boundary is
     * distinguishable from a refused, superseded, or timed-out write that committed nothing. Monotonic, idempotent, and
     * safe to read across threads: it survives [invalidate], so a finishing send can still classify its own outcome.
     */
    val saveCommitted: Boolean
        get() = state.value.saveCommitted

    /**
     * Records that the admitted durable save's transaction committed. Only an admitted transaction ([admitInsert])
     * reaches this positive resolution; a failed, abandoned, or unadmitted token never commits. Monotonic and
     * idempotent.
     */
    fun markSaveCommitted() {
        while (true) {
            val current = state.value
            if (current.insertState != InsertState.IN_TRANSACTION) return
            if (state.compareAndSet(current, current.copy(insertState = InsertState.COMMITTED))) return
        }
    }

    /**
     * Records that the admitted durable save's transaction rolled back or failed. Only an admitted transaction
     * ([admitInsert]) reaches this failure resolution; a failure before the transaction entry leaves the token open for
     * [interruptSave] to abandon. Monotonic and idempotent.
     */
    fun markSaveFailed() {
        while (true) {
            val current = state.value
            if (current.insertState != InsertState.IN_TRANSACTION) return
            if (state.compareAndSet(current, current.copy(insertState = InsertState.FAILED))) return
        }
    }

    /**
     * Records that the caller stopped waiting on this save and resolves what its insert may do. Before the transaction
     * entered, the insert admission is abandoned atomically: a callback still waiting for its connection can never
     * insert or clear afterwards. Once the transaction won admission, the interruption leaves it owned until
     * [markSaveCommitted] or [markSaveFailed] resolves it; the caller retains the send reservation and clear token
     * until then. A committed or failed transaction is reported as already resolved.
     */
    fun interruptSave(): SaveInterruption {
        while (true) {
            val current = state.value
            if (current.insertState != InsertState.OPEN) {
                return when (current.insertState) {
                    InsertState.IN_TRANSACTION -> SaveInterruption.IN_TRANSACTION
                    InsertState.COMMITTED -> SaveInterruption.COMMITTED
                    InsertState.FAILED -> SaveInterruption.FAILED
                    else -> SaveInterruption.ABANDONED
                }
            }
            if (state.compareAndSet(current, current.copy(insertState = InsertState.ABANDONED))) {
                return SaveInterruption.ABANDONED
            }
        }
    }

    /**
     * Completes when an admitted transaction records its definitive result: true after a commit, false after a
     * rollback. Call only while [interruptSave] reported [SaveInterruption.IN_TRANSACTION], whose transaction has not
     * resolved yet; a token that never entered or already failed never needs a waiter.
     */
    suspend fun awaitSaveResolution(): Boolean {
        val resolved = state.first { it.insertState == InsertState.COMMITTED || it.insertState == InsertState.FAILED }
        return resolved.insertState == InsertState.COMMITTED
    }

    /**
     * Returns true when this live token authorizes clearing [storedDraft]: the stored draft equals the positively known
     * [priorStoredDraft], or matches [text] modulo surrounding whitespace, since the composer submits trimmed text
     * while the stored draft keeps its exact keystrokes. An invalidated token never matches.
     */
    fun matchesStoredDraft(storedDraft: String): Boolean {
        val liveState = live ?: return false
        return liveState.priorStoredDraft == storedDraft || liveState.text.trim() == storedDraft.trim()
    }

    /** Permanently retires this token so its reads are null and later clears do nothing. Idempotent. */
    fun invalidate() {
        state.update { it.copy(text = "", priorStoredDraft = null, retired = true) }
    }
}
