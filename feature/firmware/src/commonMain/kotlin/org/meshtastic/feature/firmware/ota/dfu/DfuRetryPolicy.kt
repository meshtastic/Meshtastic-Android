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
package org.meshtastic.feature.firmware.ota.dfu

import org.meshtastic.feature.firmware.ota.i
import org.meshtastic.feature.firmware.ota.w
import org.meshtastic.sdk.LogSink

private const val TAG = "DfuRetryPolicy"

/**
 * Where a bounded DFU upload run stands between sessions. [uploadAttempts] counts started uploads, with a stale-session
 * cleanup giving its attempt back; [activeAttempts] is the current limit, promoted once on first engagement.
 */
internal data class DfuRetryState(
    val protocol: DfuProtocolKind,
    val budget: DfuAttemptBudget,
    val maxStaleResets: Int,
    val uploadAttempts: Int = 0,
    val activeAttempts: Int = budget.preEngagementAttempts,
    val staleResets: Int = 0,
    val engaged: Boolean = false,
    val firstMidStreamDrop: LegacyDfuException.MidStreamDisconnect? = null,
    val lastError: Throwable? = null,
) {
    val profile: LegacyDfuStreamProfile
        get() =
            if (protocol == DfuProtocolKind.LEGACY && firstMidStreamDrop != null) {
                LegacyDfuStreamProfile.RECOVERY
            } else {
                LegacyDfuStreamProfile.NORMAL
            }

    /** Starts the next upload, or gives up once the attempt limit is reached. */
    fun nextUpload(): DfuRetryStep = if (uploadAttempts < activeAttempts) {
        DfuRetryStep.Upload(copy(uploadAttempts = uploadAttempts + 1))
    } else {
        giveUp(staleExhausted = false)
    }

    /** Decides what follows a failed session. */
    fun afterFailure(failure: DfuUploadResult.Failure): DfuRetryStep {
        val error = failure.error
        val nowEngaged = engaged || failure.protocolEngaged
        // Promotion comes before the exhaustion check, so an engaged Legacy probe gets its full budget.
        val promoted =
            copy(
                engaged = nowEngaged,
                activeAttempts =
                if (!engaged && nowEngaged) maxOf(activeAttempts, budget.engagedAttempts) else activeAttempts,
                lastError = error,
            )

        return if (protocol == DfuProtocolKind.LEGACY && error is LegacyDfuException.StaleSessionReset) {
            promoted.afterStaleSession()
        } else {
            promoted.afterUploadFailure(error)
        }
    }

    /** A stale session never uploaded, so it gives its attempt back and draws on the stale budget instead. */
    private fun afterStaleSession(): DfuRetryStep {
        val stale = copy(uploadAttempts = uploadAttempts - 1, staleResets = staleResets + 1)
        return if (stale.staleResets > maxStaleResets) {
            stale.giveUp(staleExhausted = true)
        } else {
            DfuRetryStep.StaleCleanup(stale)
        }
    }

    private fun afterUploadFailure(error: Throwable): DfuRetryStep {
        val dropped =
            if (protocol == DfuProtocolKind.LEGACY && error is LegacyDfuException.MidStreamDisconnect) {
                copy(firstMidStreamDrop = firstMidStreamDrop ?: error)
            } else {
                this
            }
        return when {
            dropped.uploadAttempts >= dropped.activeAttempts -> dropped.giveUp(staleExhausted = false)

            error.keepsDroppedSession() && dropped.staleResets < maxStaleResets ->
                DfuRetryStep.Retry(dropped.copy(staleResets = dropped.staleResets + 1), resetPrime = true)

            else -> DfuRetryStep.Retry(dropped, resetPrime = false)
        }
    }

    private fun giveUp(staleExhausted: Boolean) = DfuRetryStep.GiveUp(
        state = this,
        error =
        lastError
            ?: DfuException.TransferFailed("DFU upload failed after $activeAttempts attempts ($protocol)"),
        staleExhausted = staleExhausted,
    )
}

