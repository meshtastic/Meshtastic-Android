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

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import org.meshtastic.core.ble.BleConnectionFactory
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_bootloader_downloading
import org.meshtastic.core.resources.firmware_update_bootloader_installing
import org.meshtastic.core.resources.firmware_update_bootloader_mismatch
import org.meshtastic.core.resources.firmware_update_bootloader_model_unknown
import org.meshtastic.core.resources.firmware_update_bootloader_not_back
import org.meshtastic.core.resources.firmware_update_bootloader_not_upgraded
import org.meshtastic.core.resources.firmware_update_bootloader_unverified
import org.meshtastic.core.resources.firmware_update_bootloader_uploading
import org.meshtastic.core.resources.firmware_update_connecting_attempt
import org.meshtastic.core.resources.firmware_update_enabling_dfu
import org.meshtastic.core.resources.firmware_update_not_found_in_release
import org.meshtastic.core.resources.firmware_update_ota_failed
import org.meshtastic.core.resources.firmware_update_preparing_flash
import org.meshtastic.core.resources.firmware_update_retrying_upload
import org.meshtastic.core.resources.firmware_update_slow_bootloader_hint
import org.meshtastic.core.resources.firmware_update_start_timed_out
import org.meshtastic.core.resources.firmware_update_starting_dfu
import org.meshtastic.core.resources.firmware_update_uploading
import org.meshtastic.core.resources.firmware_update_uploading_after_bootloader
import org.meshtastic.core.resources.firmware_update_validating
import org.meshtastic.core.resources.firmware_update_waiting_reboot
import org.meshtastic.feature.firmware.BootloaderDfuZip
import org.meshtastic.feature.firmware.FirmwareArtifact
import org.meshtastic.feature.firmware.FirmwareFileHandler
import org.meshtastic.feature.firmware.FirmwareRetriever
import org.meshtastic.feature.firmware.FirmwareUpdateHandler
import org.meshtastic.feature.firmware.FirmwareUpdateState
import org.meshtastic.feature.firmware.ProgressState
import org.meshtastic.feature.firmware.ota.BleScanTimings
import org.meshtastic.feature.firmware.ota.DfuSessionTimings
import org.meshtastic.feature.firmware.ota.FirmwareUpdateTimings
import org.meshtastic.feature.firmware.ota.ThroughputTracker
import org.meshtastic.feature.firmware.ota.calculateMacPlusOne
import org.meshtastic.feature.firmware.ota.downloadWithProgress
import org.meshtastic.feature.firmware.ota.formatTransferProgress
import org.meshtastic.feature.firmware.ota.retryWithDelay
import org.meshtastic.feature.firmware.ota.scanForBleDevice
import org.meshtastic.feature.firmware.wireValue
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

/**
 * Real upload attempts a confirmed Legacy primary is allowed before declaring failure. Legacy DFU has no resume, so a
 * failed upload requires a whole fresh session (new transport + reconnect + re-handshake). Stale-session cleanup cycles
 * do NOT consume this budget (see [MAX_LEGACY_STALE_RESETS]).
 */
internal const val LEGACY_SESSION_ATTEMPTS = 3

/**
 * Maximum number of stale-session cleanup cycles a Legacy run will perform. A [LegacyDfuException.StaleSessionReset]
 * surfaces when the bootloader rejects START_DFU with INVALID_STATE (a half-finished previous session is wedged in the
 * bootloader). The cleanup connects a fresh transport, RESETs, and waits for the bootloader to reboot into a clean OTA
 * session. This budget is separate from [LEGACY_SESSION_ATTEMPTS] so a run that legitimately needs to reset-prime more
 * than once (e.g. a mid-stream drop that left the bootloader wedged twice in a row) is not punished by losing an upload
 * attempt for a cleanup that did not actually try to upload.
 */
internal const val MAX_LEGACY_STALE_RESETS = 2

/** Limited probe/fallback budget for inconclusive detection or alternate-protocol attempts. */
internal const val LIMITED_SESSION_ATTEMPTS = 1

/**
 * Two-stage session budget.
 *
 * [preEngagementAttempts] limits speculative connection attempts before the selected DFU service has been confirmed.
 * [engagedAttempts] applies after a connection to that protocol's DFU service succeeds. Engagement means the selected
 * protocol's DFU service was connected to; it does not by itself universally prevent fallback (see
 * [DfuFallbackCoordinator] for the fallback policy). Secure always carries [preEngagementAttempts] == [engagedAttempts]
 * so engagement never expands its budget.
 */
internal data class DfuAttemptBudget(val preEngagementAttempts: Int, val engagedAttempts: Int) {
    init {
        require(preEngagementAttempts in 1..engagedAttempts) {
            "preEngagementAttempts ($preEngagementAttempts) must be in 1..engagedAttempts ($engagedAttempts)"
        }
    }
}

/**
 * Transport-dispatch key: which [DfuUploadTransport] implementation ([SecureDfuTransport] or [LegacyDfuTransport]) to
 * use, and therefore which DFU service UUID its scan/connect is filtering on.
 */
internal enum class DfuProtocolKind {
    SECURE,
    LEGACY,
}

/**
 * Outcome of bootloader service detection. Unlike [DfuProtocolKind] (which is the transport-dispatch key), this type
 * keeps the "neither service observed" case representable instead of silently coercing it to one protocol.
 */
internal sealed class BootloaderDetection {
    /** Legacy DFU service (`1530`) was observed in the advertisement. Treat the bootloader as Legacy DFU. */
    data object LegacyObserved : BootloaderDetection()

    /** Secure DFU service (`FE59`) was observed in the advertisement. Treat the bootloader as Secure DFU. */
    data object SecureObserved : BootloaderDetection()

    /**
     * Neither DFU service was conclusively observed inside the detection window. Causes of an inconclusive scan include
     * advertisement-interval timing, Android scan duty-cycling, OS-level advertisement cache, and the bootloader not
     * having resumed advertising yet after the buttonless reboot.
     */
    data object Unknown : BootloaderDetection()
}

internal sealed class DfuUploadResult {
    data object Success : DfuUploadResult()

    data class Failure(val error: Throwable, val protocolEngaged: Boolean) : DfuUploadResult()
}

