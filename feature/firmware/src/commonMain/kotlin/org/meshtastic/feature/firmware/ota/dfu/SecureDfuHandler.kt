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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.ble.BleConnectionFactory
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.firmware.BootloaderDfuZip
import org.meshtastic.feature.firmware.di.FirmwareEngineLog
import org.meshtastic.feature.firmware.ota.BleScanTimings
import org.meshtastic.feature.firmware.ota.DfuSessionTimings
import org.meshtastic.feature.firmware.ota.FirmwareUpdateTimings
import org.meshtastic.feature.firmware.ota.MeshLink
import org.meshtastic.feature.firmware.ota.UpdateEvent
import org.meshtastic.feature.firmware.ota.UpdateFailure
import org.meshtastic.feature.firmware.ota.UploadImage
import org.meshtastic.feature.firmware.ota.calculateMacPlusOne
import org.meshtastic.feature.firmware.ota.e
import org.meshtastic.feature.firmware.ota.i
import org.meshtastic.feature.firmware.ota.retryWithDelay
import org.meshtastic.feature.firmware.ota.scanForBleDevice
import org.meshtastic.feature.firmware.ota.toFailedEvent
import org.meshtastic.feature.firmware.ota.w
import org.meshtastic.feature.firmware.parsePlainBootloaderVersion
import org.meshtastic.feature.firmware.wireValue
import org.meshtastic.sdk.LogSink
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

