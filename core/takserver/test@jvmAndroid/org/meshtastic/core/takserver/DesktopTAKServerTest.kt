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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.TakCertificateMaterial
import org.meshtastic.core.repository.TakCertificateStore
import org.meshtastic.core.takserver.marti.MartiApi
import org.meshtastic.core.testing.support.runRealTimeTest
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

class DesktopTAKServerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dispatchers = CoroutineDispatchers(io = Dispatchers.IO, main = Dispatchers.IO, default = Dispatchers.IO)

    private companion object {
        val initial by lazy { TakCertificateGenerator.generate() }
        val replacement by lazy { TakCertificateGenerator.generate() }
    }

    private var emptyStore = false
    private var generating: () -> Unit = {}
    private var saving: () -> Unit = {}
    private var saved: () -> Unit = {}
    private var material = initial
    private val manager =
        TakCertificateManager(
            object : TakCertificateStore {
                override fun load(): TakCertificateMaterial? = if (emptyStore) null else material

                override fun save(material: TakCertificateMaterial) {
                    saving()
                    this@DesktopTAKServerTest.material = material
                    saved()
                }

                override fun clear() = Unit
            },
            generate = {
                generating()
                replacement
            },
        )
    private val server = TAKServerJvm(dispatchers, manager, port = 0, martiPort = 0)
    private val app = TAKServerManagerImpl(server)
    private val port
        get() = checkNotNull(server.martiAddress).port

    private suspend fun start() {
        app.start(scope)
        until { app.isRunning.value || app.hasStartError.value }
        assertTrue(app.isRunning.value)
    }

    private val path = "/Marti/api/missions"

    @AfterTest
    fun tearDown() {
        app.stop()
        scope.cancel()
    }

    private fun context(
        identity: TakCertificateMaterial? = material,
        trust: TakCertificateMaterial = material,
    ): SSLContext {
        val keys = identity?.let {
            val pw = it.password.toCharArray()
            val store = KeyStore.getInstance("PKCS12").apply { load(it.clientP12.inputStream(), pw) }
            KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, pw) }.keyManagers
        }
        val ca =
            KeyStore.getInstance("PKCS12").apply {
                load(trust.truststoreP12.inputStream(), trust.password.toCharArray())
            }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ca) }
        return SSLContext.getInstance("TLS").apply { init(keys, tm.trustManagers, null) }
    }

    private fun SSLContext.connect(target: Int = port, host: String = "127.0.0.1"): SSLSocket =
        (socketFactory.createSocket(Socket("127.0.0.1", target), host, target, true) as SSLSocket).apply {
            soTimeout = 5000
            sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        }

    private fun SSLContext.exchange(line: String, fields: String = "Host: localhost\r\n"): String = connect().use {
        it.outputStream.write("$line\r\n$fields\r\n".encodeToByteArray())
        it.inputStream.readBytes().decodeToString()
    }

    @Test
    fun provisionedClientWorksOnBothPortsWithoutReissuingCertificates() = runRealTimeTest(2.minutes) {
        generating = { error("Unexpected certificate generation") }
        saving = { error("Unexpected certificate replacement") }
        val client = context()
        repeat(2) {
            start()
            client.connect(checkNotNull(server.boundPort)).use { it.startHandshake() }
            assertTrue(client.exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
            app.stop()
            assertNull(server.martiAddress)
            assertNull(server.boundPort)
        }
    }

    @Test
    fun discoveryPreservesHttpMetadataAndBody() = runRealTimeTest(2.minutes) {
        start()
        val client = context()
        val paths = listOf("clientEndPoints?secAgo=60", "missions", "unknown")
        for (suffix in paths) {
            for (method in listOf("GET", "HEAD", "POST")) {
                val target = "/Marti/api/$suffix"
                val expected = MartiApi.handle(method, target)
                val raw = client.exchange("$method $target HTTP/1.1")
                val headers = raw.substringBefore("\r\n\r\n").lines()
                assertEquals("HTTP/1.1 ${expected.status.value} ${expected.status.description}", headers.first())
                fun header(name: String) = headers.singleOrNull { it.startsWith("$name: ") }?.substringAfter(": ")
                assertEquals(expected.contentType, header("Content-Type"))
                assertEquals(expected.contentLength?.toString(), header("Content-Length"))
                assertEquals(expected.allow, header("Allow"))
                assertEquals(expected.body.orEmpty(), raw.substringAfter("\r\n\r\n"))
            }
        }
    }

    @Test
    fun malformedOrAmbiguousRequestsFailClosed() = runRealTimeTest(2.minutes) {
        start()
        val client = context()
        for (
        fields in
        listOf(
            "",
            "Host: localhost:\r\n",
            "Host: localhost\r\nHost: localhost\r\n",
            "Host: localhost\r\nContent-Length: 1\r\n",
            "Host: localhost\r\nTransfer-Encoding: chunked\r\n",
            "Host: localhost\r\nBad : field\r\n",
            "Host: localhost\r\nX: ${"a".repeat(16400)}\r\n",
        )
        ) {
            assertTrue(client.exchange("GET $path HTTP/1.1", fields).startsWith("HTTP/1.1 400"))
        }
        for (target in listOf("http://localhost$path", "$path?x=%", "$path#bad", "$path space")) {
            assertTrue(client.exchange("GET $target HTTP/1.1").startsWith("HTTP/1.1 400"))
        }
    }

    @Test
    fun mutualAuthenticationAndRotation() = runRealTimeTest(2.minutes) {
        start()
        val old = material
        val other = replacement
        val request = "GET $path HTTP/1.1"
        for (client in listOf(context(null), context(other), context(trust = other))) {
            assertFailsWith<IOException> { client.exchange(request) }
        }
        context().connect(host = "localhost").use { it.startHandshake() }
        context().connect().use {
            it.startHandshake()
            server.certificates.regenerate().getOrThrow()
            try {
                assertEquals(-1, it.inputStream.read())
            } catch (_: java.net.SocketException) {
                // A reset is also a closed connection. A read timeout must fail this test.
            }
        }
        assertFailsWith<IOException> { context(old).exchange(request) }
        val cotPort = checkNotNull(server.boundPort)
        assertFailsWith<IOException> {
            context(old).connect(cotPort).use {
                it.startHandshake()
                it.inputStream.read()
            }
        }
        context().connect(cotPort).use { it.startHandshake() }
        assertTrue(context().exchange(request).startsWith("HTTP/1.1 200"))
    }

    @Test
    fun staleTlsContextCannotAuthorizeRetiredLeaf() = runRealTimeTest(2.minutes) {
        start()
        val old = context()
        // Deliberately bypass the restart to isolate the issued-leaf check from CA validation.
        manager.regenerate()
        old.connect().use { socket ->
            socket.startHandshake()
            assertEquals(-1, socket.inputStream.read())
        }
    }

    @Test
    fun loopbackLifecycleAndScopeShutdown() = runRealTimeTest(2.minutes) {
        start()
        val first = port
        assertEquals("127.0.0.1", server.martiAddress?.address?.hostAddress)
        start()
        assertEquals(first, port)
        app.stop()
        app.stop()
        assertNull(server.martiAddress)
        assertNull(server.boundPort)
        assertMartiPortReleased(first)
        start()
        val last = port
        scope.cancel()
        withTimeout(5000) { scope.coroutineContext.job.join() }
        assertNull(server.martiAddress)
        assertNull(server.boundPort)
        assertMartiPortReleased(last)
    }

    @Test
    fun conflictLeavesCotPingAndScheduledHeartbeatOperational() = runRealTimeTest(2.minutes) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { busy ->
            val fixed = TAKServerJvm(dispatchers, manager, port = 0, martiPort = busy.localPort)
            val owner = TAKServerManagerImpl(fixed)
            try {
                owner.start(scope)
                until { owner.isRunning.value || owner.hasStartError.value }
                assertTrue(owner.isRunning.value)
                assertNull(fixed.martiAddress)
                context().connect(checkNotNull(fixed.boundPort)).use {
                    it.soTimeout = 15000
                    it.outputStream.write(
                        "<event uid=\"ping\" type=\"t-x-c-t\"><detail/></event>".encodeToByteArray(),
                    )
                    val input = it.inputStream.bufferedReader()
                    for (expected in listOf("t-x-takp-v", "t-x-c-t-r", "t-x-c-t-r")) {
                        val event = StringBuilder()
                        while (!event.endsWith("</event>")) {
                            val ch = input.read()
                            check(ch >= 0)
                            event.append(ch.toChar())
                        }
                        assertTrue(event.contains(expected))
                    }
                }
            } finally {
                owner.stop()
            }
        }
    }

    private suspend fun until(condition: () -> Boolean) = withTimeout(15000) {
        while (!condition()) delay(10)
    }

    private fun assertMartiPortReleased(port: Int) {
        ServerSocket().use {
            it.reuseAddress = true
            it.bind(InetSocketAddress("127.0.0.1", port))
        }
        assertFailsWith<IOException> { Socket("127.0.0.1", port).close() }
    }

    private class Gate {
        private val entered = CountDownLatch(1)
        private val release = CountDownLatch(1)

        fun pause() {
            entered.countDown()
            check(release.await(30, TimeUnit.SECONDS))
        }

        suspend fun during(block: suspend () -> Unit) {
            try {
                assertTrue(entered.await(30, TimeUnit.SECONDS))
                block()
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun stopDuringInitialGeneration() = runRealTimeTest(2.minutes) {
        val gate = Gate()
        emptyStore = true
        generating = gate::pause
        val starting = async(Dispatchers.IO) { server.start(scope) }
        gate.during { app.stop() }
        assertTrue(starting.await().isFailure)
        assertNull(server.boundPort)
        assertNull(server.martiAddress)
    }

    @Test
    fun disableDuringRegenerationWins() = runRealTimeTest(2.minutes) {
        start()
        val gate = Gate()
        saving = gate::pause
        val rotating = async(Dispatchers.IO) { server.certificates.regenerate() }
        gate.during { app.stop() }
        rotating.await().getOrThrow()
        assertNull(server.boundPort)
        assertNull(server.martiAddress)
    }

    @Test
    fun cancellationAfterPersistenceRetiresBothSockets() = runRealTimeTest(2.minutes) {
        start()
        val gate = Gate()
        saved = gate::pause
        val rotating = async(Dispatchers.IO) { server.certificates.regenerate() }
        gate.during { rotating.cancel() }
        rotating.join()
        assertTrue(rotating.isCancelled)
        assertTrue(material === replacement)
        assertFailsWith<IOException> { context(initial).exchange("GET $path HTTP/1.1") }
        context().connect(checkNotNull(server.boundPort)).use { it.startHandshake() }
        assertTrue(context().exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
    }

    @Test
    fun failedIssuanceAndPersistencePreserveBothListeners() = runRealTimeTest(2.minutes) {
        start()
        val original = checkNotNull(server.boundPort)
        val oldPort = port
        val client = context()
        client.connect(original).use { cot ->
            cot.startHandshake()
            until { server.connectionCount.value == 1 }
            generating = { throw IOException("generation failed") }
            assertTrue(server.certificates.regenerate().isFailure)
            assertTrue(client.exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
            generating = {}
            saving = { throw IOException("disk full") }
            assertTrue(server.certificates.regenerate().isFailure)
            assertEquals(original, server.boundPort)
            assertEquals(oldPort, port)
            assertEquals(1, server.connectionCount.value)
            assertTrue(client.exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
            client.connect(original).use { it.startHandshake() }
        }
    }

    @Test
    fun restartAfterStopWhileRotationIsPending() = runRealTimeTest(2.minutes) {
        start()
        val gate = Gate()
        saving = gate::pause
        val rotating = async(Dispatchers.IO) { server.certificates.regenerate() }
        gate.during {
            app.stop()
            app.start(scope)
        }
        rotating.await().getOrThrow()
        until { app.isRunning.value }
        assertTrue(context().exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
    }

    @Test
    fun workersRetryAcceptAndRecoverAfterEightStalledHandshakes() = runRealTimeTest(2.minutes) {
        val attempts = AtomicInteger()
        val socket =
            object : ServerSocket() {
                override fun accept(): Socket {
                    if (attempts.incrementAndGet() <= 16) throw IOException("transient accept failure")
                    return super.accept()
                }
            }
        val listener = MartiListener(manager, manager.getOrCreate(), socket)
        val clients = mutableListOf<Socket>()
        try {
            listener.start(0)
            val target = checkNotNull(listener.address).port
            repeat(8) { clients += Socket("127.0.0.1", target) }
            until { listener.pendingTimeouts == 8 }
            assertEquals(8, listener.capacity)
            assertTrue(attempts.get() >= 24)
            until { listener.pendingTimeouts == 0 }
            context().connect(target).use { it.startHandshake() }
            until { listener.pendingTimeouts == 0 }
        } finally {
            clients.forEach { it.close() }
            listener.close()
        }
        until { listener.capacity == 0 }
        assertEquals(0, listener.pendingTimeouts)
    }

    @Test
    fun incompleteHeadersAndTrickledInputReachSeparateDeadlines() = runRealTimeTest(2.minutes) {
        start()
        val client = context()
        client.connect().use { idle ->
            client.connect().use { slow ->
                val start = TimeSource.Monotonic.markNow()
                for (socket in listOf(idle, slow)) {
                    socket.soTimeout = 15000
                    socket.outputStream.write("GET $path HTTP/1.1\r\nX: ".encodeToByteArray())
                }
                val sender =
                    launch(Dispatchers.IO) {
                        try {
                            while (isActive) {
                                delay(1000)
                                slow.outputStream.write('a'.code)
                            }
                        } catch (_: IOException) {
                            // The overall deadline closes the socket even while input is arriving.
                        }
                    }
                try {
                    assertClosed(idle)
                    assertTrue(start.elapsedNow().inWholeSeconds < 9)
                    assertClosed(slow)
                    assertTrue(start.elapsedNow().inWholeSeconds in 9..14)
                } finally {
                    sender.cancel()
                }
            }
        }
        assertTrue(client.exchange("GET $path HTTP/1.1").startsWith("HTTP/1.1 200"))
    }

    private fun assertClosed(socket: Socket) {
        try {
            assertEquals(-1, socket.inputStream.read())
        } catch (_: java.net.SocketException) {
            // A reset also proves closure. SocketTimeoutException must escape.
        }
    }

    @Test
    fun issuedLeafOutsideValidityWindowCannotDispatch() = runRealTimeTest(2.minutes) {
        val identity = manager.getOrCreate()
        val leaf = identity.clientCertificate
        val client = context()
        for (
        instant in
        listOf(leaf.notBefore.toInstant().minusSeconds(1), leaf.notAfter.toInstant().plusSeconds(1))
        ) {
            val clock = java.time.Clock.fixed(instant, java.time.ZoneOffset.UTC)
            val listener = MartiListener(manager, identity, clock = clock)
            try {
                listener.start(0)
                client.connect(checkNotNull(listener.address).port).use { socket ->
                    socket.startHandshake()
                    assertClosed(socket)
                }
            } finally {
                listener.close()
            }
        }
    }
}