/**
 * Owns fallback ordering and retry budget policy. Whether an alternate protocol is tried after a primary failure
 * depends on the [detection] outcome and engagement state — see [shouldTryAlternateAfterFailure].
 */
internal class DfuFallbackCoordinator(
    private val detection: BootloaderDetection,
    private val timings: DfuSessionTimings = DfuSessionTimings(),
) {

    suspend fun execute(uploadWithRetry: suspend (DfuProtocolKind, DfuAttemptBudget) -> DfuUploadResult) {
        val orderedProtocols = detection.orderedProtocols()
        Logger.i { "DFU: detection=$detection → protocols=$orderedProtocols" }

        var primaryError: Throwable? = null
        for ((index, protocol) in orderedProtocols.withIndex()) {
            val isPrimary = index == 0
            val hasAlternateProtocol = index < orderedProtocols.lastIndex
            val budget = budgetFor(protocol, isPrimary)
            if (isPrimary) {
                Logger.i {
                    "DFU: primary protocol=$protocol " +
                        "(upload attempts pre=${budget.preEngagementAttempts}, engaged=${budget.engagedAttempts})"
                }
            } else {
                Logger.w { "DFU: trying alternate protocol=$protocol (detection=$detection, budget=$budget)" }
            }

            when (val result = uploadWithRetry(protocol, budget)) {
                DfuUploadResult.Success -> return

                is DfuUploadResult.Failure -> {
                    if (isPrimary) {
                        primaryError = result.error
                    }
                    if (!hasAlternateProtocol || !shouldTryAlternateAfterFailure(isPrimary, result.protocolEngaged)) {
                        throw primaryError.withSuppressedAlternate(result.error)
                    }
                    Logger.w {
                        "DFU: $protocol failed; trying alternate protocol (detection=$detection, " +
                            "protocolEngaged=${result.protocolEngaged}): ${result.error::class.simpleName}"
                    }
                }
            }
        }
        error("DFU fallback exhausted with non-empty protocol list (detection=$detection)")
    }

    /**
     * The ordered list of protocols to attempt for this detection outcome. The first element is the primary; the second
     * is the alternate. Whether the alternate is reached depends on [shouldTryAlternateAfterFailure], not ordering.
     */
    private fun BootloaderDetection.orderedProtocols(): List<DfuProtocolKind> = when (this) {
        BootloaderDetection.LegacyObserved -> listOf(DfuProtocolKind.LEGACY, DfuProtocolKind.SECURE)
        BootloaderDetection.SecureObserved -> listOf(DfuProtocolKind.SECURE, DfuProtocolKind.LEGACY)
        BootloaderDetection.Unknown -> listOf(DfuProtocolKind.LEGACY, DfuProtocolKind.SECURE)
    }

    /**
     * Two-stage upload-attempt budget for the given protocol in this detection context.
     * - Confirmed Legacy primary ([BootloaderDetection.LegacyObserved]): full [LEGACY_SESSION_ATTEMPTS] (3) budget
     *   before AND after engagement — the protocol was conclusively observed.
     * - Unknown Legacy primary: [LIMITED_SESSION_ATTEMPTS] (1) pre-engagement probe so Secure fallback stays timely,
     *   promoted to [LEGACY_SESSION_ATTEMPTS] (3) once Legacy engages and is conclusively identified.
     * - Legacy alternate (e.g. SecureObserved → Legacy fallback): same Unknown-style two-stage budget — pre-engagement
     *   probe of 1, full Legacy budget of 3 once engaged.
     * - Secure: 1/1 — never expanded by engagement, since the Secure recovery path is single-shot.
     */
    private fun budgetFor(protocol: DfuProtocolKind, isPrimary: Boolean): DfuAttemptBudget = when {
        protocol == DfuProtocolKind.SECURE ->
            DfuAttemptBudget(
                preEngagementAttempts = timings.limitedSessionAttempts,
                engagedAttempts = timings.limitedSessionAttempts,
            )

        protocol == DfuProtocolKind.LEGACY && isPrimary && detection == BootloaderDetection.LegacyObserved ->
            DfuAttemptBudget(
                preEngagementAttempts = timings.legacySessionAttempts,
                engagedAttempts = timings.legacySessionAttempts,
            )

        // Unknown Legacy primary and Legacy alternate: speculative probe that promotes on engagement.
        else ->
            DfuAttemptBudget(
                preEngagementAttempts = timings.limitedSessionAttempts,
                engagedAttempts = timings.legacySessionAttempts,
            )
    }

    private fun shouldTryAlternateAfterFailure(isPrimary: Boolean, protocolEngaged: Boolean): Boolean {
        if (!isPrimary) return false
        return when (detection) {
            // Unknown detection: Legacy is tried first, Secure fallback only if Legacy fails before engagement.
            BootloaderDetection.Unknown -> !protocolEngaged

            // Conclusive detection: a pre-engagement failure of the observed protocol does NOT immediately try the
            // opposite protocol. Alternate fallback is retained only after engagement failure — insurance against a
            // stale or misleading conclusive detection.
            BootloaderDetection.LegacyObserved,
            BootloaderDetection.SecureObserved,
            -> protocolEngaged
        }
    }

    private fun Throwable?.withSuppressedAlternate(alternateError: Throwable): Throwable {
        val primary = this ?: return alternateError
        if (primary !== alternateError) {
            primary.addSuppressed(alternateError)
        }
        return primary
    }
}

/** The DFU service UUID this protocol scans for, for diagnostic logging. Mirrors the transport's own scan filter. */
private fun DfuProtocolKind.serviceUuid(): Uuid = when (this) {
    DfuProtocolKind.LEGACY -> LegacyDfuUuids.SERVICE
    DfuProtocolKind.SECURE -> SecureDfuUuids.SERVICE
}

/**
 * UI state for a [DfuUploadPhase] reported by the transport during the firmware transfer. PREPARING is a silent wait
 * the user would otherwise read as a hang, so it is a [FirmwareUpdateState.Processing] with its own copy rather than an
 * "Uploading 0%" that never moves.
 */
