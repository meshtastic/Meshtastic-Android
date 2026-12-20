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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.network.transport.parseTcpRadioAddress
import org.meshtastic.core.repository.RadioLink
import org.meshtastic.sdk.transport.tcp.TcpTransport

/**
 * A raw TCP link to the `host[:port]` in [rest]; a retry waits for a network, which the network observer hurries along.
 */
internal fun RadioSessionPipeline.tcpLink(
    rest: String,
    scope: CoroutineScope,
    networkRepository: NetworkRepository,
): RadioLink {
    val (host, port) = parseTcpRadioAddress(rest)
    val transport = TcpTransport(host, port)
    return link(
        identity = transport.identity,
        ble = false,
        scope = scope,
        provider = { attempt, _ ->
            if (attempt > 0) networkRepository.networkAvailable.first { it }
            transport
        },
    )
}
