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
package org.meshtastic.core.model.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WebSocketUrlTest {

    @Test
    fun `a URL with a path is kept as written`() {
        assertEquals("ws://192.168.1.20/api/v1/ws", normalizeWebSocketUrl("ws://192.168.1.20/api/v1/ws"))
        assertEquals(
            "wss://meshtastic.local:9443/proxy/ws",
            normalizeWebSocketUrl(" wss://meshtastic.local:9443/proxy/ws "),
        )
    }

    @Test
    fun `an empty or root path becomes the firmware endpoint`() {
        assertEquals("ws://[fe80::1]:8080/api/v1/ws", normalizeWebSocketUrl("ws://[fe80::1]:8080"))
        assertEquals("ws://192.168.1.20/api/v1/ws", normalizeWebSocketUrl("ws://192.168.1.20/"))
    }

    @Test
    fun `a query follows the path and does not stop the root path defaulting`() {
        assertEquals("ws://host/api/v1/ws?token=abc", normalizeWebSocketUrl("ws://host/?token=abc"))
        assertEquals("ws://host/api/v1/ws?token=abc", normalizeWebSocketUrl("ws://host?token=abc"))
        assertEquals("ws://host:8080/proxy/ws?token=abc", normalizeWebSocketUrl("ws://host:8080/proxy/ws?token=abc"))
    }

    @Test
    fun `the scheme matches in any case and is lowercased`() {
        assertEquals("wss://host/api/v1/ws", normalizeWebSocketUrl("WSS://host/api/v1/ws"))
        assertEquals("ws://host:8080/api/v1/ws", normalizeWebSocketUrl("Ws://Host:8080"))
    }

    @Test
    fun `the host is lowercased including a bracketed IPv6 literal`() {
        assertEquals("ws://node.local/api/v1/ws", normalizeWebSocketUrl("ws://Node.LOCAL"))
        assertEquals("ws://[fe80::abcd]:8080/api/v1/ws", normalizeWebSocketUrl("ws://[FE80::ABCD]:8080"))
    }

    @Test
    fun `an IPv6 zone identifier keeps its case`() {
        assertEquals("ws://[fe80::abcd%25Wlan0]/api/v1/ws", normalizeWebSocketUrl("ws://[FE80::ABCD%25Wlan0]"))
        assertEquals("ws://[fe80::1%Eth0]:8080/api/v1/ws", normalizeWebSocketUrl("WS://[FE80::1%Eth0]:8080"))
    }

    @Test
    fun `an explicit default port is dropped`() {
        assertEquals("ws://node.local/api/v1/ws", normalizeWebSocketUrl("ws://node.local:80"))
        assertEquals("wss://node.local/api/v1/ws", normalizeWebSocketUrl("wss://node.local:443"))
        assertEquals("ws://[fe80::1]/api/v1/ws", normalizeWebSocketUrl("ws://[fe80::1]:80"))
        assertEquals("ws://node.local/proxy/ws?a=1", normalizeWebSocketUrl("ws://node.local:80/proxy/ws?a=1"))
    }

    @Test
    fun `a port that is not the scheme default is kept`() {
        assertEquals("ws://node.local:443/api/v1/ws", normalizeWebSocketUrl("ws://node.local:443"))
        assertEquals("wss://node.local:80/api/v1/ws", normalizeWebSocketUrl("wss://node.local:80"))
        assertEquals("ws://node.local:8080/api/v1/ws", normalizeWebSocketUrl("ws://node.local:8080"))
    }

    @Test
    fun `equal endpoints in different spellings normalize to one string`() {
        val spellings =
            listOf("ws://Node.local", "WS://node.local:80", "ws://node.local:80/api/v1/ws", "ws://NODE.local/")
        assertEquals(1, spellings.map { normalizeWebSocketUrl(it) }.toSet().size)
    }

    @Test
    fun `a port outside the valid range is rejected`() {
        assertNull(normalizeWebSocketUrl("ws://host:0/api/v1/ws"))
        assertNull(normalizeWebSocketUrl("ws://host:65536/api/v1/ws"))
        assertEquals("ws://host:65535/api/v1/ws", normalizeWebSocketUrl("ws://host:65535"))
    }

    @Test
    fun `userinfo is rejected`() {
        assertNull(normalizeWebSocketUrl("ws://user@host/api/v1/ws"))
        assertNull(normalizeWebSocketUrl("ws://user:pass@host/api/v1/ws"))
    }

    @Test
    fun `anything else is rejected`() {
        listOf("", "ws://", "ws://:80/api/v1/ws", "ws://a b/", "http://host/api/v1/ws", "ws://host/#frag", "host")
            .forEach { assertNull(normalizeWebSocketUrl(it), "'$it' should be rejected") }
    }

    // Ports from firmware: the API server listens on 4403, meshtasticd's TLS web server on 9443 (bin/config-dist.yaml),
    // an ESP32's on 443 with plain HTTP on 80 (src/mesh/http/WebServer.cpp).
    @Test
    fun `port 4403 is the raw TCP API under either scheme`() {
        assertEquals(WebSocketPortProblem.RawTcpApi, webSocketPortProblem("wss://192.168.178.40:4403/api/v1/ws"))
        assertEquals(WebSocketPortProblem.RawTcpApi, webSocketPortProblem("ws://192.168.178.40:4403"))
    }

    @Test
    fun `the scheme must match the listener on firmware's fixed ports`() {
        assertEquals(WebSocketPortProblem.NeedsTls, webSocketPortProblem("ws://192.168.178.40:9443/api/v1/ws"))
        assertEquals(WebSocketPortProblem.NeedsTls, webSocketPortProblem("ws://node.local:443"))
        // meshtasticd may put its TLS Webserver.Port on 80.
        assertNull(webSocketPortProblem("wss://node.local:80"))
        assertNull(webSocketPortProblem("wss://192.168.178.40:9443/api/v1/ws"))
        assertNull(webSocketPortProblem("ws://node.local"))
        assertNull(webSocketPortProblem("wss://node.local"))
        // meshtasticd's plain HTTPPort has no default, so any other port may be either listener.
        assertNull(webSocketPortProblem("wss://192.168.178.40:9080/api/v1/ws"))
        assertNull(webSocketPortProblem("ws://192.168.178.40:9080/api/v1/ws"))
    }

    @Test
    fun `the certificate page is the wss endpoint's https origin`() {
        assertEquals("https://192.168.178.40:9443", webSocketCertificatePage("wss://192.168.178.40:9443/api/v1/ws"))
        assertEquals("https://[fd00::1]", webSocketCertificatePage("wss://[fd00::1]:443/api/v1/ws"))
        // Browsers reject an IPv6 zone identifier in a page URL.
        assertEquals("https://[fe80::1]:9443", webSocketCertificatePage("wss://[fe80::1%en0]:9443/api/v1/ws"))
        assertNull(webSocketCertificatePage("ws://192.168.178.40:9080/api/v1/ws"))
    }
}