internal sealed interface DfuRetryStep {
    val state: DfuRetryState

    /** Run a session with [DfuRetryState.profile]. */
    data class Upload(override val state: DfuRetryState) : DfuRetryStep

    /** Reset-prime a stale bootloader, then upload again. Not a retry: the session never uploaded. */
    data class StaleCleanup(override val state: DfuRetryState) : DfuRetryStep

    /** Announce [nextAttempt] of [totalAttempts], reset-prime or wait, then upload again. */
    data class Retry(override val state: DfuRetryState, val resetPrime: Boolean) : DfuRetryStep {
        val nextAttempt: Int
            get() = state.uploadAttempts + 1

        val totalAttempts: Int
            get() = state.activeAttempts
    }

    data class GiveUp(override val state: DfuRetryState, val error: Throwable, val staleExhausted: Boolean) :
        DfuRetryStep
}

/**
 * Drives the bounded Legacy/Secure DFU upload retry loop. The decisions live in [DfuRetryState]; this runs their side
 * effects. Callers supply a [runUploadSession] lambda that returns the next [DfuUploadResult] and a
 * [resetStaleBootloader] lambda that performs the fresh-connection RESET-prime cycle. Exceptions thrown by either
 * propagate.
 *
 * Policy:
 * - Active attempt limit starts at [DfuAttemptBudget.preEngagementAttempts]; the first [DfuUploadResult.Failure] whose
 *   `protocolEngaged=true` promotes the active limit to [DfuAttemptBudget.engagedAttempts] BEFORE the budget-exhaustion
 *   check runs, so an engaged Legacy probe receives its full retry budget.
 * - Non-[LegacyDfuException.StaleSessionReset] failures consume one upload attempt.
 * - A [LegacyDfuException.StaleSessionReset] consumes one of [maxStaleResets], NOT an upload attempt — the cleanup
 *   cycle never tried to upload.
 * - After the first [LegacyDfuException.MidStreamDisconnect] on Legacy, every subsequent Legacy attempt uses
 *   [LegacyDfuStreamProfile.RECOVERY]; a stale-session alone never switches the profile.
 * - A mid-stream drop on a bootloader known to predate [BOOTLOADER_RESTARTS_AFTER_DROP] runs a reset-prime cleanup
 *   (from the [maxStaleResets] budget) before the retry instead of the inter-attempt delay, since that START would be
 *   refused with INVALID_STATE. A 2.6.0 or later bootloader, or an unknown version, retries directly.
 * - All exit paths are bounded: the loop stops when the upload-attempt budget is exhausted or the stale-response budget
 *   is exceeded. Up to [maxStaleResets] reset-prime cleanups run; the next stale response terminates without another
 *   cleanup.
 * - [DfuProtocolKind.SECURE] carries pre==engaged budgets, so engagement promotion is a no-op there.
 *
 * If a mid-stream drop preceded the terminal failure, the first [LegacyDfuException.MidStreamDisconnect] is attached as
 * a suppressed exception on the surfaced error so the underlying cause stays visible.
 */