private const val TAG = "SecureDfuHandler"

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
    private val log: LogSink,
    private val timings: DfuSessionTimings = DfuSessionTimings(),
) {

    suspend fun execute(uploadWithRetry: suspend (DfuProtocolKind, DfuAttemptBudget) -> DfuUploadResult) {
        val orderedProtocols = detection.orderedProtocols()
        log.i(TAG) { "DFU: detection=$detection → protocols=$orderedProtocols" }

        var primaryError: Throwable? = null
        for ((index, protocol) in orderedProtocols.withIndex()) {
            val isPrimary = index == 0
            val hasAlternateProtocol = index < orderedProtocols.lastIndex
            val budget = budgetFor(protocol, isPrimary)
            if (isPrimary) {
                log.i(TAG) {
                    "DFU: primary protocol=$protocol " +
                        "(upload attempts pre=${budget.preEngagementAttempts}, engaged=${budget.engagedAttempts})"
                }
            } else {
                log.w(TAG) { "DFU: trying alternate protocol=$protocol (detection=$detection, budget=$budget)" }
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
                    log.w(TAG) {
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
 * The event for a [DfuUploadPhase] reported by the transport during the firmware transfer. PREPARING is a silent wait
 * the user would otherwise read as a hang, so it is its own phase rather than an "Uploading 0%" that never moves.
 */
internal fun dfuUploadPhaseEvent(phase: DfuUploadPhase, image: UploadImage, lowSpeed: Boolean): UpdateEvent =
    when (phase) {
        DfuUploadPhase.PREPARING -> UpdateEvent.PreparingFlash

        DfuUploadPhase.STARTED,
        DfuUploadPhase.STREAMING,
        -> UpdateEvent.Streaming(image, lowSpeed)
    }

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
 *
 * @return False only when an abort was sent and its write failed, so the device never got it.
 */
internal suspend fun cleanupDfuSessionTransport(
    transport: DfuUploadTransport,
    completed: Boolean,
    sessionFailure: Throwable?,
): Boolean = withContext(NonCancellable) {
    val skipAbort =
        sessionFailure is LegacyDfuException.StaleSessionReset ||
            sessionFailure is LegacyDfuException.MidStreamDisconnect
    try {
        completed || skipAbort || transport.abort()
    } finally {
        transport.close()
    }
}

/**
 * Per-run hooks on [SecureDfuHandler]'s upload session.
 *
 * @property beforeUpload Runs on the connected transport before anything is written; throwing
 *   [DfuException.BootloaderRefused] ends the run instead of retrying it.
 * @property reportSuccess False when the caller has more to do after this upload and reports the outcome itself.
 */
internal data class UploadSessionOptions(
    val beforeUpload: (suspend (DfuUploadTransport) -> Unit)? = null,
    val reportSuccess: Boolean = true,
    val image: UploadImage = UploadImage.Application,
)

/**
 * Other boards' `BLEDIS_MODEL`s a package also takes, keyed by its own: a board that ships with another board's
 * bootloader on the same module and SoftDevice. A WisMesh Tag comes with the RAK4631 bootloader, and only its
 * `rak_wismeshtag` firmware says it is a Tag; a SenseCAP Solar Node P1 comes with Seeed's XIAO nRF52840 bootloader.
 */
internal val STOCK_BOOTLOADER_MODELS: Map<String, Set<String>> =
    mapOf(
        "WisMesh Tag" to setOf("WisBlock RAK4631"),
        "SenseCAP Solar Node P1" to setOf("XIAO nRF52840"),
    )

/**
 * Refuses [asset] unless the bootloader's DIS names the board's `BLEDIS_MODEL` (or the stock bootloader that board
 * ships with) and the SoftDevice the package carries. A missing field refuses too: an app linked for the other
 * SoftDevice does not boot, and a bootloader for other hardware is recoverable only over SWD.
 */
internal fun requireBootloaderMatches(identity: BootloaderIdentity, asset: BootloaderDfuZip) {
    val expectedSoftDevice = asset.softDevice.wireValue
    val acceptedModels = STOCK_BOOTLOADER_MODELS[asset.bleModel].orEmpty() + asset.bleModel
    if (identity.model !in acceptedModels || identity.softDevice != expectedSoftDevice) {
        throw DfuException.BootloaderMismatch(identity, asset.bleModel, expectedSoftDevice)
    }
}

/**
 * Refuses [asset] when the bootloader already runs its own build at the package's version or newer. Another board's
 * stock build is never current, whatever its version.
 */
internal fun requireBootloaderOutdated(identity: BootloaderIdentity, asset: BootloaderDfuZip) {
    val installed = identity.version ?: return
    val packaged = parsePlainBootloaderVersion(asset.version) ?: return
    if (identity.model == asset.bleModel && installed >= packaged) {
        throw DfuException.BootloaderAlreadyCurrent(installed.toString())
    }
}

/**
 * Why the bootloader [reported] after the swap does not count as [asset] installed, or null when it reports the
 * package's own build at the package's version.
 */
internal fun postSwapFailure(reported: BootloaderIdentity?, asset: BootloaderDfuZip): UpdateFailure? {
    val version = reported?.version
    val model = reported?.model
    return when {
        version == null || model == null -> UpdateFailure.BootloaderUnverified
        model != asset.bleModel -> UpdateFailure.BootloaderNotUpgraded("$model $version", asset.version)
        version.toString() != asset.version -> UpdateFailure.BootloaderNotUpgraded(version.toString(), asset.version)
        else -> null
    }
}

private suspend fun readIdentity(transport: DfuUploadTransport): BootloaderIdentity =
    (transport as? LegacyDfuTransport)?.readBootloaderIdentity() ?: BootloaderIdentity(null, null)

/**
 * Unbinds the mesh link and sends the buttonless DFU trigger, then gives the device time to reboot into its bootloader.
 * The trigger always uses [SecureDfuTransport]: it speaks both the Secure (FE59) and Legacy (1530) buttonless triggers.
 * A failed trigger is not fatal, since the device may already be in DFU mode. The caller waits out the reboot.
 *
 * @return The pre-START budget, which starts once the device has been asked to leave its application.
 */
private suspend fun enterDfuMode(
    log: LogSink,
    target: String,
    meshLink: MeshLink,
    bleScanner: BleScanner,
    bleConnectionFactory: BleConnectionFactory,
    dispatchers: CoroutineDispatchers,
    timings: FirmwareUpdateTimings,
    run: DfuRun,
    onEvent: (UpdateEvent) -> Unit,
): PreStartBudget {
    onEvent(UpdateEvent.EnablingDfu)
    meshLink.release()
    delay(timings.dfuSession.gattReleaseDelay)
    val triggerTransport =
        SecureDfuTransport(bleScanner, bleConnectionFactory, target, dispatchers.default, log, timings)
    try {
        triggerTransport
            .triggerButtonlessDfu()
            .onSuccess { run.triggerAccepted = true }
            .onFailure { e -> log.w(TAG, e) { "DFU: buttonless trigger failed; device may already be in DFU mode" } }
    } finally {
        withContext(NonCancellable) { triggerTransport.close() }
    }
    return PreStartBudget(timings.dfuSession.preStartBudget)
}

/** What one [SecureDfuHandler.update] run has done so far, for what a cancel or a failure owes the device. */
private class DfuRun {
    /** The buttonless trigger went out, so the device may be in its bootloader from here on. */
    var triggered = false

    var detection: BootloaderDetection? = null

    /** An upload session connected; from then on its own cleanup sends the RESET. */
    var bootloaderConnected = false

    /** A firmware transfer began, so the device may be left without an application. */
    var writeStarted = false

    /**
     * The trigger reached the running firmware: it connected and nothing failed. A write that never ACKs counts, since
     * a radio that reboots never sends the ACK, so a stale bond that blocked the write looks the same.
     */
    var triggerAccepted = false

    /** A session's connect failed for a reason other than finding no bootloader, such as a refused connection. */
    var connectFailedOtherwise = false

    /** A session's scan found the bootloader, even if the start budget then cut its connect short. */
    var sessionFoundBootloader = false

    /** Took the trigger, but no bootloader was seen in detection or by any session. */
    val neverInUpdateMode: Boolean
        get() =
            triggerAccepted &&
                detection == BootloaderDetection.Unknown &&
                !bootloaderConnected &&
                !connectFailedOtherwise &&
                !sessionFoundBootloader
}

/** Connects [transport] and sends RESET, then closes it; false when it did not connect or the RESET write failed. */
private suspend fun sendBootloaderReset(
    log: LogSink,
    transport: DfuUploadTransport,
    protocol: DfuProtocolKind,
): Boolean {
    try {
        return transport
            .connectToDfuMode()
            .onFailure { log.w(TAG, it) { "DFU: reset connect via $protocol failed: ${it.message}" } }
            .map { transport.abort() }
            .getOrDefault(false)
            .also { log.i(TAG) { "DFU: RESET via $protocol sent=$it; disconnecting" } }
    } finally {
        withContext(NonCancellable) { transport.close() }
    }
}

/**
 * Resets a bootloader no session has connected to, giving each protocol [timeout]. Legacy is tried first unless
 * detection saw Secure, then Secure unless detection saw Legacy.
 */
private suspend fun returnToApplication(
    log: LogSink,
    detection: BootloaderDetection?,
    timeout: Duration,
    reset: suspend (DfuProtocolKind) -> Boolean,
) {
    val protocols =
        when (detection) {
            BootloaderDetection.LegacyObserved -> listOf(DfuProtocolKind.LEGACY)

            BootloaderDetection.SecureObserved -> listOf(DfuProtocolKind.SECURE)

            BootloaderDetection.Unknown,
            null,
            -> listOf(DfuProtocolKind.LEGACY, DfuProtocolKind.SECURE)
        }
    log.i(TAG) { "DFU: cancelled before a session connected; resetting the bootloader via $protocols" }
    val resetVia = protocols.firstOrNull { withTimeoutOrNull(timeout) { reset(it) } == true }
    log.i(TAG) { "DFU: cancel reset ${resetVia?.let { "sent via $it" } ?: "not sent"}" }
}

private fun DfuUploadResult.throwOnFailure() {
    if (this is DfuUploadResult.Failure) throw error
}

/**
 * Updates nRF52 devices over BLE from a package the caller has already obtained.
 *
 * Despite its historical name, this handler now drives **both** Nordic Secure DFU (service `FE59`) and Nordic Legacy
 * DFU / Adafruit `BLEDfu` (service `1530`). After triggering the buttonless reboot it sniffs which DFU service the
 * bootloader exposes and dispatches to the matching [DfuUploadTransport] implementation.
 */
@SingleIn(AppScope::class)
@Inject
class SecureDfuHandler(
    private val meshLink: MeshLink,
    private val bleScanner: BleScanner,
    private val bleConnectionFactory: BleConnectionFactory,
    private val dispatchers: CoroutineDispatchers,
    @FirmwareEngineLog private val log: LogSink,
    private val timings: FirmwareUpdateTimings = FirmwareUpdateTimings(),
) {
    private val sessionTimings = timings.dfuSession

    /** Installs [job] on the radio at [target]. */
    internal suspend fun update(job: DfuJob, target: String, onEvent: (UpdateEvent) -> Unit) {
        val run = DfuRun()
        try {
            withContext(ioDispatcher) {
                val preStart =
                    enterDfuMode(
                        log,
                        target,
                        meshLink,
                        bleScanner,
                        bleConnectionFactory,
                        dispatchers,
                        timings,
                        run,
                        onEvent,
                    )
                run.triggered = true
                delay(sessionTimings.rebootWait)
                val detection = detectBootloaderProtocol(target, onEvent)
                run.detection = detection
                when (job) {
                    is DfuJob.Application -> runApplication(detection, job.pkg, target, preStart, run, onEvent)
                    is DfuJob.BootloaderUpgrade -> runBootloaderUpgrade(detection, job, target, preStart, run, onEvent)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            log.e(TAG, e) { if (job is DfuJob.BootloaderUpgrade) "Bootloader DFU: failed" else "DFU: update failed" }
            val notInUpdateMode = job is DfuJob.Application && run.neverInUpdateMode
            onEvent(e.toFailedEvent(writeStarted = run.writeStarted).copy(notInUpdateMode = notInUpdateMode))
        } finally {
            // Before a session connects there is no cleanup to send the RESET, so a cancel would leave the device
            // waiting out its bootloader's own timeout.
            if (!currentCoroutineContext().isActive && run.triggered && !run.bootloaderConnected) {
                withContext(NonCancellable) {
                    returnToApplication(log, run.detection, sessionTimings.cancelResetTimeout) {
                        sendBootloaderReset(log, createTransport(it, target), it)
                    }
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private suspend fun runApplication(
        detection: BootloaderDetection,
        pkg: DfuZipPackage,
        target: String,
        preStart: PreStartBudget,
        run: DfuRun,
        onEvent: (UpdateEvent) -> Unit,
    ) {
        log.i(TAG) { "DFU: Bootloader detection = $detection" }

        // The bond is never removed here. Released bootloaders read the firmware's peer data at offsets that do not
        // match how the firmware writes it, so its check fails and they advertise openly at address+1
        // (meshtastic/nRF52_Bootloader#115). Nothing in this handler depends on the bond, and both addresses are
        // matched so a bootloader that does take it and advertises on the same address is still found.

        // Legacy DFU has no resume, so a confirmed Legacy session is retried whole (fresh transport +
        // reconnect + re-handshake), mirroring Nordic's DFU library ("the Legacy DFU will start again"). A
        // stock bootloader that leaves the first session's control-point handshake unanswered often responds
        // after a clean reconnect. Secure DFU resumes in place, so it runs a single session.
        // DfuFallbackCoordinator resolves the detection into an ordered protocol list; whether the alternate
        // is tried depends on detection-specific engagement rules (shouldTryAlternateAfterFailure).
        DfuFallbackCoordinator(detection, log, sessionTimings).execute { protocol, budget ->
            runDfuUploadWithRetry(protocol, target, pkg, budget, preStart, run, onEvent)
        }
    }

    /**
     * Installs [job]'s bootloader package over Legacy DFU, waits out the bootloader's own swap, then reinstalls the
     * application, which staging the new images erased. Nothing is written unless the bootloader's DIS reports the
     * board and SoftDevice the package was built for.
     */
    @Suppress("LongMethod", "ThrowsCount", "LongParameterList")
    private suspend fun runBootloaderUpgrade(
        detection: BootloaderDetection,
        job: DfuJob.BootloaderUpgrade,
        target: String,
        preStart: PreStartBudget,
        run: DfuRun,
        onEvent: (UpdateEvent) -> Unit,
    ) {
        if (detection == BootloaderDetection.SecureObserved) {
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
        val budget = DfuAttemptBudget(sessionTimings.legacySessionAttempts, sessionTimings.legacySessionAttempts)
        runDfuUploadWithRetry(
            protocol = DfuProtocolKind.LEGACY,
            target = target,
            pkg = job.images.bootloader,
            budget = budget,
            preStart = preStart,
            run = run,
            onEvent = onEvent,
            session =
            UploadSessionOptions(
                beforeUpload = { transport ->
                    val identity = readIdentity(transport)
                    requireBootloaderMatches(identity, job.asset)
                    requireBootloaderOutdated(identity, job.asset)
                },
                reportSuccess = false,
                image = UploadImage.Bootloader,
            ),
        )
            .throwOnFailure()

        onEvent(UpdateEvent.BootloaderInstalling)
        if (!awaitBootloaderAfterSwap(target)) throw DfuException.BootloaderSwapTimeout()

        var after: BootloaderIdentity? = null
        var lowSpeed = false
        runDfuUploadWithRetry(
            protocol = DfuProtocolKind.LEGACY,
            target = target,
            pkg = job.images.application,
            budget = budget,
            preStart = PreStartBudget(sessionTimings.preStartBudget),
            run = run,
            onEvent = onEvent,
            session =
            UploadSessionOptions(
                beforeUpload = { transport ->
                    after = readIdentity(transport)
                    lowSpeed = transport.isLowSpeedTransfer
                },
                reportSuccess = false,
                image = UploadImage.ApplicationAfterBootloader,
            ),
        )
            .throwOnFailure()

        val reported = after
        log.i(TAG) { "Bootloader DFU: after upgrade the bootloader reports $reported" }
        val failure = postSwapFailure(reported, job.asset)
        if (failure == null) {
            onEvent(UpdateEvent.Completed(lowSpeed))
        } else {
            onEvent(UpdateEvent.Failed(failure, writeStarted = true, firmwareReinstalled = true))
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
    private suspend fun detectBootloaderProtocol(target: String, onEvent: (UpdateEvent) -> Unit): BootloaderDetection {
        onEvent(UpdateEvent.WaitingForReboot)
        val macPlusOne = calculateMacPlusOne(target)
        val targetAddresses = setOf(target, macPlusOne)
        log.i(TAG) { "DFU: detect — predicate matches original MAC and MAC+1" }

        log.i(TAG) { "DFU: detect — scanning for Legacy DFU service (${LegacyDfuUuids.SERVICE})" }
        val legacyHit =
            scanForBleDeviceTolerant(
                tag = "DFU detect (legacy)",
                serviceUuid = LegacyDfuUuids.SERVICE,
                predicate = { it.address in targetAddresses },
            )

        if (legacyHit != null) {
            log.i(TAG) {
                "DFU: detect — Legacy service observed; skipping Secure DFU scan (Legacy wins per orderedProtocols)"
            }
            return BootloaderDetection.LegacyObserved
        }

        log.i(TAG) { "DFU: detect — scanning for Secure DFU service (${SecureDfuUuids.SERVICE})" }
        val secureHit =
            scanForBleDeviceTolerant(
                tag = "DFU detect (secure)",
                serviceUuid = SecureDfuUuids.SERVICE,
                predicate = { it.address in targetAddresses },
            )

        val detection = if (secureHit != null) BootloaderDetection.SecureObserved else BootloaderDetection.Unknown
        log.i(TAG) { "DFU: detect — secureHit=${secureHit != null}, result=$detection" }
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
                    log = log,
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
                log.w(TAG, e) { "$tag: scan could not start (${e.reason}), pass ${pass + 1}/2" }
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
        run: DfuRun,
        onEvent: (UpdateEvent) -> Unit,
        session: UploadSessionOptions = UploadSessionOptions(),
    ): DfuUploadResult = runDfuRetryLoop(
        log = log,
        protocol = protocol,
        budget = budget,
        maxStaleResets = sessionTimings.maxLegacyStaleResets,
        runUploadSession = { profile ->
            runUploadSession(protocol, target, pkg, profile, preStart, run, onEvent, session)
        },
        resetStaleBootloader = { resetStaleBootloader(protocol, target, preStart) },
        interAttemptDelay = { delay(sessionTimings.sessionRetryDelay) },
        onRetryScheduled = { next, total -> onEvent(UpdateEvent.RetryScheduled(next, total)) },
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
                log,
                timings,
            )

        DfuProtocolKind.SECURE ->
            SecureDfuTransport(bleScanner, bleConnectionFactory, target, dispatchers.default, log, timings)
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
        log.i(TAG) { "DFU: reset-priming stale bootloader before retry" }
        preStart.bounded { resetSent = sendBootloaderReset(log, createTransport(protocol, target), protocol) }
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
        run: DfuRun,
        onEvent: (UpdateEvent) -> Unit,
        session: UploadSessionOptions = UploadSessionOptions(),
    ): DfuUploadResult {
        val transport: DfuUploadTransport = createTransport(protocol, target, legacyProfile, pkg.image)
        var completed = false
        var protocolEngaged = false
        var sessionFailure: Throwable? = null
        var cleanedUp = false
        try {
            try {
                preStart.bounded { connectWithRetry(transport, protocol, run, onEvent) }
            } finally {
                if (transport.bootloaderFound) run.sessionFoundBootloader = true
            }
            protocolEngaged = true
            run.bootloaderConnected = true
            session.beforeUpload?.let { check -> preStart.bounded { check(transport) } }

            onEvent(UpdateEvent.StartingDfu)
            log.i(TAG) {
                "DFU: Sending init packet (${pkg.initPacket.size} bytes) and firmware " +
                    "(${pkg.firmware.size} bytes) via $protocol"
            }
            transport.transferInitPacket(pkg.initPacket).getOrThrow()

            val lowSpeed = transport.isLowSpeedTransfer
            onEvent(UpdateEvent.Streaming(session.image, lowSpeed))

            val firmwareSize = pkg.firmware.size
            run.writeStarted = true
            transport
                .transferFirmware(
                    pkg.firmware,
                    onPhase = { phase ->
                        if (phase != DfuUploadPhase.PREPARING) preStart.markStarted()
                        onEvent(dfuUploadPhaseEvent(phase, session.image, lowSpeed))
                    },
                ) { progress ->
                    // Secure DFU reports no phases; its first progress callback comes after the bootloader accepted
                    // the start.
                    preStart.markStarted()
                    onEvent(UpdateEvent.Progress(progress, firmwareSize))
                }
                .getOrThrow()

            onEvent(UpdateEvent.Validating)

            completed = true
            if (session.reportSuccess) {
                onEvent(UpdateEvent.Completed(transport.isLowSpeedTransfer))
            }
            return DfuUploadResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: DfuException.BootloaderRefused) {
            // Nothing was written; cleanup's RESET returns the board to its application. A retry would read the same.
            sessionFailure = e
            cleanedUp = true
            val resetLanded = cleanupDfuSessionTransport(transport, completed = false, sessionFailure = e)
            throw if (resetLanded) e else e.afterFailedReset()
        } catch (e: DfuException.StartTimedOut) {
            // Ends the whole run, not just this session: no retry or alternate protocol can reach the board now.
            sessionFailure = e
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            sessionFailure = e
            return DfuUploadResult.Failure(e, protocolEngaged)
        } finally {
            if (!cleanedUp) cleanupDfuSessionTransport(transport, completed, sessionFailure)
        }
    }

    private suspend fun connectWithRetry(
        transport: DfuUploadTransport,
        protocol: DfuProtocolKind,
        run: DfuRun,
        onEvent: (UpdateEvent) -> Unit,
    ) {
        val serviceUuid = protocol.serviceUuid()
        val attempts = sessionTimings.connectAttempts
        retryWithDelay(
            attempts = attempts,
            retryDelayMillis = sessionTimings.connectRetryDelay.inWholeMilliseconds,
            onAttempt = { attempt -> onEvent(UpdateEvent.Connecting(attempt, attempts)) },
            block = { attempt ->
                log.i(TAG) {
                    "DFU: Connect attempt $attempt/$attempts via $protocol (scan service=$serviceUuid)"
                }
                transport.connectToDfuMode().onFailure {
                    log.w(TAG, it) {
                        "DFU: Connect attempt $attempt/$attempts via $protocol failed: ${it.message}"
                    }
                    if ((it as? DfuException.ConnectionFailed)?.deviceFound != false) {
                        run.connectFailedOtherwise = true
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
}
