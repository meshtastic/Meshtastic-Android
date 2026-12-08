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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlin.time.Duration
import kotlin.uuid.Uuid

/** What [FakeLinkConnection.classifyFailure] reads as a link loss. */
class FakeLinkLossException(message: String) : RuntimeException(message)

class FakeLinkPeripheral(override val address: String, override val name: String? = "Fake Device") : LinkPeripheral

/** A scan that replays the peripherals given to [emitDevice] and opens [connection] for every link. */
class FakeFirmwareLink(val connection: FakeLinkConnection = FakeLinkConnection()) : FirmwareLink {
    private val foundDevices = MutableSharedFlow<LinkPeripheral>(replay = 10)

    /** Failure the next scans throw, standing in for a platform that refuses to start one. */
    var scanFailure: Throwable? = null

    /** Answers a scan from its service UUID instead of replaying [emitDevice]'s peripherals. */
    var scanHandler: ((serviceUuid: Uuid) -> Flow<LinkPeripheral>)? = null

    override fun scan(serviceUuid: Uuid, timeout: Duration): Flow<LinkPeripheral> = scanHandler?.invoke(serviceUuid)
        ?: flow {
            scanFailure?.let { throw it }
            emitAll(foundDevices)
        }

    override fun open(scope: CoroutineScope, tag: String): LinkConnection = connection

    fun emitDevice(device: LinkPeripheral) {
        foundDevices.tryEmit(device)
    }
}

class FakeLinkConnection : LinkConnection {
    private val state = MutableStateFlow<LinkState>(LinkState.Disconnected())

    override val currentState: LinkState
        get() = state.value

    override val connectionState: Flow<LinkState> = state

    /** The peripheral last connected to, or null when disconnected. */
    var device: LinkPeripheral? = null
        private set

    /** When > 0, the next [failNextN] calls to [connectAndAwait] return [LinkState.Disconnected]. */
    var failNextN: Int = 0

    /** When non-null, [connectAndAwait] throws this exception instead of connecting. */
    var connectException: Exception? = null

    /** Negotiated write length exposed to callers; `null` means unknown / not negotiated. */
    var maxWriteValueLength: Int? = null

    /** Result returned by [invalidateServiceCache]. */
    var invalidateServiceCacheResult: Boolean = false

    /** Number of times [invalidateServiceCache] has been invoked. */
    var invalidateServiceCacheCalls: Int = 0

    /** Optional callback invoked at the end of [disconnect] (e.g. seed freshly-discovered services on reconnect). */
    var onDisconnect: (() -> Unit)? = null

    var disconnectCalls: Int = 0

    /** Number of times [connectAndAwait] has been invoked (including failures). */
    var connectAndAwaitCalls: Int = 0

    var profileCalls: Int = 0

    /** Addresses passed to the by-address [connectAndAwait], in call order. */
    val connectedAddresses = mutableListOf<String>()

    /** Externally simulate a remote disconnect (e.g. node power-cycle) for tests that exercise reconnect. */
    fun simulateRemoteDisconnect(reason: String = "Timeout") {
        state.value = LinkState.Disconnected(reason)
    }

    /** Service UUIDs that should appear missing: `profile()` throws [NoSuchElementException] for these. */
    val missingServices: MutableSet<Uuid> = mutableSetOf()

    val service = FakeLinkService()

    /**
     * Selects the service exposed to each [profile] call. The argument is the 1-based [profile] call ordinal. A call
     * that fails because [missingServices] holds its service still consumes an ordinal.
     */
    var profileServiceProvider: (profileCall: Int) -> LinkService = { service }

    override suspend fun connectAndAwait(peripheral: LinkPeripheral, timeout: Duration): LinkState {
        connectAndAwaitCalls++
        connectException?.let { throw it }
        if (failNextN > 0) {
            failNextN--
            return LinkState.Disconnected()
        }
        device = peripheral
        state.value = LinkState.Connected
        return LinkState.Connected
    }

    override suspend fun connectAndAwait(address: String, timeout: Duration): LinkState {
        connectedAddresses += address
        return connectAndAwait(FakeLinkPeripheral(address), timeout)
    }

    override suspend fun disconnect() {
        disconnectCalls++
        state.value = LinkState.Disconnected()
        device = null
        onDisconnect?.invoke()
    }

    @Suppress("InjectDispatcher") // Unconfined delivers notifications synchronously: a write answers before it returns
    override suspend fun <T> profile(
        serviceUuid: Uuid,
        timeout: Duration,
        setup: suspend CoroutineScope.(LinkService) -> T,
    ): T {
        profileCalls++
        if (serviceUuid in missingServices) {
            throw NoSuchElementException("Service $serviceUuid not found")
        }
        return CoroutineScope(Dispatchers.Unconfined).setup(profileServiceProvider(profileCalls))
    }

    override fun maximumWriteValueLength(writeType: LinkWriteType): Int? = maxWriteValueLength

    override fun requestHighConnectionPriority(): Boolean = false

