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
package org.meshtastic.feature.firmware.ota.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** What a firmware update needs from Bluetooth LE: scanning for a device in update mode and opening links to it. */
interface FirmwareLink {
    /**
     * Scans for [timeout] for devices advertising [serviceUuid]. A scan the platform refuses to start fails with
     * [FirmwareScanStartException].
     */
    fun scan(serviceUuid: Uuid, timeout: Duration): Flow<LinkPeripheral>

    /** Opens a link that is not connected yet. [scope] bounds its connection monitoring and [tag] names it in logs. */
    fun open(scope: CoroutineScope, tag: String): LinkConnection
}

/** A device a scan found. Pass it back to [LinkConnection.connectAndAwait] to connect to the device that was seen. */
interface LinkPeripheral {
    /** A MAC address, or a platform identifier such as a BlueZ object path or a CoreBluetooth UUID. */
    val address: String

    val name: String?
}

/** One BLE link to a device. */
interface LinkConnection {
    /** The state right now. */
    val currentState: LinkState

    /** Emits the current state, then each change. */
    val connectionState: Flow<LinkState>

    /** Connects to [peripheral] and waits for a terminal state or [timeout]. */
    suspend fun connectAndAwait(peripheral: LinkPeripheral, timeout: Duration): LinkState

    /** Connects to the device at [address] without a scan, and waits for a terminal state or [timeout]. */
    suspend fun connectAndAwait(address: String, timeout: Duration): LinkState

    suspend fun disconnect()

    /**
     * Runs [setup] once [serviceUuid]'s service is available. A service the device lacks fails with
     * [NoSuchElementException]. [setup]'s scope outlives the call, so a subscription launched in it keeps running.
     */
    suspend fun <T> profile(
        serviceUuid: Uuid,
        timeout: Duration = DEFAULT_PROFILE_TIMEOUT,
        setup: suspend CoroutineScope.(LinkService) -> T,
    ): T

    /** The longest write [writeType] allows, or `null` when the platform does not know it. */
    fun maximumWriteValueLength(writeType: LinkWriteType): Int?

    /** Asks for a high-throughput connection priority; true when the request was issued. */
    fun requestHighConnectionPriority(): Boolean

    /**
     * Clears the platform's cached service table for the connected device, so the next discovery reads it afresh; true
     * when it was cleared.
     */
    fun invalidateServiceCache(): Boolean

    /** What a failure of an operation on this link says about the link. */
    fun classifyFailure(error: Throwable): LinkFailureKind
}

/** A GATT service on a connected [LinkConnection]. Characteristics are named by their UUIDs. */
interface LinkService {
    fun hasCharacteristic(characteristic: Uuid): Boolean

    /** The UUIDs of the characteristics discovered for this service, for diagnostics. */
    fun discoveredCharacteristicUuids(): List<Uuid>

    /** Notifications or indications from [characteristic]. */
    fun observe(characteristic: Uuid): Flow<ByteArray>

    /** As [observe], running [onSubscription] after the subscription is enabled, and again on each reconnect. */
    fun observe(characteristic: Uuid, onSubscription: suspend () -> Unit): Flow<ByteArray>

    suspend fun read(characteristic: Uuid): ByteArray

    suspend fun write(characteristic: Uuid, data: ByteArray, writeType: LinkWriteType)
}

enum class LinkWriteType {
    WITH_RESPONSE,
    WITHOUT_RESPONSE,
}

/** The state of a [LinkConnection]. [Disconnected.reason] is the platform's reason, as text for logs. */
sealed interface LinkState {
    data class Disconnected(val reason: String = UNKNOWN_DISCONNECT_REASON) : LinkState

    data object Connecting : LinkState

    data object Connected : LinkState

    data object Disconnecting : LinkState
}

enum class LinkFailureKind {
    /** The link dropped, or an operation found it already gone. */
    LinkLost,
    Other,
}

/** A scan the platform refused to start: a permission not granted, a radio switched off, or a scan-start quota. */
class FirmwareScanStartException(
    val reason: String,
    val retryAfter: Duration?,
    message: String?,
    cause: Throwable?,
) : IllegalStateException(message, cause)

const val UNKNOWN_DISCONNECT_REASON = "Unknown"

/** The write length to assume when the platform has not negotiated one: the 23-byte ATT MTU less its 3-byte header. */
const val DEFAULT_LINK_WRITE_LENGTH = 20

val DEFAULT_PROFILE_TIMEOUT: Duration = 30.seconds
