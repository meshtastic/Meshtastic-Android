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
package org.meshtastic.core.testing.packet

import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.StoreForwardPacketHandler
import org.meshtastic.proto.MeshPacket

/** Recording [StoreForwardPacketHandler]. */
class FakeStoreForwardPacketHandler : StoreForwardPacketHandler {
    /** One [handleStoreAndForward] call. */
    data class Handled(
        val packet: MeshPacket,
        val dataPacket: DataPacket,
        val myNodeNum: Int,
        val session: RadioSessionContext?,
    )

    val handled = mutableListOf<Handled>()
    val plusPlusPackets = mutableListOf<Pair<MeshPacket, RadioSessionContext?>>()

    override fun handleStoreAndForward(
        packet: MeshPacket,
        dataPacket: DataPacket,
        myNodeNum: Int,
        session: RadioSessionContext?,
    ) {
        handled += Handled(packet, dataPacket, myNodeNum, session)
    }

    override fun handleStoreForwardPlusPlus(packet: MeshPacket, session: RadioSessionContext?) {
        plusPlusPackets += packet to session
    }
}