    override fun invalidateServiceCache(): Boolean {
        invalidateServiceCacheCalls++
        return invalidateServiceCacheResult
    }

    override fun classifyFailure(error: Throwable): LinkFailureKind =
        if (error is FakeLinkLossException) LinkFailureKind.LinkLost else LinkFailureKind.Other
}

class FakeLinkWrite(val characteristic: Uuid, val data: ByteArray, val writeType: LinkWriteType) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FakeLinkWrite) return false
        return characteristic == other.characteristic && data.contentEquals(other.data) && writeType == other.writeType
    }

    override fun hashCode(): Int = 31 * (31 * characteristic.hashCode() + data.contentHashCode()) + writeType.hashCode()
}

class FakeLinkService : LinkService {
    private val availableCharacteristics = mutableSetOf<Uuid>()
    private val notificationFlows = mutableMapOf<Uuid, MutableSharedFlow<ByteArray>>()
    private val readQueues = mutableMapOf<Uuid, MutableList<ByteArray>>()

    val writes = mutableListOf<FakeLinkWrite>()

    /** Counts every write invocation, including attempts that fail before they can be recorded in [writes]. */
    var writeAttempts: Int = 0
        private set

    /** When non-null, [write] throws this exception on every call until explicitly cleared. */
    var writeException: Exception? = null

    /**
     * Optional suspend hook invoked after the attempt is counted and before [writeException] is evaluated, so it also
     * runs for writes that then fail.
     */
    var beforeWrite: (suspend (Uuid, ByteArray) -> Unit)? = null

    /** When non-null, [read] throws this exception instead of returning data. Reset to null before throwing. */
    var readException: Exception? = null

    /** When non-null, [observe] returns a flow that immediately throws. Reset to null when observe() is called. */
    var observeException: Exception? = null

    /** Characteristic-specific observe failures that occur when the returned flow is collected. */
    val observeExceptionsByCharacteristic: MutableMap<Uuid, Exception> = mutableMapOf()

    /** Characteristic-specific observe failures that occur before the two-argument [observe]'s onSubscription runs. */
    val observeBeforeSubscriptionExceptionByCharacteristic: MutableMap<Uuid, Exception> = mutableMapOf()

    /**
     * Characteristics whose two-argument [observe] never invokes onSubscription. Notifications can still be emitted.
     */
    val observeNeverSubscribeCharacteristics: MutableSet<Uuid> = mutableSetOf()

    override fun hasCharacteristic(characteristic: Uuid): Boolean = availableCharacteristics.contains(characteristic)

    override fun discoveredCharacteristicUuids(): List<Uuid> = emptyList()

    override fun observe(characteristic: Uuid): Flow<ByteArray> {
        val failure =
            observeExceptionsByCharacteristic.remove(characteristic)
                ?: observeException?.also { observeException = null }
        if (failure != null) {
            return flow { throw failure }
        }
        return notificationFlows.getOrPut(characteristic) { MutableSharedFlow(extraBufferCapacity = 16) }
    }

    /**
     * Throws a pre-collection failure before invoking [onSubscription], so a test of "observe failed before the
     * subscription was enabled" never sees subscription readiness. Failures come from, in priority order:
     * [observeBeforeSubscriptionExceptionByCharacteristic], [observeExceptionsByCharacteristic], [observeException]. A
     * characteristic in [observeNeverSubscribeCharacteristics] returns the bare notification flow.
     */
    override fun observe(characteristic: Uuid, onSubscription: suspend () -> Unit): Flow<ByteArray> {
        val failure =
            observeBeforeSubscriptionExceptionByCharacteristic.remove(characteristic)
                ?: observeExceptionsByCharacteristic.remove(characteristic)
                ?: observeException?.also { observeException = null }
        if (failure != null) {
            return flow { throw failure }
        }
        val base = observe(characteristic)
        return if (characteristic in observeNeverSubscribeCharacteristics) {
            base
        } else {
            base.onStart { onSubscription() }
        }
    }

    override suspend fun read(characteristic: Uuid): ByteArray {
        readException?.let {
            readException = null
            throw it
        }
        return readQueues[characteristic]?.removeFirstOrNull() ?: ByteArray(0)
    }

    override suspend fun write(characteristic: Uuid, data: ByteArray, writeType: LinkWriteType) {
        writeAttempts++
        beforeWrite?.invoke(characteristic, data)
        writeException?.let { ex -> throw ex }
        availableCharacteristics += characteristic
        writes += FakeLinkWrite(characteristic = characteristic, data = data.copyOf(), writeType = writeType)
    }

    fun addCharacteristic(uuid: Uuid) {
        availableCharacteristics += uuid
    }

    fun emitNotification(uuid: Uuid, data: ByteArray) {
        availableCharacteristics += uuid
        notificationFlows.getOrPut(uuid) { MutableSharedFlow(extraBufferCapacity = 16) }.tryEmit(data)
    }

    fun enqueueRead(uuid: Uuid, data: ByteArray) {
        availableCharacteristics += uuid
        readQueues.getOrPut(uuid) { mutableListOf() }.add(data)
    }
}
