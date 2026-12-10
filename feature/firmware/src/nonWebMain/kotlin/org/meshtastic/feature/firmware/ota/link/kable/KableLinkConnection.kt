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

import com.juul.kable.NotConnectedException
import com.juul.kable.Peripheral
import com.juul.kable.State
import com.juul.kable.WriteType
import com.juul.kable.characteristicOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.meshtastic.feature.firmware.ota.d
import org.meshtastic.feature.firmware.ota.link.LinkConnection
import org.meshtastic.feature.firmware.ota.link.LinkFailureKind
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.feature.firmware.ota.link.LinkService
import org.meshtastic.feature.firmware.ota.link.LinkState
import org.meshtastic.feature.firmware.ota.link.LinkWriteType
import org.meshtastic.feature.firmware.ota.redacted
import org.meshtastic.feature.firmware.ota.w
import org.meshtastic.sdk.LogSink
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

internal const val KABLE_LINK_TAG = "KableFirmwareLink"

/** No attribute value exceeds 512 bytes, while Android 14+ and BlueZ negotiate an MTU of 517 (a 514-byte payload). */
internal const val MAX_ATTRIBUTE_LENGTH = 512

/** Settle delay between a direct connect failure and the autoConnect fallback attempt. */
private val AUTOCONNECT_FALLBACK_DELAY = 1.seconds

/**
 * One Kable connection to a device, for the firmware update engine.
 *
 * Connection attempts use a direct connect when a fresh advertisement is available, then fall back to `autoConnect =
 * true` on failure. A device with no advertisement starts on the `autoConnect` path. At most two attempts are made per
 * connect; the engine owns the macro-level retry loop.
 */