internal suspend fun runDfuRetryLoop(
    log: LogSink,
    protocol: DfuProtocolKind,
    budget: DfuAttemptBudget,
    maxStaleResets: Int,
    runUploadSession: suspend (LegacyDfuStreamProfile) -> DfuUploadResult,
    resetStaleBootloader: suspend () -> Unit,
    interAttemptDelay: suspend () -> Unit,
    onRetryScheduled: (nextAttempt: Int, totalAttempts: Int) -> Unit = { _, _ -> },
): DfuUploadResult {
    var step = DfuRetryState(protocol, budget, maxStaleResets).nextUpload()
    while (true) {
        val state = step.state
        step =
            when (step) {
                is DfuRetryStep.Upload -> {
                    log.i(TAG) {
                        "DFU: upload attempt ${state.uploadAttempts}/${state.activeAttempts} " +
                            "($protocol, profile=${state.profile})"
                    }
                    when (val result = runUploadSession(state.profile)) {
                        DfuUploadResult.Success -> return result

                        is DfuUploadResult.Failure ->
                            state.afterFailure(result).also { logFailure(log, state, result, it) }
                    }
                }

                is DfuRetryStep.StaleCleanup -> {
                    resetStaleBootloader()
                    state.nextUpload()
                }

                is DfuRetryStep.Retry -> {
                    onRetryScheduled(step.nextAttempt, step.totalAttempts)
                    if (step.resetPrime) {
                        log.i(TAG) {
                            "DFU: bootloader predates $BOOTLOADER_RESTARTS_AFTER_DROP and keeps a dropped session; " +
                                "reset-priming before the retry (${state.staleResets}/$maxStaleResets) ($protocol)"
                        }
                        resetStaleBootloader()
                    } else {
                        interAttemptDelay()
                    }
                    state.nextUpload()
                }

                is DfuRetryStep.GiveUp -> {
                    val error = step.error
                    // Keep the original mid-stream failure visible even when the terminal failure is a later one.
                    state.firstMidStreamDrop?.let { drop -> if (error !== drop) error.addSuppressed(drop) }
                    return DfuUploadResult.Failure(error, state.engaged)
                }
            }
    }
}

private fun logFailure(log: LogSink, before: DfuRetryState, result: DfuUploadResult.Failure, step: DfuRetryStep) {
    val after = step.state
    val protocol = after.protocol
    if (after.activeAttempts > before.activeAttempts) {
        log.i(TAG) {
            "DFU: protocol engaged; promoting upload budget " +
                "(${after.budget.preEngagementAttempts} → ${after.budget.engagedAttempts}) ($protocol)"
        }
    }
    val error = result.error
    when {
        step is DfuRetryStep.GiveUp && step.staleExhausted ->
            log.w(TAG) {
                "DFU: stale cleanup exhausted (${after.staleResets} > ${after.maxStaleResets}) — giving up on $protocol"
            }

        step is DfuRetryStep.StaleCleanup && after.firstMidStreamDrop != null ->
            log.i(TAG) {
                "DFU: stale cleanup cycle ${after.staleResets}/${after.maxStaleResets} after mid-stream drop " +
                    "(expected) ($protocol)"
            }

        // The first session came up stale with no drop: the device was likely stranded in its bootloader already.
        step is DfuRetryStep.StaleCleanup ->
            log.w(TAG) {
                "DFU: stale cleanup cycle ${after.staleResets}/${after.maxStaleResets} — unexpected initial stale " +
                    "session ($protocol)"
            }

        protocol == DfuProtocolKind.LEGACY && error is LegacyDfuException.MidStreamDisconnect ->
            log.w(TAG, error) {
                "DFU: mid-stream disconnect at host in-flight offset ${error.bytesSent}/${error.totalBytes} " +
                    "(state=${error.connectionState}); subsequent $protocol attempts will use " +
                    "${LegacyDfuStreamProfile.RECOVERY}"
            }

        else ->
            log.w(TAG, error) {
                "DFU: upload attempt ${before.uploadAttempts}/${after.activeAttempts} failed ($protocol): " +
                    "${error::class.simpleName}"
            }
    }
}

/**
 * True for a mid-stream drop on a bootloader known to predate [BOOTLOADER_RESTARTS_AFTER_DROP], which refuses the next
 * START with INVALID_STATE until it is reset. An unknown version is false, so it takes the reactive stale-session path.
 */
internal fun Throwable.keepsDroppedSession(): Boolean = this is LegacyDfuException.MidStreamDisconnect &&
    bootloaderVersion?.let { it < BOOTLOADER_RESTARTS_AFTER_DROP } == true
