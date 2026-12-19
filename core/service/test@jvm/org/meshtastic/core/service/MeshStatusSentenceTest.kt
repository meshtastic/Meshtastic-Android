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

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MeshStatusSentenceTest {

    @Test
    fun `messages come before nodes and each keeps its own count`() = runTest {
        assertEquals("3 new messages, 12 nodes heard", sentence(unread = 3, heard = 12))
    }

    @Test
    fun `one message and one node are singular`() = runTest {
        assertEquals("1 new message, 1 node heard", sentence(unread = 1, heard = 1))
    }

    @Test
    fun `no unread messages is said in words`() = runTest {
        assertEquals("No new messages, 12 nodes heard", sentence(unread = 0, heard = 12))
    }

    @Test
    fun `no nodes heard is said in words`() = runTest {
        assertEquals("3 new messages, no nodes heard", sentence(unread = 3, heard = 0))
    }

    @Test
    fun `a disconnected radio reports only that and how to connect`() = runTest {
        val snapshot = MeshStatusSnapshot(connected = false, unreadMessages = 3, nodesHeard = 12)

        assertEquals(
            "Not connected to a radio. Open Meshtastic on your phone to connect.",
            meshStatusSentence(snapshot),
        )
    }

    private suspend fun sentence(unread: Int, heard: Int) =
        meshStatusSentence(MeshStatusSnapshot(connected = true, unreadMessages = unread, nodesHeard = heard))
}
