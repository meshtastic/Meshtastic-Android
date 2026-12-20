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
package org.meshtastic.core.takserver

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/** A CoT message received from a connected TAK client, paired with the client's identity. */
data class InboundCoTMessage(val cotMessage: CoTMessage, val clientInfo: TAKClientInfo? = null)

interface TAKServerManager {
    val isSupported: Boolean

    /** CoT availability. A secondary listener can fail independently and set [martiDegraded]. */
    val isRunning: StateFlow<Boolean>
    val isStarting: StateFlow<Boolean>
    val connectionCount: StateFlow<Int>
    val rejectedConnectionCount: StateFlow<Int>
    val hasStartError: StateFlow<Boolean>

    /** True when configured HTTPS discovery is unavailable while CoT remains operational. */
    val martiDegraded: StateFlow<Boolean>
    val inboundMessages: SharedFlow<InboundCoTMessage>

    /**
     * Emits once each time a TAK client connects.
     *
     * [TAKServer.onClientConnected] is a single callback slot already owned by the offline-queue drain, so consumers
     * that need the connect event observe it here instead of replacing that callback.
     */
    val clientConnected: SharedFlow<Unit>

    /** Start the TAK server using [scope]. Port is fixed at [TAKServer] construction time. */
    fun start(scope: CoroutineScope)

    fun stop()

    fun broadcast(cotMessage: CoTMessage)

    /** Broadcast raw XML verbatim to TAK clients, bypassing CoTMessage parsing. */
    fun broadcastRawXml(xml: String)
}

/** Socket state can change during certificate rotation without a manager start or stop. */
internal interface TransportStatus {
    val cotRunning: StateFlow<Boolean>
    val hasTransportError: StateFlow<Boolean>
    val martiDegraded: StateFlow<Boolean>
}

internal class TAKServerManagerImpl(private val takServer: TAKServer) : TAKServerManager {

    private var scope: CoroutineScope? = null

    // Guards queued manager work and callback installation before TAKServer.start is invoked.
    // The transport owner alone controls socket generations and certificate replacement.
    @Volatile private var startGeneration = 0L

    override val isSupported = takServer.isSupported

    private val transport = takServer as? TransportStatus
    private val _isRunning = MutableStateFlow(false)
    override val isRunning: StateFlow<Boolean> = transport?.cotRunning ?: _isRunning.asStateFlow()

    private val _isStarting = MutableStateFlow(false)
    override val isStarting: StateFlow<Boolean> = _isStarting.asStateFlow()

    // Mirror TAKServer's event-driven connection counts; no polling needed
    override val connectionCount: StateFlow<Int> = takServer.connectionCount
    override val rejectedConnectionCount: StateFlow<Int> = takServer.rejectedConnectionCount

    private val _hasStartError = MutableStateFlow(false)
    override val hasStartError: StateFlow<Boolean> = transport?.hasTransportError ?: _hasStartError.asStateFlow()

    override val martiDegraded: StateFlow<Boolean> = transport?.martiDegraded ?: MutableStateFlow(false)

    private val _inboundMessages = MutableSharedFlow<InboundCoTMessage>(extraBufferCapacity = 64)
    override val inboundMessages: SharedFlow<InboundCoTMessage> = _inboundMessages.asSharedFlow()

    private val _clientConnected = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    override val clientConnected: SharedFlow<Unit> = _clientConnected.asSharedFlow()

    // Offline message queue — buffers mesh-originated CoT messages when no TAK
    // clients are connected, then drains them when a client reconnects. Entries
    // expire after OFFLINE_QUEUE_TTL to avoid delivering stale situational data.
    private data class QueuedMessage(val cotMessage: CoTMessage, val enqueuedAt: kotlin.time.Instant)

    private val offlineQueue = ArrayDeque<QueuedMessage>()
    private val offlineQueueMutex = Mutex()
    private val lifecycleMutex = Mutex()

    companion object {
        private val OFFLINE_QUEUE_TTL = 5.minutes
        private const val OFFLINE_QUEUE_MAX_SIZE = 50
    }

