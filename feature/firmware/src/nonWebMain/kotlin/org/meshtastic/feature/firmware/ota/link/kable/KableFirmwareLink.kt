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
package org.meshtastic.feature.firmware.ota.link.kable

import com.juul.kable.Advertisement
import com.juul.kable.Peripheral
import com.juul.kable.Scanner
import com.juul.kable.UnmetRequirementException
import com.juul.kable.UnmetRequirementReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.feature.firmware.ota.link.FirmwareLink
import org.meshtastic.feature.firmware.ota.link.FirmwareScanStartException
import org.meshtastic.feature.firmware.ota.link.LinkConnection
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.transport.ble.BleScanQuota
import org.meshtastic.sdk.transport.ble.BleScanQuotaExceededException
import kotlin.time.Duration
import kotlin.uuid.Uuid

private const val MAX_SCAN_START_FAILURE_CAUSE_DEPTH = 10

/** A device a Kable scan found. [advertisement] is kept so a connect to it can use the advertisement that was seen. */
internal class KableLinkPeripheral(
    override val address: String,
    override val name: String?,
    val advertisement: Advertisement?,
) : LinkPeripheral

/** A scan result as the link reads it, apart from Kable's [Advertisement] so the scan can be driven in tests. */
internal data class KableScanResult(val identifier: String, val name: String?, val advertisement: Advertisement?)

/** Builds the Kable peripheral for a connect: from the scan's advertisement when there is one, else by address. */
internal typealias PeripheralFactory =
    (address: String, advertisement: Advertisement?, autoConnect: () -> Boolean) -> Peripheral

/**
 * The firmware update engine's [FirmwareLink], implemented directly on Kable. [setup] is what the host application
 * contributes; [ioDispatcher] runs profile setup.
 */
class KableFirmwareLink
internal constructor(
    private val setup: KableLinkSetup,
    private val ioDispatcher: CoroutineDispatcher,
    private val log: LogSink,
    private val withScanQuota: suspend (suspend () -> Unit) -> Unit,
    private val advertisements: (Uuid) -> Flow<KableScanResult>,
    private val newPeripheral: PeripheralFactory,
) : FirmwareLink {
    constructor(
        setup: KableLinkSetup,
        ioDispatcher: CoroutineDispatcher,
        log: LogSink = LogSink.Silent,
    ) : this(
        setup = setup,
        ioDispatcher = ioDispatcher,
        log = log,
        withScanQuota = { scan -> BleScanQuota.withScan { scan() } },
        advertisements = { serviceUuid -> scanAdvertisements(setup, serviceUuid) },
        newPeripheral = { address, advertisement, autoConnect ->
            val configure: com.juul.kable.PeripheralBuilder.() -> Unit = {
                setup.configurePeripheral(this, address, autoConnect)
            }
            advertisement?.let { Peripheral(it, configure) } ?: createKablePeripheral(address, configure)
        },
    )

    // ThrowsCount: one rethrow per exception family that can surface here (cancellation, the SDK's scan quota refusal,
    // Kable's UnmetRequirementException and IllegalStateException). They share no supertype below Exception.
    @Suppress("ThrowsCount")
    override fun scan(serviceUuid: Uuid, timeout: Duration): Flow<LinkPeripheral> = channelFlow {
        // Kable's Scanner runs until cancelled; the timeout sits outside the quota so an expired one never spends it.
        withTimeoutOrNull(timeout) {
            try {
                // Kable's failures reach the quota unmapped: it reads their causes to skip recording a scan that never
                // reached the platform scanner.
                withScanQuota {
                    advertisements(serviceUuid).collect { found ->
                        send(KableLinkPeripheral(found.identifier, found.name, found.advertisement))
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: BleScanQuotaExceededException) {
                throw scanStartFailure(ScanStartReason.ScanningTooFrequently, ex, ex.retryAfter)
            } catch (ex: UnmetRequirementException) {
                // Kable models "Bluetooth is off" and "location services are off" as an IOException.
                throw scanStartFailure(ex.reason.toScanStartReason(), ex)
            } catch (ex: IllegalStateException) {
                val reason = ex.scanStartReasonOrNull()
                throw if (reason != null) {
                    scanStartFailure(reason, ex)
                } else {
                    setup.bluetoothUnsupported(ex) ?: ex
                }
            }
        }
    }

    override fun open(scope: CoroutineScope, tag: String): LinkConnection =
        KableLinkConnection(scope, setup, ioDispatcher, log, newPeripheral)

    private fun scanStartFailure(reason: ScanStartReason, cause: Throwable, retryAfter: Duration? = null) =
        setup.scanStartCause(reason, cause, retryAfter).let {
            FirmwareScanStartException(reason.name, retryAfter, it.message, it)
        }
}

private fun scanAdvertisements(setup: KableLinkSetup, serviceUuid: Uuid): Flow<KableScanResult> {
    val scanner = Scanner {
        setup.configureScanner(this)
        filters { match { services = listOf(serviceUuid) } }
    }
    return scanner.advertisements.map(Advertisement::toScanResult)
}

// Kable's Advertisement.identifier is an expect typealias: String on Android/JVM but Uuid on Apple. toString() looks
// redundant when compiling the Android/JVM view but normalizes the Apple Uuid, so it stays.
@Suppress("REDUNDANT_CALL_OF_CONVERSION_METHOD")
private fun Advertisement.toScanResult(): KableScanResult =
    KableScanResult(identifier = identifier.toString(), name = name, advertisement = this)

internal fun UnmetRequirementReason.toScanStartReason(): ScanStartReason = when (this) {
    UnmetRequirementReason.BluetoothDisabled -> ScanStartReason.BluetoothDisabled
    UnmetRequirementReason.LocationServicesDisabled -> ScanStartReason.LocationServicesDisabled
}

internal fun Throwable.scanStartReasonOrNull(): ScanStartReason? {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < MAX_SCAN_START_FAILURE_CAUSE_DEPTH) {
        val reason = current.scanStartReasonOfLink()
        if (reason != null) return reason
        current = current.cause
        depth++
    }
    return null
}

private fun Throwable.scanStartReasonOfLink(): ScanStartReason? = when {
    isApplicationRegistrationFailure() -> ScanStartReason.ApplicationRegistrationFailed
    isScanningTooFrequentlyFailure() -> ScanStartReason.ScanningTooFrequently
    isMissingScanPermission() -> ScanStartReason.MissingScanPermission
    else -> null
}

// Kable reports these scan-start failures only as an IllegalStateException message, so the matchers stay narrow.
private fun Throwable.isApplicationRegistrationFailure(): Boolean = this is IllegalStateException &&
    message?.let { text ->
        text.contains("app cannot be registered", ignoreCase = true) ||
            text.contains("SCAN_FAILED_APPLICATION_REGISTRATION_FAILED", ignoreCase = true)
    } == true

private fun Throwable.isScanningTooFrequentlyFailure(): Boolean = this is IllegalStateException &&
    message?.let { text ->
        text.contains("scanning too frequently", ignoreCase = true) ||
            text.contains("SCAN_FAILED_SCANNING_TOO_FREQUENTLY", ignoreCase = true)
    } == true

// Kable's scan-permission check throws "Missing required <permission> for scanning".
private fun Throwable.isMissingScanPermission(): Boolean = this is IllegalStateException &&
    message?.let { text ->
        text.contains("Missing required", ignoreCase = true) && text.contains("for scanning", ignoreCase = true)
    } == true