internal fun dfuUploadPhaseState(phase: DfuUploadPhase, uploadMsg: UiText, slowHint: UiText?): FirmwareUpdateState =
    when (phase) {
        DfuUploadPhase.PREPARING ->
            FirmwareUpdateState.Processing(ProgressState(UiText.Resource(Res.string.firmware_update_preparing_flash)))

        DfuUploadPhase.STARTED,
        DfuUploadPhase.STREAMING,
        -> FirmwareUpdateState.Updating(ProgressState(uploadMsg, 0f, hint = slowHint))
    }

/**
 * Drives the bounded Legacy/Secure DFU upload retry loop. Extracted from [SecureDfuHandler.runDfuUploadWithRetry] so
 * the retry policy can be unit-tested without bringing up the full BLE stack — callers supply a [runUploadSession]
 * lambda that returns the next [DfuUploadResult] and a [resetStaleBootloader] lambda that performs the fresh-connection
 * RESET-prime cycle.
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
@Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "LongMethod")
internal suspend fun runDfuRetryLoop(
    protocol: DfuProtocolKind,
    budget: DfuAttemptBudget,
    maxStaleResets: Int,
    runUploadSession: suspend (LegacyDfuStreamProfile) -> DfuUploadResult,
    resetStaleBootloader: suspend () -> Unit,
    interAttemptDelay: suspend () -> Unit,
    onRetryScheduled: (nextAttempt: Int, totalAttempts: Int) -> Unit = { _, _ -> },
): DfuUploadResult {
    var uploadAttempts = 0
    var staleResets = 0
    var midStreamSeen = false
    var firstMidStreamError: LegacyDfuException.MidStreamDisconnect? = null
    var lastError: Throwable? = null
    var protocolEngaged = false
    var activeAttempts = budget.preEngagementAttempts

    while (uploadAttempts < activeAttempts) {
        var skipInterAttemptDelay = false

        val profile =
            if (protocol == DfuProtocolKind.LEGACY && midStreamSeen) {
                LegacyDfuStreamProfile.RECOVERY
            } else {
                LegacyDfuStreamProfile.NORMAL
            }

        uploadAttempts++
        Logger.i { "DFU: upload attempt $uploadAttempts/$activeAttempts ($protocol, profile=$profile)" }
        when (val result = runUploadSession(profile)) {
            DfuUploadResult.Success -> return result

            is DfuUploadResult.Failure -> {
                lastError = result.error
                val wasEngaged = protocolEngaged
                protocolEngaged = protocolEngaged || result.protocolEngaged

                // Promote the upload budget the moment a session first reports protocolEngaged. Promotion happens
                // BEFORE the budget-exhaustion check (the while condition on the next iteration) so an engaged
                // Legacy probe receives its full retry budget. For Secure (pre==engaged) this is a no-op.
                if (!wasEngaged && protocolEngaged && activeAttempts < budget.engagedAttempts) {
                    activeAttempts = budget.engagedAttempts
                    Logger.i {
                        "DFU: protocol engaged; promoting upload budget " +
                            "(${budget.preEngagementAttempts} → ${budget.engagedAttempts}) ($protocol)"
                    }
                }

                // Legacy-only stale-session handling. StaleSessionReset consumes a stale-reset cycle, NOT an upload
                // attempt — the cycle never tried to upload.
                if (protocol == DfuProtocolKind.LEGACY && result.error is LegacyDfuException.StaleSessionReset) {
                    uploadAttempts--
                    staleResets++
                    if (staleResets > maxStaleResets) {
                        Logger.w {
                            "DFU: stale cleanup exhausted ($staleResets > $maxStaleResets) — giving up on $protocol"
                        }
                        break
                    }
                    if (midStreamSeen) {
                        // Expected: a stale session is the natural residue of a mid-stream drop, so an informational
                        // log keeps the operator calm.
                        Logger.i {
                            "DFU: stale cleanup cycle $staleResets/$maxStaleResets after mid-stream drop " +
                                "(expected) ($protocol)"
                        }
                    } else {
                        // Unexpected: the very first session came up stale with no preceding drop, which usually
                        // means the device was stranded in the bootloader before this update began.
                        Logger.w {
                            "DFU: stale cleanup cycle $staleResets/$maxStaleResets — unexpected initial stale " +
                                "session ($protocol)"
                        }
                    }
                    resetStaleBootloader()
                    skipInterAttemptDelay = true
                }

                if (!skipInterAttemptDelay) {
                    // Mid-stream disconnect: switch subsequent Legacy uploads to the recovery profile and surface the
                    // host in-flight offset in the log so it is not hidden by later cleanup failures.
                    val error = result.error
                    if (protocol == DfuProtocolKind.LEGACY && error is LegacyDfuException.MidStreamDisconnect) {
                        if (!midStreamSeen) {
                            midStreamSeen = true
                            firstMidStreamError = error
                        }
                        Logger.w(error) {
                            "DFU: mid-stream disconnect at host in-flight offset " +
                                "${error.bytesSent}/${error.totalBytes} " +
                                "(state=${error.connectionState}); subsequent $protocol attempts will use " +
                                "${LegacyDfuStreamProfile.RECOVERY}"
                        }
                    } else {
                        Logger.w(error) {
                            "DFU: upload attempt $uploadAttempts/$activeAttempts failed ($protocol): " +
                                "${error::class.simpleName}"
                        }
                    }

                    if (uploadAttempts < activeAttempts) {
                        onRetryScheduled(uploadAttempts + 1, activeAttempts)
                        if (error.keepsDroppedSession() && staleResets < maxStaleResets) {
                            staleResets++
                            Logger.i {
                                "DFU: bootloader predates $BOOTLOADER_RESTARTS_AFTER_DROP and keeps a dropped " +
                                    "session; reset-priming before the retry ($staleResets/$maxStaleResets) ($protocol)"
                            }
                            resetStaleBootloader()
                        } else {
                            interAttemptDelay()
                        }
                    }
                }
            }
        }
    }

    val error = lastError ?: DfuException.TransferFailed("DFU upload failed after $activeAttempts attempts ($protocol)")
    // Keep the original mid-stream failure visible even when the terminal failure is a later cleanup/transfer error.
    firstMidStreamError?.let { drop ->
        if (error !== drop) {
            error.addSuppressed(drop)
        }
    }
    return DfuUploadResult.Failure(error, protocolEngaged)
}

/**
 * True for a mid-stream drop on a bootloader known to predate [BOOTLOADER_RESTARTS_AFTER_DROP], which refuses the next
 * START with INVALID_STATE until it is reset. An unknown version is false, so it takes the reactive stale-session path.
 */