    override fun start(scope: CoroutineScope) {
        if (!isSupported) return
        if (isRunning.value || _isStarting.value) {
            Logger.w { "TAKServerManager already running" }
            return
        }
        _hasStartError.value = false
        _isStarting.value = true
        val generation = ++startGeneration
        // Assign scope AFTER the guard so a second concurrent start() can never
        // overwrite the active scope without actually restarting the server.
        this.scope = scope

        val startup = scope.launch {
            lifecycleMutex.withLock {
                if (generation != startGeneration) return@withLock
                // Wire up inbound message handler BEFORE starting so no messages are lost.
                // Use tryEmit (non-suspending) with extraBufferCapacity to avoid launching a
                // new coroutine per message, which would create unbounded coroutines under
                // high message rates and could reorder messages.
                takServer.onMessage = { cotMessage, clientInfo ->
                    if (!_inboundMessages.tryEmit(InboundCoTMessage(cotMessage, clientInfo))) {
                        Logger.w { "TAK inbound message buffer full; dropping message from ${clientInfo?.id}" }
                    }
                }
                takServer.onClientConnected = {
                    drainOfflineQueue()
                    _clientConnected.tryEmit(Unit)
                }

                val result = takServer.start(scope)
                if (generation != startGeneration) {
                    if (result.isSuccess) takServer.stop()
                    return@withLock
                }
                _isStarting.value = false
                if (result.isSuccess) {
                    _isRunning.value = true
                    Logger.i { "TAK Server started" }
                } else {
                    _hasStartError.value = true
                    Logger.e(result.exceptionOrNull()) { "Failed to start TAK Server" }
                    // A coordinator can recover via certificate rotation without calling manager.start again.
                    // It owns these callbacks for the enabled interval, until explicit stop.
                    if (transport == null) {
                        takServer.onMessage = null
                        takServer.onClientConnected = null
                    }
                }
            }
        }
        // A cancelled start may never enter its launch block or reach the normal result path.
        startup.invokeOnCompletion { cause ->
            if (cause != null && generation == startGeneration) _isStarting.value = false
        }
    }

    override fun stop() {
        // Flip the running flag and null out the scope BEFORE stopping the server so
        // any broadcast()/drainOfflineQueue() that races stop() sees _isRunning=false
        // and exits early instead of launching coroutines on a scope that is about to
        // be discarded.
        startGeneration++
        _isRunning.value = false
        _isStarting.value = false
        _hasStartError.value = false
        scope = null
        takServer.onMessage = null
        takServer.onClientConnected = null
        takServer.stop()
        Logger.i { "TAK Server stopped" }
    }

    override fun broadcast(cotMessage: CoTMessage) {
        // A successful manager start keeps legacy buffering enabled across a failed CoT rebind.
        if (!_isRunning.value && !isRunning.value) return
        scope?.launch {
            // Serialize the connection check with enqueue and drain. A reconnect cannot drain
            // an empty queue between observing no clients and enqueuing the message.
            offlineQueueMutex.withLock {
                if (takServer.hasConnections()) {
                    takServer.broadcast(cotMessage)
                } else {
                    // Evict expired entries
                    val cutoff = Clock.System.now() - OFFLINE_QUEUE_TTL
                    while (offlineQueue.isNotEmpty() && offlineQueue.first().enqueuedAt < cutoff) {
                        offlineQueue.removeFirst()
                    }
                    // Cap size to prevent unbounded growth
                    if (offlineQueue.size >= OFFLINE_QUEUE_MAX_SIZE) {
                        offlineQueue.removeFirst()
                    }
                    offlineQueue.addLast(QueuedMessage(cotMessage, Clock.System.now()))
                }
            }
        }
    }

    override fun broadcastRawXml(xml: String) {
        if (!isRunning.value) return
        scope?.launch { takServer.broadcastRawXml(xml) }
    }

    /**
     * Drain any queued messages to the newly connected TAK client. Called by the server when a TAK client connects
     * (Connected event).
     */
    internal fun drainOfflineQueue() {
        // The authenticated connection is already registered when this callback fires.
        // The owner may still be publishing readiness or starting the secondary listener.
        scope?.launch {
            val messages = offlineQueueMutex.withLock {
                if (!takServer.hasConnections()) return@launch
                val cutoff = Clock.System.now() - OFFLINE_QUEUE_TTL
                val valid = offlineQueue.filter { it.enqueuedAt >= cutoff }.map { it.cotMessage }
                offlineQueue.clear()
                valid
            }
            if (messages.isNotEmpty()) {
                Logger.i { "Draining ${messages.size} queued message(s) to reconnected TAK client" }
                messages.forEach { takServer.broadcast(it) }
            }
        }
    }
}
