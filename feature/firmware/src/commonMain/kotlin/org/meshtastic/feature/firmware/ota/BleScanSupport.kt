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
package org.meshtastic.feature.firmware.ota

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.meshtastic.feature.firmware.ota.link.FirmwareLink
import org.meshtastic.feature.firmware.ota.link.LinkConnection
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.feature.firmware.ota.link.LinkState
import org.meshtastic.feature.firmware.ota.link.bootloaderAddress
import org.meshtastic.feature.firmware.ota.link.normalizeAddress
import org.meshtastic.sdk.LogSink
import kotlin.time.Duration

private const val TAG = "BleScanSupport"

/**
 * Increment the last byte of a BLE MAC address by one.
 *
 * Both ESP32 (OTA) and nRF52 (DFU) devices advertise with the original MAC + 1 after rebooting into their respective
 * firmware-update modes.
 */
internal fun calculateMacPlusOne(macAddress: String): String = bootloaderAddress(macAddress)

/**
 * The normalized addresses a device at [address] can advertise from in update mode: its own and MAC+1. Normalizing
 * first lets a BlueZ object path or a lower-case MAC match, and lets MAC+1 be computed from it.
 */
internal fun updateModeAddresses(address: String): Set<String> =
    normalizeAddress(address).let { setOf(it, calculateMacPlusOne(it)) }

/** True when this device is at one of [addresses], as [updateModeAddresses] returns them. */
internal fun LinkPeripheral.isAtAny(addresses: Set<String>): Boolean = normalizeAddress(address) in addresses

/**
 * Scan for a BLE device matching [predicate] with retry logic.
 *
 * Shared by both [BleOtaTransport] and
 * [SecureDfuTransport][org.meshtastic.feature.firmware.ota.dfu.SecureDfuTransport].
 */
internal suspend fun scanForBleDevice(
    link: FirmwareLink,
    log: LogSink,
    tag: String,
    serviceUuid: kotlin.uuid.Uuid,
    timings: BleScanTimings = BleScanTimings(),
    predicate: (LinkPeripheral) -> Boolean,
): LinkPeripheral? {
    val retryCount = timings.retryCount
    repeat(retryCount) { attempt ->
        log.d(TAG) { "$tag: Scan attempt ${attempt + 1}/$retryCount" }
        val foundDevices = mutableSetOf<String>()
        val device =
            link
                .scan(timeout = timings.timeout, serviceUuid = serviceUuid)
                .onEach { d ->
                    if (foundDevices.add(d.address)) {
                        log.d(TAG) { "$tag: Scan found candidate device (name=${d.name})" }
                    }
                }
                .firstOrNull(predicate)
        if (device != null) {
            log.i(TAG) { "$tag: Found target device" }
            return device
        }
        log.w(TAG) { "$tag: Target not in ${foundDevices.size} devices found" }
        if (attempt < retryCount - 1) delay(timings.retryDelay)
    }
    return null
}

/**
 * Receives a single element from this channel within [timeout], translating a [withTimeout] timeout into the
 * transport-specific exception supplied by [onTimeout] (e.g. `OtaProtocolException.Timeout` vs `DfuException.Timeout`).
 *
 * Shared by the response-wait paths of [BleOtaTransport] and
 * [SecureDfuTransport][org.meshtastic.feature.firmware.ota.dfu.SecureDfuTransport]. The Legacy DFU transport keeps its
 * own drain-and-filter loops (a single timeout bounds the whole drain), so it deliberately does not use this helper.
 */
internal suspend fun <T> Channel<T>.receiveWithin(timeout: Duration, onTimeout: () -> Throwable): T = try {
    withTimeout(timeout) { receive() }
} catch (@Suppress("SwallowedException") e: TimeoutCancellationException) {
    currentCoroutineContext().ensureActive()
    throw onTimeout()
}

/**
 * Runs [block] while a watcher waits for the BLE link to drop. If [connectionState][LinkConnection.connectionState]
 * reaches [Disconnected][LinkState.Disconnected] mid-[block], the watcher throws the result of [onDrop], cancelling
 * [block] and surfacing the drop immediately instead of blocking on a write that will never complete.
 *
 * A failure [block] throws first, before the state catches up, goes through [onFailure], which can replace it.
 *
 * Shared by the firmware-streaming paths of the Secure and Legacy DFU transports.
 */
internal suspend fun <T> LinkConnection.withDisconnectTripwire(
    onDrop: (LinkState) -> Throwable,
    onFailure: (Throwable) -> Throwable = { it },
    block: suspend () -> T,
): T = coroutineScope {
    val watcher = launch {
        val state = connectionState.first { it is LinkState.Disconnected }
        throw onDrop(state)
    }
    try {
        otaCatching { block() }.getOrElse { throw onFailure(it) }
    } finally {
        watcher.cancel()
    }
}
