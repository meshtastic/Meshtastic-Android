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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.meshtastic.core.ble.BleConnection
import org.meshtastic.core.ble.BleConnectionFactory
import org.meshtastic.core.ble.BleConnectionState
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.ble.BleService
import org.meshtastic.core.ble.BleWriteType
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.util.anonymize
import org.meshtastic.feature.firmware.ota.DfuTransportTimings
import org.meshtastic.feature.firmware.ota.FirmwareUpdateTimings
import org.meshtastic.feature.firmware.ota.calculateMacPlusOne
import org.meshtastic.feature.firmware.ota.scanForBleDevice
import kotlin.uuid.Uuid

/**
 * One DFU link: its scope and connection, the scan for the device in DFU mode, the Control Point subscription and
 * writes, and teardown. Constructing it opens nothing, so the buttonless trigger can use [connection] directly.
 */
internal class DfuControlPointSession(
    private val scanner: BleScanner,
    connectionFactory: BleConnectionFactory,
    private val address: String,
    dispatcher: CoroutineDispatcher,
    private val ids: DfuProtocolIds,
    private val timings: FirmwareUpdateTimings,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    val connection: BleConnection = connectionFactory.create(scope, ids.connectionTag)

    /** True once a [connect] scan found the device in DFU mode, even if that connect then failed or was cancelled. */
    var deviceFound = false
        private set

    /** Connects to the device in DFU mode and subscribes to the Control Point; see [connectToDfuControlPoint]. */
    suspend fun connect(
        onNotification: (ByteArray) -> Unit,
        notFoundHint: String = "",
        ready: suspend CoroutineScope.(BleService) -> Unit = {},
    ): BleDevice = connection.connectToDfuControlPoint(
        address = address,
        tag = ids.logTag,
        serviceUuid = ids.serviceUuid,
        controlPoint = ids.controlPoint,
        logScope = scope,
        scan = { predicate -> scan(predicate)?.also { deviceFound = true } },
        onNotification = onNotification,
        notFoundHint = notFoundHint,
        timings = timings.dfu,
        ready = ready,
    )

    suspend fun writeControlPoint(payload: ByteArray) {
        connection.profile(ids.serviceUuid) { service ->
            service.write(service.characteristic(ids.controlPoint), payload, BleWriteType.WITH_RESPONSE)
        }
    }

    /** Disconnects and cancels the session scope. */
    suspend fun close() {
        safeCatching { connection.disconnect() }.onFailure { Logger.w(it) { "${ids.logTag}: Error during disconnect" } }
        scope.cancel()
    }

    private suspend fun scan(predicate: (BleDevice) -> Boolean): BleDevice? = scanForBleDevice(
        scanner = scanner,
        tag = ids.logTag,
        serviceUuid = ids.serviceUuid,
        timings = timings.scan,
        predicate = predicate,
    )
}

/**
 * The GATT identity of one DFU protocol. [connectionTag] names the connection; [logTag] prefixes the scan, connect and
 * teardown logs.
 */
internal class DfuProtocolIds(
    val serviceUuid: Uuid,
    val controlPoint: Uuid,
    val connectionTag: String,
    val logTag: String,
)

/**
 * Finds the DFU-mode device at [address] or MAC+1 with [scan], connects, and subscribes to [controlPoint] in
 * [serviceUuid], forwarding each notification to [onNotification]. [ready] runs in the same profile once the
 * subscription has settled. Throws [DfuException.ConnectionFailed] when the device is not found or will not connect.
 *
 * @param notFoundHint Appended to the not-found error, for protocol-specific advice.
 */
@Suppress("LongParameterList")
private suspend fun BleConnection.connectToDfuControlPoint(
    address: String,
    tag: String,
    serviceUuid: Uuid,
    controlPoint: Uuid,
    logScope: CoroutineScope,
    scan: suspend (predicate: (BleDevice) -> Boolean) -> BleDevice?,
    onNotification: (ByteArray) -> Unit,
    notFoundHint: String = "",
    timings: DfuTransportTimings = DfuTransportTimings(),
    ready: suspend CoroutineScope.(BleService) -> Unit = {},
): BleDevice {
    val targetAddresses = setOf(address, calculateMacPlusOne(address))
    val shown = targetAddresses.map { it.anonymize() }
    Logger.i { "$tag: Scanning for DFU mode device at $shown..." }
    val device =
        scan { it.address in targetAddresses }
            ?: throw DfuException.ConnectionFailed(
                "DFU mode device not found (tried $shown).$notFoundHint",
                deviceFound = false,
            )

    Logger.i { "$tag: Found DFU mode device at ${device.address.anonymize()}, connecting..." }
    connectionState.onEach { Logger.d { "$tag: Connection state → $it" } }.launchIn(logScope)
    if (connectAndAwait(device, timings.connectTimeout) is BleConnectionState.Disconnected) {
        throw DfuException.ConnectionFailed("Failed to connect to DFU device ${device.address.anonymize()}")
    }

    profile(serviceUuid) { service ->
        // launchIn(this) runs on the connection scope, so the subscription outlives this block.
        val subscribed = CompletableDeferred<Unit>()
        service
            .observe(service.characteristic(controlPoint)) {
                Logger.d { "$tag: Control Point subscribed" }
                subscribed.complete(Unit)
            }
            .onEach(onNotification)
            .catch { e ->
                if (!subscribed.isCompleted) subscribed.completeExceptionally(e)
                Logger.e(e) { "$tag: Control Point notification error" }
            }
            .launchIn(this)
        subscribed.await()
        delay(timings.subscriptionSettle)
        ready(service)
        Logger.i { "$tag: Connected and ready (${device.address.anonymize()})" }
    }
    return device
}
