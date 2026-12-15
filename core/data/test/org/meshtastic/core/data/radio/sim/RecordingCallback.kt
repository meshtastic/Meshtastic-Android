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
package org.meshtastic.core.data.radio.sim

import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.PortNum

internal class RecordingCallback : VirtualRadioRecorder {
    var connects = 0
    val received = mutableListOf<FromRadio>()

    override fun onConnect() {
        connects++
    }

    override fun handleFromRadio(bytes: ByteArray) {
        received.add(FromRadio.ADAPTER.decode(bytes))
    }

    val nodeInfos
        get() = received.mapNotNull { it.node_info }

    val completions
        get() = received.mapNotNull { it.config_complete_id }

    val packets
        get() = received.mapNotNull { it.packet }

    fun packetsOn(portNum: PortNum) = packets.filter { it.decoded?.portnum == portNum }
}
