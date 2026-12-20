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
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantReadWriteLock
import javax.net.ssl.SSLSocket
import kotlin.concurrent.read
import kotlin.concurrent.thread
import kotlin.concurrent.write
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private const val WORKERS = 8
private val CONNECTION_LIMIT = 10.seconds

// Shared streak across the pool. A successful accept resets it for every worker.
private const val MAX_ACCEPT_FAILURES = WORKERS * 8
private const val FIRST_RETRY_MS = 50L
private const val MAX_RETRY_MS = 2000L
private const val IDLE_MS = 5000

/** Only the JSSE wrapper reads or writes. Closing the underlying socket also interrupts stalled TLS writes. */
internal class MartiListener(
    private val manager: TakCertificateManager,
    private val identity: TakCertificateManager.Loaded,
    private val server: ServerSocket = ServerSocket(),
    private val clock: java.time.Clock = java.time.Clock.systemUTC(),
    private val unavailable: () -> Unit = {},
    private val enabled: () -> Boolean = { true },
) {
    private val workers = AtomicInteger()
    private val acceptFailures = AtomicInteger()
    internal val capacity
        get() = workers.get()

    internal val pendingTimeouts
        get() = deadlines.queue.size

    private val stopped = java.util.concurrent.CountDownLatch(1)
    private val accepts = ReentrantReadWriteLock()
    private val active = mutableSetOf<Socket>()
    private val deadlines =
        ScheduledThreadPoolExecutor(1) { task -> Thread(task, "Marti timeout").apply { isDaemon = true } }
            .apply { removeOnCancelPolicy = true }
    private val shutdown = Thread({ close() }, "Marti shutdown")

    val address
        get() = if (server.isClosed) null else server.localSocketAddress as? InetSocketAddress

    fun start(port: Int) {
        server.reuseAddress = true
        server.bind(InetSocketAddress("127.0.0.1", port), WORKERS)
        Runtime.getRuntime().addShutdownHook(shutdown)
        repeat(WORKERS) { thread(name = "Marti HTTPS", isDaemon = true) { worker() } }
        Logger.i { "Marti HTTPS listening on 127.0.0.1:${server.localPort} (mTLS)" }
    }

    private fun worker() {
        workers.incrementAndGet()
        try {
            acceptLoop()
        } finally {
            val remaining = workers.decrementAndGet()
            if (!server.isClosed) {
                Logger.e { "Marti worker exited unexpectedly, $remaining workers remaining" }
                if (remaining == 0) {
                    close()
                    unavailable()
                }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun acceptLoop() {
        var backoff = FIRST_RETRY_MS
        while (!server.isClosed) {
            val socket =
                try {
                    accepts.read { server.accept() }
                } catch (_: IOException) {
                    if (server.isClosed || acceptLimitReached()) return
                    Logger.w { "Marti accept failed, retrying in $backoff ms" }
                    if (stopped.await(backoff, TimeUnit.MILLISECONDS)) return
                    backoff = (backoff * 2).coerceAtMost(MAX_RETRY_MS)
                    continue
                }
            acceptFailures.set(0)
            val deadline = TimeSource.Monotonic.markNow() + CONNECTION_LIMIT
            backoff = FIRST_RETRY_MS
            try {
                socket.use { serve(it, deadline) }
            } catch (_: Exception) {
                // Handshake rejection, invalid input or disconnect. Never log request or certificate data.
            } finally {
                synchronized(active) { active.remove(socket) }
            }
        }
    }

    private fun acceptLimitReached(): Boolean {
        if (acceptFailures.incrementAndGet() != MAX_ACCEPT_FAILURES) return false
        Logger.e { "Marti HTTPS unavailable after repeated accept failures" }
        try {
            close()
        } finally {
            unavailable()
        }
        return true
    }

    private fun serve(raw: Socket, deadline: kotlin.time.TimeMark) {
        synchronized(active) {
            if (server.isClosed || !raw.inetAddress.isLoopbackAddress) return
            active.add(raw)
        }
        val timeout =
            deadlines.schedule({ raw.close() }, (-deadline.elapsedNow()).inWholeNanoseconds, TimeUnit.NANOSECONDS)
        try {
            val socket = identity.sslContext.socketFactory.createSocket(raw, null, raw.port, true) as SSLSocket
            socket.use { tls ->
                tls.useClientMode = false
                tls.enabledProtocols =
                    tls.supportedProtocols.filter { it == "TLSv1.2" || it == "TLSv1.3" }.toTypedArray()
                tls.needClientAuth = true
                tls.soTimeout = IDLE_MS
                tls.startHandshake()
                if (!authorized(tls)) return
                val request = tls.inputStream.readMartiRequest()
                val response =
                    dispatchMarti(request) {
                        enabled() && !server.isClosed && deadline.hasNotPassedNow() && authorized(tls)
                    }
                        ?.wireBytes()
                if (response != null && enabled() && !server.isClosed && deadline.hasNotPassedNow()) {
                    tls.outputStream.write(response)
                }
            }
        } finally {
            timeout.cancel(false)
        }
    }

    private fun authorized(socket: SSLSocket): Boolean =
        manager.authorizeClient(socket.session.peerCertificates.firstOrNull(), java.util.Date.from(clock.instant()))

    fun close() {
        synchronized(active) {
            runCatching { server.close() }.onFailure { Logger.w { "Marti socket close failed" } }
            active.forEach { socket ->
                runCatching { socket.close() }.onFailure { Logger.w { "Marti client close failed" } }
            }
        }
        // close() wakes acceptors, but the OS may retain the port until the last accept returns.
        // Wait only for accept calls, outside active and before a replacement can bind.
        accepts.write { Unit }
        stopped.countDown()
        deadlines.shutdownNow()
        try {
            Runtime.getRuntime().removeShutdownHook(shutdown)
        } catch (_: IllegalStateException) {
            // JVM shutdown is already in progress.
        }
    }
}
