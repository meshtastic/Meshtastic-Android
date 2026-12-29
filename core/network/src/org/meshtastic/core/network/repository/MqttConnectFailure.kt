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
package org.meshtastic.core.network.repository

import org.meshtastic.mqtt.MqttException
import org.meshtastic.mqtt.ReasonCode

/**
 * `true` only for CONNACK reason codes where retrying can never help — the broker examined our credentials or client
 * identity and refused them.
 *
 * A [MqttException.ConnectionRejected] can still carry a *transient* broker verdict (`SERVER_BUSY`,
 * `SERVER_UNAVAILABLE`, `CONNECTION_RATE_EXCEEDED`), which must stay in the retry loop rather than stop the proxy with
 * a "check credentials" dialog. Public so `MqttManagerImpl` in `:core:data` can phrase its user-facing error from the
 * same classification.
 */
fun MqttException.ConnectionRejected.isCredentialRejection(): Boolean = when (reasonCode) {
    ReasonCode.BAD_USER_NAME_OR_PASSWORD,
    ReasonCode.NOT_AUTHORIZED,
    ReasonCode.BAD_AUTHENTICATION_METHOD,
    ReasonCode.CLIENT_IDENTIFIER_NOT_VALID,
    ReasonCode.BANNED,
    -> true

    else -> false
}

/** `true` when the first bytes the server sent cannot start an MQTT packet: an HTTP, SSH or TLS port, not a broker. */
fun Throwable?.isNonMqttServer(): Boolean =
    this is MqttException.ProtocolError && reasonCode == ReasonCode.MALFORMED_PACKET
