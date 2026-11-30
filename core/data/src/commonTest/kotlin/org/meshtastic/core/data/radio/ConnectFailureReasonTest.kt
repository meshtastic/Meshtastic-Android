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
package org.meshtastic.core.data.radio

import org.meshtastic.core.repository.TransportDisconnectReason
import kotlin.test.Test
import kotlin.test.assertEquals

// A browser closes every failed WebSocket connect with 1006 and no reason (Chrome 158, measured against an untrusted
// certificate, a plain listener, a raw TCP port and a blocked ws://), and the SDK records it with no close code, so
// the URL picks the advice.
class ConnectFailureReasonTest {

    @Test
    fun `a browser's connect to port 4403 names the raw TCP API`() {
        assertEquals(
            TransportDisconnectReason.WebSocketRawTcpPort,
            connectFailureReason("wss://192.168.178.40:4403/api/v1/ws", BrowserPage.Https),
        )
        assertEquals(
            TransportDisconnectReason.WebSocketConnectFailed,
            connectFailureReason("ws://192.168.178.40:4403/api/v1/ws", null),
        )
    }

    @Test
    fun `a browser's failed wss connect points at the certificate`() {
        assertEquals(
            TransportDisconnectReason.WebSocketBrowserTlsFailed,
            connectFailureReason("wss://192.168.178.40:9443/api/v1/ws", BrowserPage.Https),
        )
        assertEquals(
            TransportDisconnectReason.WebSocketConnectFailed,
            connectFailureReason("wss://192.168.178.40:9443/api/v1/ws", null),
        )
    }

    // The SDK reads a browser's wss failure as an untrusted certificate too, and the app's ws:// advice is wrong there.
    @Test
    fun `the SDK's untrusted certificate reading keeps the ws advice off the web`() {
        assertEquals(
            TransportDisconnectReason.WebSocketBrowserTlsFailed,
            connectFailureReason("wss://192.168.178.40:9443/api/v1/ws", BrowserPage.Https, tlsUntrusted = true),
        )
        assertEquals(
            TransportDisconnectReason.WebSocketTlsFailed,
            connectFailureReason("wss://192.168.178.40:9443/api/v1/ws", null, tlsUntrusted = true),
        )
    }

    @Test
    fun `a browser's failed ws connect from a secure page to another host names the block`() {
        assertEquals(
            TransportDisconnectReason.WebSocketBrowserInsecureBlocked,
            connectFailureReason("ws://192.168.178.40:9080/api/v1/ws", BrowserPage.Https),
        )
        assertEquals(
            TransportDisconnectReason.WebSocketConnectFailed,
            connectFailureReason("ws://127.0.0.1:9080/api/v1/ws", BrowserPage.Https),
        )
        assertEquals(
            TransportDisconnectReason.WebSocketBrowserInsecureBlocked,
            connectFailureReason("ws://127.example.com/api/v1/ws", BrowserPage.Https),
        )
        listOf("ws://localhost:9080", "ws://node.localhost:9080", "ws://[::1]:9080").forEach { url ->
            assertEquals(TransportDisconnectReason.WebSocketConnectFailed, connectFailureReason(url, BrowserPage.Https))
        }
        assertEquals(
            TransportDisconnectReason.WebSocketConnectFailed,
            connectFailureReason("ws://192.168.178.40:9080/api/v1/ws", BrowserPage.Http),
        )
    }
}