internal fun Throwable.keepsDroppedSession(): Boolean = this is LegacyDfuException.MidStreamDisconnect &&
    bootloaderVersion?.let { it < BOOTLOADER_RESTARTS_AFTER_DROP } == true

/**
 * Cleanup policy for a DFU upload session's transport. Extracted from [SecureDfuHandler.runUploadSession]'s finally
 * block so the skip-abort / always-close contract can be tested directly.
 *
 * Semantics:
 * - Executes in [NonCancellable] so close always runs even if the caller was cancelled.
 * - Skips [DfuUploadTransport.abort] after a completed session — nothing to abort.
 * - Skips [DfuUploadTransport.abort] after a [LegacyDfuException.StaleSessionReset] — some Legacy variants become
 *   unresponsive after INVALID_STATE, so the same-connection RESET may block or be ineffective; the fresh-connection
 *   reset-prime path owns recovery.
 * - Skips [DfuUploadTransport.abort] after a [LegacyDfuException.MidStreamDisconnect] — the link has already dropped,
 *   so there is no live connection over which to deliver an abort.
 * - Attempts [DfuUploadTransport.abort] after a [DfuException.ConnectionFailed] — [DfuException.ConnectionFailed] is
 *   produced by [connectWithRetry] for any exhausted connection or setup failure, including cases where a GATT
 *   connection was established but a subsequent step (e.g. unsupported bootloader version, profile setup) failed. A
 *   usable connection may still exist, so the bounded best-effort abort is attempted before close.
 * - Otherwise calls [DfuUploadTransport.abort], then [DfuUploadTransport.close] in a nested finally.
 * - [DfuUploadTransport.abort]'s own cancellation/Error propagation contract is preserved: the [NonCancellable] context
 *   prevents the outer coroutine cancellation from interrupting close, but an [Error] thrown by abort still propagates
 *   after close runs.
 */
internal suspend fun cleanupDfuSessionTransport(
    transport: DfuUploadTransport,
    completed: Boolean,
    sessionFailure: Throwable?,
) {
    withContext(NonCancellable) {
        val skipAbort =
            sessionFailure is LegacyDfuException.StaleSessionReset ||
                sessionFailure is LegacyDfuException.MidStreamDisconnect
        try {
            if (!completed && !skipAbort) transport.abort()
        } finally {
            transport.close()
        }
    }
}

/**
 * Per-run hooks on [SecureDfuHandler]'s upload session.
 *
 * @property beforeUpload Runs on the connected transport before anything is written; throwing
 *   [DfuException.BootloaderMismatch] ends the run instead of retrying it.
 * @property reportSuccess False when the caller has more to do after this upload and reports the outcome itself.
 */
internal data class UploadSessionOptions(
    val beforeUpload: (suspend (DfuUploadTransport) -> Unit)? = null,
    val reportSuccess: Boolean = true,
    val uploadMessage: UiText? = null,
)

/** The bootloader did not re-advertise within the swap bound after activating a new SoftDevice and bootloader. */
internal class BootloaderSwapTimeout : Exception("Bootloader did not re-advertise after the SoftDevice+bootloader swap")

/**
 * Refuses [asset] unless the bootloader's DIS names the board's `BLEDIS_MODEL` and the SoftDevice the package carries.
 * A missing field refuses too: an app linked for the other SoftDevice does not boot, and a bootloader for other
 * hardware is recoverable only over SWD.
 */
internal fun requireBootloaderMatches(identity: BootloaderIdentity, asset: BootloaderDfuZip) {
    val expectedSoftDevice = asset.softDevice.wireValue
    if (identity.model != asset.bleModel || identity.softDevice != expectedSoftDevice) {
        throw DfuException.BootloaderMismatch(identity, asset.bleModel, expectedSoftDevice)
    }
}

private suspend fun readIdentity(transport: DfuUploadTransport): BootloaderIdentity =
    (transport as? LegacyDfuTransport)?.readBootloaderIdentity() ?: BootloaderIdentity(null, null)

/** The Error state for a failed DFU run. A refused bootloader package wrote nothing, so it owes no recovery. */
internal fun Exception.toErrorState(): FirmwareUpdateState.Error = when (this) {
    is DfuException.StartTimedOut ->
        FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_start_timed_out))

    is DfuException.BootloaderMismatch ->
        FirmwareUpdateState.Error(
            reported.model?.let {
                UiText.Resource(Res.string.firmware_update_bootloader_mismatch, it, expectedModel)
            } ?: UiText.Resource(Res.string.firmware_update_bootloader_model_unknown, expectedModel),
            nothingWritten = true,
        )

    is DfuException.InvalidPackage,
    is DfuException.BootloaderNotLegacy,
    ->
        FirmwareUpdateState.Error(
            UiText.Resource(Res.string.firmware_update_ota_failed, message.orEmpty()),
            nothingWritten = true,
        )

    is BootloaderSwapTimeout ->
        FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_bootloader_not_back))

    else -> FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_ota_failed, message.orEmpty()))
}

/**
 * Unbinds the mesh link and sends the buttonless DFU trigger, then gives the device time to reboot into its bootloader.
 * The trigger always uses [SecureDfuTransport]: it speaks both the Secure (FE59) and Legacy (1530) buttonless triggers.
 * A failed trigger is not fatal, since the device may already be in DFU mode.
 *
 * @return The pre-START budget, which starts once the device has been asked to leave its application.
 */
