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

/** Where firmware serves the phone API over a WebSocket. */
const val WEBSOCKET_API_PATH = "/api/v1/ws"

private val VALID_PORTS = 1..65535
private val DEFAULT_PORTS = mapOf("ws" to 80, "wss" to 443)

// Scheme, then a bracketed IPv6 literal or a host with no userinfo, an optional port, an optional path and an optional
// query; no fragment.
private val WEBSOCKET_URL =
    Regex(
        """(wss?)://(\[[0-9A-Za-z:.%_]+\]|[^\s:\[\]/?#@]+)(?::(\d{1,5}))?(/[^\s?#]*)?(\?[^\s#]*)?""",
        RegexOption.IGNORE_CASE,
    )
private const val SCHEME_GROUP = 1
private const val HOST_GROUP = 2
private const val PORT_GROUP = 3
private const val PATH_GROUP = 4
private const val QUERY_GROUP = 5

/**
 * [url] as a WebSocket phone link connects to it, or null when it is not a `ws://` or `wss://` URL with a host, a port
 * in 1..65535 and no `user@` part. The scheme and host, apart from an IPv6 zone identifier, are lowercased and the
 * scheme's default port (80 for `ws`, 443 for `wss`) is dropped, so equal endpoints compare equal. An empty or `/` path
 * becomes [WEBSOCKET_API_PATH], so `ws://192.168.1.20` reaches firmware's endpoint; a query follows the path unchanged.
 */
fun normalizeWebSocketUrl(url: String): String? {
    val groups = WEBSOCKET_URL.matchEntire(url.trim())?.groupValues ?: return null
    val scheme = groups[SCHEME_GROUP].lowercase()
    // An IPv6 zone identifier names an interface, which is case-sensitive.
    val host =
        groups[HOST_GROUP].let { raw ->
            val zone = raw.indexOf('%').takeIf { it >= 0 && raw.startsWith("[") } ?: raw.length
            raw.substring(0, zone).lowercase() + raw.substring(zone)
        }
    val port = groups[PORT_GROUP].takeUnless { it.isNotEmpty() && it.toInt() == DEFAULT_PORTS[scheme] }.orEmpty()
    val path = groups[PATH_GROUP].takeUnless { it.isEmpty() || it == "/" } ?: WEBSOCKET_API_PATH
    val query = groups[QUERY_GROUP]
    return when {
        port.isEmpty() -> "$scheme://$host$path$query"
        port.toInt() in VALID_PORTS -> "$scheme://$host:$port$path$query"
        else -> null
    }
}

/** Firmware's raw framed TCP API port, which never answers a WebSocket. */
const val RAW_TCP_API_PORT = 4403

/** Firmware's TLS web server ports: an ESP32's 443 and meshtasticd's default 9443. */
val FIRMWARE_TLS_PORTS = setOf(443, 9443)

/** An ESP32's plain HTTP web server port. */
const val FIRMWARE_PLAIN_PORT = 80

private val LOOPBACK_IPV4 = Regex("""127\.\d{1,3}\.\d{1,3}\.\d{1,3}""")

/** Why a WebSocket URL's port and scheme can't reach firmware's phone API. */
enum class WebSocketPortProblem {
    /** The port is [RAW_TCP_API_PORT], which speaks framed protobufs, not HTTP. */
    RawTcpApi,

    /** `ws://` to a TLS port, whose listener expects a TLS handshake. */
    NeedsTls,

    /** `wss://` to an ESP32's plain port 80, whose listener has no TLS. */
    NeedsPlain,
}

/**
 * The reason [url] can never reach firmware's WebSocket phone API, or null when its port and scheme fit a firmware
 * listener or name one firmware does not know (meshtasticd's plain `HTTPPort` has no default).
 */
fun webSocketPortProblem(url: String): WebSocketPortProblem? {
    val groups = WEBSOCKET_URL.matchEntire(url.trim())?.groupValues ?: return null
    val scheme = groups[SCHEME_GROUP].lowercase()
    val port = groups[PORT_GROUP].toIntOrNull() ?: DEFAULT_PORTS.getValue(scheme)
    return when {
        port == RAW_TCP_API_PORT -> WebSocketPortProblem.RawTcpApi
        scheme == "ws" && port in FIRMWARE_TLS_PORTS -> WebSocketPortProblem.NeedsTls
        scheme == "wss" && port == FIRMWARE_PLAIN_PORT -> WebSocketPortProblem.NeedsPlain
        else -> null
    }
}

/**
 * The `https://host:port` page a browser user opens to accept the radio's self-signed certificate for the `wss://` URL
 * [url], or null when [url] is not a `wss://` URL. Chrome then opens WebSockets to that host. An IPv6 zone identifier
 * is left off: browsers reject one in a URL.
 */
fun webSocketCertificatePage(url: String): String? {
    val groups =
        WEBSOCKET_URL.matchEntire(url.trim())?.groupValues?.takeIf {
            it[SCHEME_GROUP].equals("wss", ignoreCase = true)
        } ?: return null
    val port = groups[PORT_GROUP].takeUnless { it.isEmpty() || it.toInt() == DEFAULT_PORTS.getValue("wss") }
    val host =
        groups[HOST_GROUP].let { if (it.startsWith("[")) it.substringBefore('%').removeSuffix("]") + "]" else it }
    return "https://$host${port?.let { ":$it" }.orEmpty()}"
}

/** Whether [url]'s host is this machine, which browsers let a secure page reach over `ws://`. */
fun isLoopbackWebSocketUrl(url: String): Boolean {
    val host = WEBSOCKET_URL.matchEntire(url.trim())?.groupValues?.get(HOST_GROUP)?.lowercase() ?: return false
    return host == "localhost" || host.endsWith(".localhost") || LOOPBACK_IPV4.matches(host) || host == "[::1]"
}
