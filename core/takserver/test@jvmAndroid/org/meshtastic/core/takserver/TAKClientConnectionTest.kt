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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.meshtastic.core.repository.TakCertificateMaterial
import org.meshtastic.core.repository.TakCertificateStore
import org.meshtastic.core.testing.support.runRealTimeTest
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class TAKClientConnectionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterTest fun tearDown() = scope.cancel()

    @Test
    fun protocolAnnouncementComesFirstThenEventsInTheOrderTheyWereSent() = runRealTimeTest {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            Socket(listener.inetAddress, listener.localPort).use { client ->
                client.soTimeout = 15_000
                val connection =
                    TAKClientConnection(
                        socket = listener.accept(),
                        clientInfo = TAKClientInfo(id = "test", endpoint = "loopback"),
                        onEvent = {},
                        scope = scope,
                        ioDispatcher = Dispatchers.IO,
                    )
                // The server lists a connection for broadcasts before it starts it.
                connection.sendRawXml(event(0))
                connection.start()
                for (n in 1 until EVENTS) connection.sendRawXml(event(n))

                val input = client.getInputStream().bufferedReader()
                assertContains(input.readEvent(), "t-x-takp-v")
                assertEquals(List(EVENTS) { event(it) }, List(EVENTS) { input.readEvent() })
                connection.close()
            }
        }
    }

    @Test
    fun clientThatStopsReadingIsDroppedWithoutBlockingTheSender() = runRealTimeTest(1.minutes) {
        val material = TakCertificateGenerator.generate()
        val store =
            object : TakCertificateStore {
                override fun load() = material

                override fun save(material: TakCertificateMaterial) = Unit

                override fun clear() = Unit
            }
        val tls = TakCertificateManager(store).getOrCreate().sslContext
        tls.serverSocketFactory.createServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            (tls.socketFactory.createSocket(listener.inetAddress, listener.localPort) as SSLSocket).use { client ->
                val accepted = listener.accept()
                val handshake = async(Dispatchers.IO) { client.startHandshake() }
                (accepted as SSLSocket).startHandshake()
                handshake.await()

                val dropped = CompletableDeferred<TAKConnectionEvent>()
                val connection =
                    TAKClientConnection(
                        socket = accepted,
                        clientInfo = TAKClientInfo(id = "stalled", endpoint = "loopback"),
                        onEvent = { if (it is TAKConnectionEvent.Error) dropped.complete(it) },
                        scope = scope,
                        ioDispatcher = Dispatchers.IO,
                        maxQueuedEvents = 4,
                    )
                connection.start()
                val xml = event(0).padEnd(256 * 1024)
                val sender = scope.async {
                    while (!dropped.isCompleted) {
                        connection.sendRawXml(xml)
                        delay(5)
                    }
                }

                withTimeout(20.seconds) { sender.await() }
                assertTrue(accepted.isClosed)
            }
        }
    }

    private fun event(n: Int) = """<event uid="$n"></event>"""

    private fun java.io.Reader.readEvent(): String {
        val event = StringBuilder()
        while (!event.endsWith("</event>")) {
            val ch = read()
            check(ch >= 0) { "stream ended after: $event" }
            event.append(ch.toChar())
        }
        return event.toString()
    }

    private companion object {
        const val EVENTS = 300
    }
}
