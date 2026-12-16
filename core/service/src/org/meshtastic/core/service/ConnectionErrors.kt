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

import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.model.util.webSocketCertificatePage
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.ble_scan_registration_failed
import org.meshtastic.core.resources.error_recovery_exhausted
import org.meshtastic.core.resources.firmware_too_old
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.serial_permission_denied
import org.meshtastic.core.resources.usb_permission_denied
import org.meshtastic.core.resources.websocket_browser_insecure_blocked
import org.meshtastic.core.resources.websocket_browser_tls_failed
import org.meshtastic.core.resources.websocket_connect_failed
import org.meshtastic.core.resources.websocket_handshake_rejected
import org.meshtastic.core.resources.websocket_message_too_big
import org.meshtastic.core.resources.websocket_not_supported
import org.meshtastic.core.resources.websocket_raw_tcp_port_browser
import org.meshtastic.core.resources.websocket_replaced_by_another_client
import org.meshtastic.core.resources.websocket_slot_contested
import org.meshtastic.core.resources.websocket_tls_failed

/**
 * The user-facing text for [reason] on the radio at [address], a saved address with its interface prefix. Lookup fails
 * only outside a full resource runtime; the name beats silence.
 */
internal suspend fun connectionErrorText(reason: TransportDisconnectReason, address: String? = null): String =
    safeCatchingAll {
        val arg = connectionErrorArg(reason, address)
        when {
            arg != null -> getStringSuspend(reason.toConnectionErrorMessage(), arg)

            // A URL the certificate page can't be read from gets the plain message, not a raw placeholder.
            reason == TransportDisconnectReason.WebSocketBrowserTlsFailed ->
                getStringSuspend(Res.string.websocket_connect_failed)

            else -> getStringSuspend(reason.toConnectionErrorMessage())
        }
    }
        .getOrDefault(reason.name)

/** The format argument [reason]'s message takes for the radio at [address]: the page that accepts its certificate. */
internal fun connectionErrorArg(reason: TransportDisconnectReason, address: String?): String? =
    if (reason == TransportDisconnectReason.WebSocketBrowserTlsFailed) {
        address?.drop(1)?.let(::webSocketCertificatePage)
    } else {
        null
    }

internal fun TransportDisconnectReason.toConnectionErrorMessage(): StringResource = when (this) {
    TransportDisconnectReason.ReplacedByAnotherClient -> Res.string.websocket_replaced_by_another_client
    TransportDisconnectReason.WebSocketConnectFailed -> Res.string.websocket_connect_failed
    TransportDisconnectReason.WebSocketRawTcpPort -> Res.string.websocket_raw_tcp_port_browser
    TransportDisconnectReason.WebSocketBrowserTlsFailed -> Res.string.websocket_browser_tls_failed
    TransportDisconnectReason.WebSocketBrowserInsecureBlocked -> Res.string.websocket_browser_insecure_blocked
    TransportDisconnectReason.WebSocketHandshakeRejected -> Res.string.websocket_handshake_rejected
    TransportDisconnectReason.WebSocketNotSupported -> Res.string.websocket_not_supported
    TransportDisconnectReason.WebSocketTlsFailed -> Res.string.websocket_tls_failed
    TransportDisconnectReason.WebSocketMessageTooBig -> Res.string.websocket_message_too_big
    TransportDisconnectReason.WebSocketSlotContested -> Res.string.websocket_slot_contested
    TransportDisconnectReason.HandshakeRecoveryExhausted -> Res.string.error_recovery_exhausted
    TransportDisconnectReason.FirmwareTooOld -> Res.string.firmware_too_old
    TransportDisconnectReason.UsbPermissionDenied -> Res.string.usb_permission_denied
    TransportDisconnectReason.SerialPermissionDenied -> Res.string.serial_permission_denied
    TransportDisconnectReason.BleScanRegistrationFailed -> Res.string.ble_scan_registration_failed
}
