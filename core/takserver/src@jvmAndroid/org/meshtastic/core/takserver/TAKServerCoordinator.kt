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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.meshtastic.core.di.CoroutineDispatchers
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class TAKServerCoordinator(
    private val cot: TAKServerJvm,
    private val dispatchers: CoroutineDispatchers,
    private val manager: TakCertificateManager,
    private val marti: MartiTransport? = null,
) : TAKServer,
    TransportStatus {
    override val connectionCount
        get() = cot.connectionCount

    override val rejectedConnectionCount
        get() = cot.rejectedConnectionCount

    override var onMessage by cot::onMessage
    override var onClientConnected by cot::onClientConnected

    override suspend fun broadcast(cotMessage: CoTMessage) = cot.broadcast(cotMessage)

    override suspend fun broadcastRawXml(xml: String) = cot.broadcastRawXml(xml)

    override suspend fun hasConnections() = cot.hasConnections()

    private val owner =
        TransportOwner(dispatchers) { token ->
            sockets.withLock { if (running === token) closeBoth() }
        }
    override val cotRunning
        get() = owner.cotRunning

    override val hasTransportError
        get() = owner.hasTransportError

    override val martiDegraded
        get() = owner.martiDegraded

    override fun stop() {
        owner.stop()
        // A concurrent start may already have bound a newer generation.
        sockets.withLock { running?.let { if (!owner.current(it)) closeBoth() } }
    }

    // Serialize PKI changes with starts. Shutdown can still close sockets during slow storage operations.
    private val operations = Mutex()
    private val sockets = ReentrantLock()
    private var running: Generation? = null
    private var rotationPending = false

    private var listener: AutoCloseable? = null

    @Volatile private var binding: Any? = null

    override suspend fun start(scope: CoroutineScope): Result<Unit> {
        val token = owner.enable(scope)
        return withContext(dispatchers.io) {
            operations.withLock {
                if (!owner.current(token)) return@withLock superseded()
                val identity =
                    loadIdentity(false).getOrElse {
                        owner.report(token, false, true)
                        return@withLock Result.failure(it)
                    }
                resume(token, identity)
            }
        }
    }

    private suspend fun resume(token: Generation, identity: TakCertificateManager.Loaded): Result<Unit> {
        val context = currentCoroutineContext()
        return sockets.withLock {
            context.ensureActive()
            if (!owner.current(token)) return@withLock superseded()
            if (running !== token && running != null) closeBoth()
            running = token
            val result = cot.start(token.scope, identity) { owner.current(token) }
            owner.report(token, result.isSuccess, result.isFailure)
            val identityReady = !rotationPending && !token.rotationFailed
            if (result.isSuccess && owner.current(token) && identityReady && marti != null) {
                if (synchronized(owner) { binding == null }) {
                    closeMarti()
                    startMarti(token, identity, marti)
                }
            }
            synchronized(owner) {
                owner.reportMarti(token, result.isSuccess && marti != null && binding == null)
            }
            if (owner.current(token)) {
                result
            } else {
                closeBoth()
                superseded()
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startMarti(token: Generation, identity: TakCertificateManager.Loaded, transport: MartiTransport) {
        // A retired listener's failure notification must not invalidate a replacement in the same scope.
        val attempt = Any()
        synchronized(owner) { binding = attempt }
        try {
            listener =
                transport.start(identity, { owner.current(token) && binding === attempt }) {
                    synchronized(owner) {
                        if (binding === attempt) {
                            binding = null
                            owner.reportMarti(token, true)
                        }
                    }
                }
        } catch (e: CancellationException) {
            closeMarti()
            throw e
        } catch (e: Exception) {
            closeMarti()
            Logger.e { "Marti HTTPS unavailable. CoT remains enabled." }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun closeMarti() {
        synchronized(owner) { binding = null }
        val retired = listener
        listener = null
        try {
            retired?.close()
        } catch (e: Exception) {
            Logger.w { "Marti transport cleanup failed (${e::class.simpleName})" }
        }
    }

    private fun closeBoth() {
        running = null
        try {
            closeMarti()
        } finally {
            cot.stop()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun loadIdentity(replace: Boolean): Result<TakCertificateManager.Loaded> = try {
        Result.success(if (replace) manager.regenerate() else manager.getOrCreate())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e { "TAK certificate loading, issuance or persistence failed" }
        Result.failure(e)
    }

    // The coordinator owns both transports across PKI replacement.
    override val certificates: TakCertificateProvider =
        object : TakCertificateProvider {
            @Suppress("TooGenericExceptionCaught")
            override suspend fun dataPackageCredentials(): TakDataPackageCredentials? = try {
                withContext(dispatchers.io) {
                    val material = manager.getOrCreate().material
                    TakDataPackageCredentials(
                        clientP12 = material.clientP12,
                        truststoreP12 = material.truststoreP12,
                        password = material.password,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "TAK: could not load certificates for the data package" }
                null
            }

            override suspend fun regenerate(): Result<Unit> {
                val token = owner.requested
                return withContext(dispatchers.io) {
                    operations.withLock { if (owner.requested === token) rotate(token) else superseded() }
                }
            }
        }

    private suspend fun rotate(token: Generation?): Result<Unit> {
        rotationPending = true
        token?.rotationFailed = false
        sockets.withLock { closeMarti() }
        val identity =
            loadIdentity(true).getOrElse {
                // Keep HTTPS closed for this generation. A fresh start may reuse the unchanged cached identity.
                token?.rotationFailed = true
                rotationPending = false
                if (token != null && marti != null) owner.reportMarti(token, cotRunning.value)
                return Result.failure(it)
            }
        val currentOperation = currentCoroutineContext()
        // Once persisted, retire every old connection even if the requesting coroutine was cancelled.
        sockets.withLock {
            closeBoth()
            rotationPending = false
            if (token != null) owner.report(token, false, !currentOperation.isActive)
        }
        currentOperation.ensureActive()
        return if (token == null || !owner.current(token)) {
            Result.success(Unit)
        } else {
            resume(token, identity).onFailure { Logger.e { "TAK certificates replaced but CoT did not resume" } }
        }
    }
}

private fun superseded() = Result.failure<Unit>(IllegalStateException("TAK operation superseded"))

// Each enable interval owns a distinct token, even when a caller reuses its scope.
private class Generation(val scope: CoroutineScope) {
    var cleanup: Job? = null
    var rotationFailed = false
}

/** Invalidates ownership synchronously. Binding, PKI and teardown never hold this monitor. */
private class TransportOwner(
    private val dispatchers: CoroutineDispatchers,
    private val retire: suspend (Generation) -> Unit,
) : TransportStatus {
    override val cotRunning = MutableStateFlow(false)
    override val hasTransportError = MutableStateFlow(false)
    override val martiDegraded = MutableStateFlow(false)

    @Volatile
    var requested: Generation? = null
        private set

    fun report(token: Generation, active: Boolean, error: Boolean) = synchronized(this@TransportOwner) {
        if (current(token)) {
            if (!active) martiDegraded.value = false
            hasTransportError.value = error
            cotRunning.value = active
        }
    }

    fun reportMarti(token: Generation, degraded: Boolean) = synchronized(this@TransportOwner) {
        if (current(token)) martiDegraded.value = degraded
    }

    private fun clearOwner() {
        martiDegraded.value = false
        requested = null
        cotRunning.value = false
        hasTransportError.value = false
    }

    fun current(token: Generation) = requested === token && token.scope.isActive

    fun enable(scope: CoroutineScope): Generation {
        scope.coroutineContext.ensureActive()
        val token =
            synchronized(this) {
                val existing = requested
                if (existing != null && existing.scope.isActive) return existing
                Generation(scope).also { requested = it }
            }
        // A cancelled scope can retire inline and acquire sockets. Never launch under the owner monitor.
        val cleanup =
            scope.launch(dispatchers.io, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    synchronized(this@TransportOwner) { if (requested === token) clearOwner() }
                    withContext(NonCancellable + dispatchers.io) { retire(token) }
                }
            }
        // Stop or replacement may have won the race before cleanup was registered.
        val superseded =
            synchronized(this) {
                token.cleanup = cleanup
                requested !== token
            }
        if (superseded) cleanup.cancel()
        return token
    }

    fun stop() {
        val previous = synchronized(this@TransportOwner) { requested.also { clearOwner() } }
        previous?.cleanup?.cancel()
    }
}
