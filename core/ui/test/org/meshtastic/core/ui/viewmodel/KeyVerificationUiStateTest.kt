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
package org.meshtastic.core.ui.viewmodel

import org.meshtastic.core.model.Node
import org.meshtastic.proto.User
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals

class KeyVerificationUiStateTest {

    private val nodes = mapOf(2 to Node(num = 2, user = User.Builder().also { it.long_name = "Known" }.build()))

    private fun shown(peer: KeyVerificationPeer) = uiStateFor(KeyVerificationState.WaitingForPeer(peer), nodes)

    @Test
    fun `an identified peer goes by the name on file and not the one it claims`() {
        val state = shown(KeyVerificationPeer(NodeId(2), "Somebody else"))

        assertEquals("Known", state.peerName)
        assertEquals("!00000002", state.peerId)
    }

    @Test
    fun `an unidentified peer has only the name it claims`() {
        val state = shown(KeyVerificationPeer(null, "Known"))

        assertEquals("Known", state.peerName)
        assertEquals(null, state.peerId)
    }

    // copyNodeLongNameOrUnknown sends this for a node the radio has no name for.
    @Test
    fun `the placeholder for a missing name is not taken for one`() {
        assertEquals(null, shown(KeyVerificationPeer(NodeId(3), "Unknown")).peerName)
    }
}