private suspend fun enterDfuMode(
    target: String,
    radioController: RadioController,
    bleScanner: BleScanner,
    bleConnectionFactory: BleConnectionFactory,
    dispatchers: CoroutineDispatchers,
    timings: FirmwareUpdateTimings,
    updateState: (FirmwareUpdateState) -> Unit,
): PreStartBudget {
    updateState(FirmwareUpdateState.Processing(ProgressState(UiText.Resource(Res.string.firmware_update_enabling_dfu))))
    radioController.setDeviceAddress("n")
    delay(timings.dfuSession.gattReleaseDelay)
    val triggerTransport = SecureDfuTransport(bleScanner, bleConnectionFactory, target, dispatchers.default, timings)
    try {
        triggerTransport.triggerButtonlessDfu().onFailure { e ->
            Logger.w(e) { "DFU: buttonless trigger failed; device may already be in DFU mode" }
        }
    } finally {
        withContext(NonCancellable) { triggerTransport.close() }
    }
    val preStart = PreStartBudget(timings.dfuSession.preStartBudget)
    delay(timings.dfuSession.rebootWait)
    return preStart
}

/** Unzips [artifact]; a size-limit or corrupt-archive failure surfaces as [DfuException.InvalidPackage]. */
private suspend fun FirmwareFileHandler.extractPackageEntries(artifact: FirmwareArtifact): Map<String, ByteArray> =
    try {
        extractZipEntries(artifact)
    } catch (e: CancellationException) {
        throw e
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        throw DfuException.InvalidPackage("Could not read the DFU zip: ${e.message}", e)
    }

private fun DfuUploadResult.throwOnFailure() {
    if (this is DfuUploadResult.Failure) throw error
}

/**
 * KMP [FirmwareUpdateHandler] for nRF52 devices.
 *
 * Despite its historical name, this handler now drives **both** Nordic Secure DFU (service `FE59`) and Nordic Legacy
 * DFU / Adafruit `BLEDfu` (service `1530`). After triggering the buttonless reboot it sniffs which DFU service the
 * bootloader exposes and dispatches to the matching [DfuUploadTransport] implementation.
 *
 * All platform I/O (zip extraction, file reading) is delegated to [FirmwareFileHandler].
 */
