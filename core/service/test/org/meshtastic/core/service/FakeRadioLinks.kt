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
package org.meshtastic.core.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.repository.RadioLink
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.repository.RadioSessionHost
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.HandshakeProgress
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import kotlin.coroutines.CoroutineContext

/** A link whose client state each test sets; its client is never connected unless [clientScope] runs a handshake. */
internal class FakeLink(val address: String, clientScope: CoroutineScope? = null) : RadioLink {
    val transport =
        FakeRadioTransport(
            TransportIdentity("fake:$address"),
            autoHandshake = clientScope != null,
            autoQueueStatus = clientScope != null,
            nodeNum = 1,
        )
    override val client: RadioClient =
        RadioClient.Builder()
            .transport(transport)
            .storage(InMemoryStorageProvider())
            .autoSyncTimeOnConnect(false)
            .apply { clientScope?.let { coroutineContext(it.coroutineContext) } }
            .build()

    override val connection = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val handshakeProgress = MutableStateFlow<HandshakeProgress?>(null)
    val reasons = mutableMapOf<MeshtasticException, TransportDisconnectReason>()
    var connects = 0
    var disconnects = 0
    var retries = 0

    /** Whether [retryNow] reports a backoff wait it ended; a fresh connect has none to end. */
    var retryEndsBackoff = true

    /** When set, [disconnect] waits on it before reporting; a test parks the supervisor's mutex there. */
    var disconnectGate: CompletableDeferred<Unit>? = null

    /** Runs inside [refreshGattCacheOnNextConnect] before it returns; a test injects a selection change there. */
    var onRefreshGattCache: (() -> Unit)? = null

    /**
     * Runs once when the admitted session scope is next observed active, before that observation reports active; a test
     * replaces the selected link between the admission check and the handoff. Arm it after startup and handshake so an
     * earlier observation cannot consume it.
     */
    var onSessionScopeActive: (() -> Unit)? = null
    var gattRefreshes = 0
    var closed = false
    lateinit var host: RadioSessionHost

    override fun sessionScope(linkScope: CoroutineScope, dispatcher: CoroutineDispatcher): CoroutineScope {
        val real = super.sessionScope(linkScope, dispatcher)
        val job = real.coroutineContext.job
        val hooked =
            object : Job by job {
                // Job by job delegates CoroutineContext.Element.fold to the delegate, so a context plus would
                // install the underlying job and never call this wrapper's isActive; keep the wrapper installed.
                override fun <R> fold(initial: R, operation: (R, CoroutineContext.Element) -> R): R =
                    operation(initial, this)

                @Suppress("UNCHECKED_CAST")
                override fun <E : CoroutineContext.Element> get(key: CoroutineContext.Key<E>): E? =
                    if (key === job.key) this as E else null

                override val isActive: Boolean
                    get() {
                        // Capture before the hook closes the link and cancels this job: the admission check that
                        // triggers the hook still observes this session as active, so the handoff runs.
                        val active = job.isActive
                        val hook = onSessionScopeActive
                        if (active && hook != null) {
                            // Detach before invoking: the hook's teardown reads the scope again, and a detached hook
                            // leaves that read free of recursion.
                            onSessionScopeActive = null
                            hook()
                        }
                        return active
                    }
            }
        return CoroutineScope(real.coroutineContext.minusKey(Job) + hooked)
    }

    override suspend fun connect() {
        connects++
        connection.value = ConnectionState.Connecting(attempt = 1)
    }

    override suspend fun disconnect() {
        disconnects++
        disconnectGate?.await()
        connection.value = ConnectionState.Disconnected
    }

    override fun retryNow(): Boolean {
        retries++
        return retryEndsBackoff
    }

    override suspend fun run(host: RadioSessionHost) {
        this.host = host
        awaitCancellation()
    }

    override fun refreshGattCacheOnNextConnect(): Boolean {
        val ble = address.startsWith(InterfaceId.BLUETOOTH.id)
        if (ble) gattRefreshes++
        onRefreshGattCache?.invoke()
        return ble
    }

    override fun failureReason(cause: MeshtasticException): TransportDisconnectReason? = reasons[cause]

    override fun close() {
        closed = true
    }
}

internal class FakeLinks : RadioLinks {
    val opened = mutableListOf<FakeLink>()
    val refused = mutableSetOf<String>()

    override val supportedDeviceTypes = listOf(DeviceType.BLE, DeviceType.TCP, DeviceType.USB)
    override val mockTransportEnabled = MutableStateFlow(false)
    override val isReplayTransportAvailable = false

    override fun isAddressValid(address: String?): Boolean = address != null && address !in refused

    override fun toInterfaceAddress(interfaceId: InterfaceId, rest: String): String = "${interfaceId.id}$rest"

    /** Addresses that pass [isAddressValid] but whose link cannot be built. */
    val unopenable = mutableSetOf<String>()

    /** When set, opened links carry a client that completes the handshake on this scope. */
    var handshakeScope: CoroutineScope? = null

    /** What opened links report from [FakeLink.retryNow]; a test sets it before opening. */
    var retryEndsBackoff = true

    override fun open(address: String, scope: CoroutineScope): RadioLink {
        check(address !in unopenable) { "No link can be built for this address" }
        return FakeLink(address, handshakeScope).also {
            it.retryEndsBackoff = retryEndsBackoff
            opened.add(it)
        }
    }
}