internal class KableLinkConnection(
    private val scope: CoroutineScope,
    private val setup: KableLinkSetup,
    private val ioDispatcher: CoroutineDispatcher,
    private val log: LogSink,
    private val newPeripheral: PeripheralFactory,
) : LinkConnection {
    @Volatile private var peripheral: Peripheral? = null

    @Volatile private var stateJob: Job? = null

    @Volatile private var connectionScope: CoroutineScope? = null

    @Volatile private var writeLengthAtConnect: Int? = null

    private val state = MutableStateFlow<LinkState>(LinkState.Disconnected(DisconnectReasons.UNKNOWN))

    override val currentState: LinkState
        get() = state.value

    override val connectionState: Flow<LinkState> = state

    @Suppress("CyclomaticComplexMethod", "LongMethod", "ThrowsCount") // A port of core.ble's connect, kept whole.
    private suspend fun connect(address: String, advertisement: com.juul.kable.Advertisement?) {
        var autoConnect = advertisement == null
        val shortAddress = address.redacted()

        val p = newPeripheral(address, advertisement) { autoConnect }

        // Install ownership of the new peripheral atomically. Cancellation between peripheral construction and field
        // assignment would strand `p` (Kable allocates a per-peripheral scope eagerly), so the cleanup, assignment, and
        // active-connection update must complete as a single unit.
        withContext(NonCancellable) {
            safeClosePeripheral("replace")
            peripheral = p
            writeLengthAtConnect = null
            setup.connectionOpened(p, address)
        }

        stateJob?.cancel()
        var hasStartedConnecting = false
        stateJob =
            p.state
                .onEach { kableState ->
                    if (kableState is State.Disconnected) writeLengthAtConnect = null
                    val mapped = kableState.toLinkState(hasStartedConnecting) ?: return@onEach
                    if (kableState is State.Connecting || kableState is State.Connected) hasStartedConnecting = true
                    state.emit(mapped)
                }
                .launchIn(scope)

        // Bounded to at most two attempts: direct connect, then autoConnect fallback when a fresh advertisement was
        // available. Advertisement-less devices start on the autoConnect path.
        repeat(2) {
            if (p.state.value is State.Connected) return@repeat
            autoConnect =
                try {
                    connectionScope?.let { oldScope ->
                        log.d(KABLE_LINK_TAG) { "[$shortAddress] Cancelling previous connectionScope before reconnect" }
                        oldScope.coroutineContext.job.cancel()
                    }
                    connectionScope = asException { p.connect() }
                    false
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception) {
                    if (autoConnect) {
                        // Already on the autoConnect path and still failing: surface a clear Disconnected and let the
                        // caller own the macro retry budget.
                        log.w(KABLE_LINK_TAG) {
                            "[$shortAddress] autoConnect also failed; deferring to outer reconnect loop"
                        }
                        state.emit(LinkState.Disconnected(DisconnectReasons.CONNECTION_FAILED))
                        throw e
                    }
                    log.d(KABLE_LINK_TAG) { "[$shortAddress] Direct connect failed, falling back to autoConnect" }
                    delay(AUTOCONNECT_FALLBACK_DELAY)
                    true
                }
        }
        // The bounded loop may exit without reaching Connected if both connect() calls returned without throwing but
        // state hasn't settled; verify rather than report a false Connected.
        if (p.state.value !is State.Connected) {
            state.emit(LinkState.Disconnected(DisconnectReasons.CONNECTION_FAILED))
            throw NotConnectedException(
                "Failed to establish connection after bounded attempts (state=${p.state.value})",
            )
        }
        writeLengthAtConnect = p.queryMaxWriteLength(log)?.coerceAtMost(MAX_ATTRIBUTE_LENGTH)
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun connectAndAwaitTo(
        address: String,
        advertisement: com.juul.kable.Advertisement?,
        timeout: Duration,
    ) = try {
        withTimeout(timeout) {
            connect(address, advertisement)
            LinkState.Connected
        }
    } catch (_: TimeoutCancellationException) {
        // Our own timeout expired: treat as a failed attempt so callers can retry.
        LinkState.Disconnected(DisconnectReasons.TIMEOUT)
    } catch (e: CancellationException) {
        // External cancellation (scope closed) must propagate.
        throw e
    } catch (_: Exception) {
        LinkState.Disconnected(DisconnectReasons.CONNECTION_FAILED)
    }

    override suspend fun connectAndAwait(peripheral: LinkPeripheral, timeout: Duration): LinkState {
        val found = peripheral as? KableLinkPeripheral
        return connectAndAwaitTo(peripheral.address, found?.advertisement, timeout)
    }

    override suspend fun connectAndAwait(address: String, timeout: Duration): LinkState =
        connectAndAwaitTo(address, null, timeout)

    override suspend fun disconnect() = withContext(NonCancellable) {
        // Emit Disconnected before cancelling stateJob so downstream collectors see the state transition. If
        // stateJob is
        // cancelled first, the peripheral's Disconnected is never forwarded.
        state.emit(LinkState.Disconnected(DisconnectReasons.LOCAL_DISCONNECT))

        stateJob?.cancel()
        stateJob = null

        // Capture the peripheral we own before clearing it: a stale disconnect must not clobber a newer connection
        // that
        // has already installed itself as active.
        val owned = peripheral
        safeClosePeripheral("disconnect")
        peripheral = null
        writeLengthAtConnect = null
        connectionScope = null

        if (owned != null) setup.connectionClosed(owned)
    }

    // The caller's own cancellation is rethrown by ensureActive(); only a dead connection scope becomes
    // NotConnectedException.
    @Suppress("ThrowsCount", "SuspendFunSwallowedCancellation")
    override suspend fun <T> profile(
        serviceUuid: Uuid,
        timeout: Duration,
        setup: suspend CoroutineScope.(LinkService) -> T,
    ): T {
        val p = peripheral ?: error("Not connected")
        val cScope = connectionScope ?: error("No active connection scope")
        val service = KableLinkService(p, serviceUuid)
        return withTimeout(timeout) {
            // Wait for Kable service discovery before handing out the service, and map a connection-scope shutdown
            // during caller setup to NotConnectedException instead of waiting for the timeout.
            withContext(ioDispatcher) {
                val profileExecution = async {
                    p.services.first { it != null }
                    cScope.setup(service)
                }

                val disconnectHandle =
                    cScope.coroutineContext.job.invokeOnCompletion {
                        profileExecution.cancel(CancellationException("Connection lost during BLE profile execution"))
                    }

                try {
                    profileExecution.await()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    if (!cScope.coroutineContext.job.isActive) {
                        throw NotConnectedException("Connection lost during BLE profile execution")
                    }
                    throw e
                } finally {
                    disconnectHandle.dispose()
                    profileExecution.cancel()
                }
            }
        }
    }

    override fun maximumWriteValueLength(writeType: LinkWriteType): Int? =
        peripheral?.negotiatedMaxWriteLength(writeLengthAtConnect)

    override fun requestHighConnectionPriority(): Boolean = peripheral?.requestHighConnectionPriority(log) == true

    override fun invalidateServiceCache(): Boolean = peripheral?.refreshGattCache(log) == true

    override fun classifyFailure(error: Throwable): LinkFailureKind = classifyLinkFailure(error)

    /**
     * Disconnects and releases the current [peripheral], logging any failures. Separate try/catch blocks ensure release
     * always runs even if `disconnect()` throws.
     */
    // Teardown under NonCancellable: release must run whatever disconnect() throws, cancellation included.
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun safeClosePeripheral(tag: String) {
        try {
            peripheral?.disconnect()
        } catch (_: NotConnectedException) {
            // Kable throws if already disconnected; safe to ignore.
        } catch (e: Exception) {
            log.w(KABLE_LINK_TAG, e) { "[$tag] Failed to disconnect peripheral" }
        }
        try {
            // Each connect builds its own peripheral, so release closes it: Kable needs close() to drop Android's
            // broadcast receivers (Kable issue #359).
            peripheral?.close()
        } catch (e: Exception) {
            log.w(KABLE_LINK_TAG, e) { "[$tag] Failed to release peripheral" }
        }
    }
}

/** A GATT service on a Kable [Peripheral]. */
internal class KableLinkService(private val peripheral: Peripheral, private val serviceUuid: Uuid) : LinkService {
    override fun hasCharacteristic(characteristic: Uuid): Boolean = peripheral.services.value?.any { svc ->
        svc.serviceUuid == serviceUuid && svc.characteristics.any { it.characteristicUuid == characteristic }
    } == true

    override fun discoveredCharacteristicUuids(): List<Uuid> = peripheral.services.value
        ?.find { it.serviceUuid == serviceUuid }
        ?.characteristics
        ?.map { it.characteristicUuid }
        .orEmpty()

    override fun observe(characteristic: Uuid): Flow<ByteArray> =
        peripheral.observe(characteristicOf(serviceUuid, characteristic))

    override fun observe(characteristic: Uuid, onSubscription: suspend () -> Unit): Flow<ByteArray> =
        peripheral.observe(characteristicOf(serviceUuid, characteristic), onSubscription)

    override suspend fun read(characteristic: Uuid): ByteArray = asException {
        peripheral.read(characteristicOf(serviceUuid, characteristic))
    }

    override suspend fun write(characteristic: Uuid, data: ByteArray, writeType: LinkWriteType) = asException {
        peripheral.write(
            characteristicOf(serviceUuid, characteristic),
            data,
            when (writeType) {
                LinkWriteType.WITH_RESPONSE -> WriteType.WithResponse
                LinkWriteType.WITHOUT_RESPONSE -> WriteType.WithoutResponse
            },
        )
    }
}

@Suppress("TooGenericExceptionCaught")
private suspend fun Peripheral.queryMaxWriteLength(log: LogSink): Int? = try {
    asException { maximumWriteValueLengthForType(WriteType.WithoutResponse) }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    log.w(KABLE_LINK_TAG, e) { "maximumWriteValueLengthForType failed; callers use their own fallback" }
    null
}

/**
 * Runs a Kable call, rethrowing a failure that is neither an [Exception] nor an [Error] as one, so no `catch (e:
 * Exception)` on the connect, read and write paths misses it.
 */
// "Neither Exception nor Error" has no catch clause of its own; separate clauses would only rethrow.
@Suppress("TooGenericExceptionCaught", "InstanceOfCheckForException")
internal inline fun <T> asException(block: () -> T): T = try {
    block()
} catch (t: Throwable) {
    throw if (t is Exception || t is Error) t else IllegalStateException(t.message, t)
}