@Single
class SecureDfuHandler(
    private val firmwareRetriever: FirmwareRetriever,
    private val firmwareFileHandler: FirmwareFileHandler,
    private val radioController: RadioController,
    private val bleScanner: BleScanner,
    private val bleConnectionFactory: BleConnectionFactory,
    private val dispatchers: CoroutineDispatchers,
    private val timings: FirmwareUpdateTimings = FirmwareUpdateTimings(),
) : FirmwareUpdateHandler {
    private val sessionTimings = timings.dfuSession

    @Suppress("LongMethod")
    override suspend fun startUpdate(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        target: String,
        updateState: (FirmwareUpdateState) -> Unit,
        firmwareUri: CommonUri?,
    ): FirmwareArtifact? {
        var cleanupArtifact: FirmwareArtifact? = null
        return try {
            withContext(ioDispatcher) {
                // ── 1. Obtain the .zip file ──────────────────────────────────────
                cleanupArtifact = obtainZipFile(release, hardware, firmwareUri, updateState)
                val zipFile = cleanupArtifact ?: return@withContext null

                // ── 2. Extract .dat and .bin from zip ────────────────────────────
                updateState(
                    FirmwareUpdateState.Processing(
                        ProgressState(UiText.Resource(Res.string.firmware_update_starting_dfu)),
                    ),
                )
                val entries = firmwareFileHandler.extractPackageEntries(zipFile)
                val pkg = parseDfuZipEntries(entries)

                // ── 3. Disconnect mesh service, trigger buttonless DFU ───────────
                val preStart =
                    enterDfuMode(
                        target,
                        radioController,
                        bleScanner,
                        bleConnectionFactory,
                        dispatchers,
                        timings,
                        updateState,
                    )

                // ── 4. Service detection: which DFU service does the bootloader advertise? ─
                val detection = detectBootloaderProtocol(target, updateState)
                Logger.i { "DFU: Bootloader detection = $detection" }

                // NOTE: do NOT drop the bond for a same-address Legacy bootloader. When Meshtastic triggers
                // buttonless DFU it hands the app's bond keys to the bootloader (peer_data), and the Adafruit
                // bootloader then advertises the DFU service on the SAME address using whitelist filtering
                // (BLE_GAP_ADV_FP_FILTER_BOTH) keyed to the bonded peer. Removing the bond strips the phone's
                // identity so it no longer matches the whitelist — the phone then can't connect at all. The
                // shared LTK also lets the DFU link encrypt cleanly (verified on-air: AES-128, keySize 16), so the
                // bond must be KEPT, mirroring Nordic's DfuServiceInitiator.setKeepBond(true)/setRestoreBond(true).
                // This applies to BOTH protocols and to the fallback path — the bond is never removed or refreshed
                // anywhere in this handler.

                // Legacy DFU has no resume, so a confirmed Legacy session is retried whole (fresh transport +
                // reconnect + re-handshake), mirroring Nordic's DFU library ("the Legacy DFU will start again"). A
                // stock bootloader that leaves the first session's control-point handshake unanswered often responds
                // after a clean reconnect. Secure DFU resumes in place, so it runs a single session.
                // DfuFallbackCoordinator resolves the detection into an ordered protocol list; whether the alternate
                // is tried depends on detection-specific engagement rules (shouldTryAlternateAfterFailure).
                DfuFallbackCoordinator(detection, sessionTimings).execute { protocol, budget ->
                    runDfuUploadWithRetry(protocol, target, pkg, budget, preStart, updateState)
                }
                zipFile
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "DFU: update failed" }
            updateState(e.toErrorState())
            cleanupArtifact
        }
    }

    /**
     * Installs [asset]'s SoftDevice and bootloader over Legacy DFU, waits out the bootloader's own swap, then
     * reinstalls [release]'s application, which staging the new images erased. Both packages are downloaded and checked
     * before the device leaves its application, and nothing is written unless the bootloader's DIS reports the board
     * and SoftDevice [asset] was built for.
     */
    @Suppress("LongMethod", "CyclomaticComplexMethod", "ThrowsCount")
    suspend fun upgradeBootloader(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        target: String,
        asset: BootloaderDfuZip,
        updateState: (FirmwareUpdateState) -> Unit,
    ): FirmwareArtifact? {
        var appZip: FirmwareArtifact? = null
        var bootloaderZip: FirmwareArtifact? = null
        return try {
            withContext(ioDispatcher) {
                appZip = obtainZipFile(release, hardware, null, updateState)
                val appArtifact = appZip ?: return@withContext null
                val appPkg = parseDfuZipEntries(firmwareFileHandler.extractPackageEntries(appArtifact))

                bootloaderZip =
                    downloadWithProgress(
                        updateState,
                        UiText.Resource(Res.string.firmware_update_bootloader_downloading),
                    ) { onProgress ->
                        firmwareRetriever.retrieveBootloaderDfuZip(asset, onProgress)
                    }
                val bootloaderArtifact =
                    bootloaderZip
                        ?: run {
                            updateState(
                                FirmwareUpdateState.Error(
                                    UiText.Resource(Res.string.firmware_update_bootloader_unverified, asset.fileName),
                                    nothingWritten = true,
                                ),
                            )
                            return@withContext appArtifact
                        }
                val bootloaderPkg =
                    parseBootloaderDfuZipEntries(firmwareFileHandler.extractPackageEntries(bootloaderArtifact))

                val preStart =
                    enterDfuMode(
                        target,
                        radioController,
                        bleScanner,
                        bleConnectionFactory,
                        dispatchers,
                        timings,
                        updateState,
                    )
                if (detectBootloaderProtocol(target, updateState) == BootloaderDetection.SecureObserved) {
                    // Nothing was written; reset it back to its application instead of leaving it in DFU mode. If the
                    // reset could not be sent the board may still be in its bootloader, so the failure keeps its
                    // record.
                    if (!resetStaleBootloader(DfuProtocolKind.SECURE, target, preStart)) {
                        throw DfuException.TransferFailed(
                            "Bootloader speaks Secure DFU and could not be reset back to its application",
                        )
                    }
                    throw DfuException.BootloaderNotLegacy()
                }
                val budget =
                    DfuAttemptBudget(sessionTimings.legacySessionAttempts, sessionTimings.legacySessionAttempts)
                runDfuUploadWithRetry(
                    protocol = DfuProtocolKind.LEGACY,
                    target = target,
                    pkg = bootloaderPkg,
                    budget = budget,
                    preStart = preStart,
                    updateState = updateState,
                    session =
                    UploadSessionOptions(
                        beforeUpload = { transport ->
                            requireBootloaderMatches(readIdentity(transport), asset)
                        },
                        reportSuccess = false,
                        uploadMessage = UiText.Resource(Res.string.firmware_update_bootloader_uploading),
                    ),
                )
                    .throwOnFailure()

                updateState(
                    FirmwareUpdateState.Processing(
                        ProgressState(UiText.Resource(Res.string.firmware_update_bootloader_installing)),
                    ),
                )
                if (!awaitBootloaderAfterSwap(target)) throw BootloaderSwapTimeout()

                var after: BootloaderIdentity? = null
                var lowSpeed = false
                runDfuUploadWithRetry(
                    protocol = DfuProtocolKind.LEGACY,
                    target = target,
                    pkg = appPkg,
                    budget = budget,
                    preStart = PreStartBudget(sessionTimings.preStartBudget),
                    updateState = updateState,
                    session =
                    UploadSessionOptions(
                        beforeUpload = { transport ->
                            after = readIdentity(transport)
                            lowSpeed = transport.isLowSpeedTransfer
                        },
                        reportSuccess = false,
                        uploadMessage = UiText.Resource(Res.string.firmware_update_uploading_after_bootloader),
                    ),
                )
                    .throwOnFailure()

                val installed = after?.version
                Logger.i { "Bootloader DFU: after upgrade the bootloader reports ${after?.firmwareRevision}" }
                if (installed != null && installed.toString() != asset.version) {
                    updateState(
                        FirmwareUpdateState.Error(
                            UiText.Resource(
                                Res.string.firmware_update_bootloader_not_upgraded,
                                installed.toString(),
                                asset.version,
                            ),
                        ),
                    )
                } else {
                    updateState(FirmwareUpdateState.Success(wasLowSpeedTransfer = lowSpeed))
                }
                appArtifact
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "Bootloader DFU: failed" }
            updateState(e.toErrorState())
            appZip
        } finally {
            bootloaderZip?.let { withContext(NonCancellable) { firmwareFileHandler.deleteFile(it) } }
        }
    }

    /**
     * Scans for the Legacy DFU service at [target] or MAC+1 until the bootloader re-advertises after activating a new
     * SoftDevice and bootloader. It copies both images into place before it advertises again, which takes minutes.
     */
    private suspend fun awaitBootloaderAfterSwap(target: String): Boolean {
        val targetAddresses = setOf(target, calculateMacPlusOne(target))
        val deadline = TimeSource.Monotonic.markNow() + sessionTimings.bootloaderSwapTimeout
        delay(sessionTimings.bootloaderSwapFirstScanDelay)
        while (deadline.hasNotPassedNow()) {
            val hit =
                scanForBleDeviceTolerant(
                    tag = "Bootloader DFU swap",
                    serviceUuid = LegacyDfuUuids.SERVICE,
                    predicate = { it.address in targetAddresses },
                )
            if (hit != null) return true
        }
        return false
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    /**
     * Detect which DFU service the bootloader advertises by scanning first for the Legacy (`1530`) service UUID. If
     * Legacy is observed, return immediately; otherwise scan for the Secure (`FE59`) service UUID. The scans run
     * sequentially because BLE scan is a shared OS resource and parallel scans are unreliable across Android versions.
     *
     * Returns a [BootloaderDetection] that keeps the inconclusive case (`Unknown`) *representable* instead of silently
     * coercing a missed Legacy scan into a Secure-DFU verdict. The fallback coordinator resolves a detection into an
     * ordered list of protocols to attempt, so a `Unknown` result no longer locks the handler into a single transport —
     * both protocols are tried (Legacy first) before the update is declared failed. `Unknown` means neither service was
     * observed in the detection windows.
     */
    private suspend fun detectBootloaderProtocol(
        target: String,
        updateState: (FirmwareUpdateState) -> Unit,
    ): BootloaderDetection {
        updateState(
            FirmwareUpdateState.Processing(ProgressState(UiText.Resource(Res.string.firmware_update_waiting_reboot))),
        )
        val macPlusOne = calculateMacPlusOne(target)
        val targetAddresses = setOf(target, macPlusOne)
        Logger.i { "DFU: detect — predicate matches original MAC and MAC+1" }

        Logger.i { "DFU: detect — scanning for Legacy DFU service (${LegacyDfuUuids.SERVICE})" }
        val legacyHit =
            scanForBleDeviceTolerant(
                tag = "DFU detect (legacy)",
                serviceUuid = LegacyDfuUuids.SERVICE,
                predicate = { it.address in targetAddresses },
            )

        if (legacyHit != null) {
            Logger.i {
                "DFU: detect — Legacy service observed; skipping Secure DFU scan (Legacy wins per orderedProtocols)"
            }
            return BootloaderDetection.LegacyObserved
        }

        Logger.i { "DFU: detect — scanning for Secure DFU service (${SecureDfuUuids.SERVICE})" }
        val secureHit =
            scanForBleDeviceTolerant(
                tag = "DFU detect (secure)",
                serviceUuid = SecureDfuUuids.SERVICE,
                predicate = { it.address in targetAddresses },
            )

        val detection = if (secureHit != null) BootloaderDetection.SecureObserved else BootloaderDetection.Unknown
        Logger.i { "DFU: detect — secureHit=${secureHit != null}, result=$detection" }
        return detection
    }

    /**
     * [scanForBleDevice] with `retryCount = 1`, `timeout = detectScanTimeout` — detection's fixed shape — but tolerant
     * of Android's BLE scan-start quota: with no internal retry budget of its own, a throttled scan here would
     * otherwise propagate straight out of [detectBootloaderProtocol] and abort the whole DFU attempt before a single
     * reconnect attempt ran. Waits the reported cooldown (or the same detect timeout, if the failure carried none) and
     * tries once more; if that also can't start a scan, returns null so detection degrades to
     * [BootloaderDetection.Unknown] rather than crashing — the fallback coordinator still tries both protocols from
     * there, now via [retryWithDelay]'s own scan-start-aware backoff.
     */
    private suspend fun scanForBleDeviceTolerant(
        tag: String,
        serviceUuid: Uuid,
        predicate: (BleDevice) -> Boolean,
    ): BleDevice? {
        repeat(2) { pass ->
            try {
                return scanForBleDevice(
                    scanner = bleScanner,
                    tag = tag,
                    serviceUuid = serviceUuid,
                    timings =
                    BleScanTimings(
                        retryCount = 1,
                        retryDelay = Duration.ZERO,
                        timeout = sessionTimings.detectScanTimeout,
                    ),
                    predicate = predicate,
                )
            } catch (e: BleScanStartException) {
                Logger.w(e) { "$tag: scan could not start (${e.reason}), pass ${pass + 1}/2" }
                if (pass == 0) delay(e.retryAfter ?: sessionTimings.detectScanTimeout)
            }
        }
        return null
    }

    /**
     * Run the connect + init + firmware upload, retrying within the [DfuFallbackCoordinator] budget. Delegates the
     * bounded retry logic to [runDfuRetryLoop] (testable without bringing up the full BLE stack); the lambdas here
     * supply the real [runUploadSession] and [resetStaleBootloader] implementations.
     */
    @Suppress("LongParameterList")
    private suspend fun runDfuUploadWithRetry(
        protocol: DfuProtocolKind,
        target: String,
        pkg: DfuZipPackage,
        budget: DfuAttemptBudget,
        preStart: PreStartBudget,
        updateState: (FirmwareUpdateState) -> Unit,
        session: UploadSessionOptions = UploadSessionOptions(),
    ): DfuUploadResult = runDfuRetryLoop(
        protocol = protocol,
        budget = budget,
        maxStaleResets = sessionTimings.maxLegacyStaleResets,
        runUploadSession = { profile ->
            runUploadSession(protocol, target, pkg, profile, preStart, updateState, session)
        },
        resetStaleBootloader = { resetStaleBootloader(protocol, target, preStart) },
        interAttemptDelay = { delay(sessionTimings.sessionRetryDelay) },
        onRetryScheduled = { next, total ->
            updateState(
                FirmwareUpdateState.Processing(
                    ProgressState(UiText.Resource(Res.string.firmware_update_retrying_upload, next, total)),
                ),
            )
        },
    )

    private fun createTransport(
        protocol: DfuProtocolKind,
        target: String,
        legacyProfile: LegacyDfuStreamProfile = LegacyDfuStreamProfile.NORMAL,
        image: DfuImage = DfuImage.Application,
    ): DfuUploadTransport = when (protocol) {
        // Legacy transport receives the selected stream profile; default NORMAL keeps prior behavior for any caller
        // that does not pass an explicit profile (e.g. reset-prime, which is a control-point operation only).
        DfuProtocolKind.LEGACY ->
            LegacyDfuTransport(
                bleScanner,
                bleConnectionFactory,
                target,
                dispatchers.default,
                legacyProfile,
                image,
                timings,
            )

        DfuProtocolKind.SECURE ->
            SecureDfuTransport(bleScanner, bleConnectionFactory, target, dispatchers.default, timings)
    }

    /**
     * Reboot a bootloader wedged in a stale DFU session. Connects a fresh transport (which is responsive before any
     * START) and issues RESET (0x06) via the bounded [DfuUploadTransport.abort], then closes the connection and waits
     * for the configured [DfuSessionTimings.resetPrimeRebootWait] reboot/re-advertisement interval. Operational
     * [Exception]s during abort are best-effort (swallowed by [DfuUploadTransport.abort]); structured-concurrency
     * cancellation and [Error] subtypes propagate per the abort contract.
     */
    private suspend fun resetStaleBootloader(
        protocol: DfuProtocolKind,
        target: String,
        preStart: PreStartBudget,
    ): Boolean {
        var resetSent = false
        Logger.i { "DFU: reset-priming stale bootloader before retry" }
        val transport = createTransport(protocol, target)
        try {
            preStart.bounded {
                transport
                    .connectToDfuMode()
                    .onSuccess {
                        // Only a Secure transport reports whether the RESET write completed; other callers ignore it.
                        resetSent =
                            (transport as? SecureDfuTransport)?.sendAbort()
                                ?: run {
                                    transport.abort()
                                    true
                                }
                        Logger.i { "DFU: reset-prime RESET attempted; disconnecting and waiting for re-advertisement" }
                    }
                    .onFailure { Logger.w(it) { "DFU: reset-prime connect failed: ${it.message}" } }
            }
        } finally {
            withContext(NonCancellable) { transport.close() }
        }
        delay(sessionTimings.resetPrimeRebootWait)
        return resetSent
    }

    /** A single connect + init-packet + firmware-upload session over a fresh transport; always cleans up. */
    @Suppress("LongParameterList", "CyclomaticComplexMethod", "ThrowsCount")
    private suspend fun runUploadSession(
        protocol: DfuProtocolKind,
        target: String,
        pkg: DfuZipPackage,
        legacyProfile: LegacyDfuStreamProfile,
        preStart: PreStartBudget,
        updateState: (FirmwareUpdateState) -> Unit,
        session: UploadSessionOptions = UploadSessionOptions(),
    ): DfuUploadResult {
        val transport: DfuUploadTransport = createTransport(protocol, target, legacyProfile, pkg.image)
        var completed = false
        var protocolEngaged = false
        var sessionFailure: Throwable? = null
        try {
            preStart.bounded { connectWithRetry(transport, protocol, updateState) }
            protocolEngaged = true
            session.beforeUpload?.let { check -> preStart.bounded { check(transport) } }

            updateState(
                FirmwareUpdateState.Processing(ProgressState(UiText.Resource(Res.string.firmware_update_starting_dfu))),
            )
            Logger.i {
                "DFU: Sending init packet (${pkg.initPacket.size} bytes) and firmware " +
                    "(${pkg.firmware.size} bytes) via $protocol"
            }
            transport.transferInitPacket(pkg.initPacket).getOrThrow()

            val uploadMsg = session.uploadMessage ?: UiText.Resource(Res.string.firmware_update_uploading)
            val slowHint =
                if (transport.isLowSpeedTransfer) {
                    UiText.Resource(Res.string.firmware_update_slow_bootloader_hint)
                } else {
                    null
                }
            updateState(FirmwareUpdateState.Updating(ProgressState(uploadMsg, 0f, hint = slowHint)))

            val firmwareSize = pkg.firmware.size
            val throughputTracker = ThroughputTracker()
            transport
                .transferFirmware(
                    pkg.firmware,
                    onPhase = { phase ->
                        if (phase != DfuUploadPhase.PREPARING) preStart.markStarted()
                        updateState(dfuUploadPhaseState(phase, uploadMsg, slowHint))
                    },
                ) { progress ->
                    // Secure DFU reports no phases; its first progress callback comes after the bootloader accepted
                    // the start.
                    preStart.markStarted()
                    val bytesSent = (progress * firmwareSize).toLong()
                    throughputTracker.record(bytesSent)
                    val details = formatTransferProgress(progress, firmwareSize, throughputTracker.bytesPerSecond())
                    updateState(
                        FirmwareUpdateState.Updating(ProgressState(uploadMsg, progress, details, hint = slowHint)),
                    )
                }
                .getOrThrow()

            updateState(
                FirmwareUpdateState.Processing(ProgressState(UiText.Resource(Res.string.firmware_update_validating))),
            )

            completed = true
            if (session.reportSuccess) {
                updateState(FirmwareUpdateState.Success(wasLowSpeedTransfer = transport.isLowSpeedTransfer))
            }
            return DfuUploadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: DfuException.BootloaderMismatch) {
            // Nothing was written; cleanup's RESET returns the board to its application. A retry would read the same.
            sessionFailure = e
            throw e
        } catch (e: DfuException.StartTimedOut) {
            // Ends the whole run, not just this session: no retry or alternate protocol can reach the board now.
            sessionFailure = e
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            sessionFailure = e
            return DfuUploadResult.Failure(e, protocolEngaged)
        } finally {
            cleanupDfuSessionTransport(transport, completed, sessionFailure)
        }
    }

    private suspend fun connectWithRetry(
        transport: DfuUploadTransport,
        protocol: DfuProtocolKind,
        updateState: (FirmwareUpdateState) -> Unit,
    ) {
        val serviceUuid = protocol.serviceUuid()
        val attempts = sessionTimings.connectAttempts
        retryWithDelay(
            attempts = attempts,
            retryDelayMillis = sessionTimings.connectRetryDelay.inWholeMilliseconds,
            onAttempt = { attempt ->
                updateState(
                    FirmwareUpdateState.Processing(
                        ProgressState(
                            UiText.Resource(
                                Res.string.firmware_update_connecting_attempt,
                                attempt,
                                attempts,
                            ),
                        ),
                    ),
                )
            },
            block = { attempt ->
                Logger.i {
                    "DFU: Connect attempt $attempt/$attempts via $protocol (scan service=$serviceUuid)"
                }
                transport.connectToDfuMode().onFailure {
                    Logger.w(it) {
                        "DFU: Connect attempt $attempt/$attempts via $protocol failed: ${it.message}"
                    }
                }
            },
        )
            .getOrElse {
                throw DfuException.ConnectionFailed(
                    "Failed to connect to DFU device via $protocol after $attempts attempts",
                    it,
                )
            }
    }

    private suspend fun obtainZipFile(
        release: FirmwareRelease,
        hardware: DeviceHardware,
        firmwareUri: CommonUri?,
        updateState: (FirmwareUpdateState) -> Unit,
    ): FirmwareArtifact? {
        if (firmwareUri != null) {
            return FirmwareArtifact(uri = firmwareUri, fileName = firmwareUri.pathSegments.lastOrNull())
        }

        val path =
            downloadWithProgress(updateState) { onProgress ->
                firmwareRetriever.retrieveOtaFirmware(release, hardware, onProgress)
            }

        if (path == null) {
            updateState(
                FirmwareUpdateState.Error(
                    UiText.Resource(Res.string.firmware_update_not_found_in_release, hardware.displayName),
                    nothingWritten = true,
                ),
            )
        }
        return path
    }
}
