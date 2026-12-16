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
package org.meshtastic.core.repository

/** Machine-readable transport disconnect causes that need service/UI-specific handling. */
enum class TransportDisconnectReason {
    /** The radio gave its one WebSocket client slot to another client, WebSocket close code 4001. */
    ReplacedByAnotherClient,

    /** A WebSocket could not be opened: the host refused, timed out or did not resolve. */
    WebSocketConnectFailed,

    /** A browser's WebSocket to port 4403 failed: that is firmware's raw TCP API, which never answers a WebSocket. */
    WebSocketRawTcpPort,

    /**
     * A browser could not open a `wss://` WebSocket. The page can't see why; the radio's untrusted self-signed
     * certificate is the usual cause.
     */
    WebSocketBrowserTlsFailed,

    /**
     * A browser could not open a `ws://` WebSocket from a secure page to another host, which the browser may block as
     * mixed content or hold behind its local network access permission.
     */
    WebSocketBrowserInsecureBlocked,

    /** The server answered a WebSocket upgrade with something other than 101, such as a 403 or a 401. */
    WebSocketHandshakeRejected,

    /** The WebSocket path answered the upgrade with a 404: the radio's firmware predates the WebSocket phone API. */
    WebSocketNotSupported,

    /** The `wss://` TLS handshake failed, most often on the radio's self-signed certificate. */
    WebSocketTlsFailed,

    /** The radio closed the WebSocket with 1009: a message over its 512-byte limit. */
    WebSocketMessageTooBig,

    /** The WebSocket kept dropping right after opening without a close frame, the sign of two clients taking turns. */
    WebSocketSlotContested,

    /**
     * The SDK failed the session with a handshake timeout or a protocol error, so the radio waits for the user to
     * connect.
     */
    HandshakeRecoveryExhausted,

    /** The radio's firmware is older than the SDK supports, so the session was refused until the radio is updated. */
    FirmwareTooOld,

    /** The user declined Android's USB permission prompt, so the radio stays unreachable until it is re-attached. */
    UsbPermissionDenied,

    /** Linux refused to open the serial port's device node for this user, who lacks the group that owns it. */
    SerialPermissionDenied,

    /**
     * Android refused to register the app's BLE scanner (`SCAN_FAILED_APPLICATION_REGISTRATION_FAILED`), so no scan can
     * start; toggling Bluetooth or restarting the app clears it.
     */
    BleScanRegistrationFailed,
}
