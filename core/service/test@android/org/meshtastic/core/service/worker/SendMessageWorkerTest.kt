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
package org.meshtastic.core.service.worker

import androidx.work.ListenableWorker
import androidx.work.workDataOf
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.service.SendQueuedMessage
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SendMessageWorkerTest {
    private val repository = FakePacketRepository()
    private val radioController = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
    private val sender = SendQueuedMessage(packetRepositoryClaims(repository), radioController)

    private val queued =
        DataPacket(
            id = 7,
            from = "^local",
            to = "!remote",
            bytes = "hello".encodeToByteArray().toByteString(),
            dataType = 1,
            status = MessageStatus.QUEUED,
        )

    @Test
    fun `a successful bound send maps to result success`() = runTest {
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)

        val result = runSendMessageWorker(boundInput(saved.id, saved.ownerToken), sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf(queued), radioController.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
    }

    @Test
    fun `a disconnected send maps to result retry`() = runTest {
        radioController.setConnectionState(ConnectionState.Disconnected)
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)

        val result = runSendMessageWorker(boundInput(saved.id, saved.ownerToken), sender)

        assertEquals(ListenableWorker.Result.retry(), result)
        assertTrue(radioController.sentPackets.isEmpty())
        assertTrue(repository.claimQueuedPacketCalls.isEmpty())
    }

    @Test
    fun `a blank owner token fails the send as success without claiming`() = runTest {
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)

        for (blank in listOf("", "   ")) {
            val result = runSendMessageWorker(boundInput(saved.id, blank), sender)

            assertEquals(ListenableWorker.Result.success(), result)
            assertTrue(repository.claimQueuedPacketCalls.isEmpty())
            assertTrue(radioController.sentPackets.isEmpty())
            assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
        }
    }

    @Test
    fun `an ambiguous send failure maps to success and leaves the claimed row enroute`() = runTest {
        radioController.throwOnSend = true
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)

        val result = runSendMessageWorker(boundInput(saved.id, saved.ownerToken), sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(radioController.sentPackets.isEmpty())
        assertTrue(repository.rollbackEnroutePacketCalls.isEmpty())
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a missing row fails the send as success so later work can run`() = runTest {
        val missing = PersistedPacketId(myNodeNum = 42, uuid = 404L)

        val result = runSendMessageWorker(boundInput(missing, "owner-a"), sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(radioController.sentPackets.isEmpty())
    }

    @Test
    @Suppress("DEPRECATION")
    fun `a legacy input without an owner token claims by packet id and succeeds`() = runTest {
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)
        val input = workDataOf(SendMessageWorker.KEY_PACKET_ID to queued.id)

        val result = runSendMessageWorker(input, sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf(queued), radioController.sentPackets)
        assertEquals(listOf(queued.id), repository.claimQueuedPacketByPacketIdCalls)
        assertTrue(repository.claimQueuedPacketCalls.isEmpty())
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a persisted input without an owner token keeps the legacy unbound claim`() = runTest {
        val saved = repository.saveQueuedPacket(42, CONTACT, queued, 1L)
        val input =
            workDataOf(
                SendMessageWorker.KEY_PACKET_UUID to saved.id.uuid,
                SendMessageWorker.KEY_MY_NODE_NUM to saved.id.myNodeNum,
            )

        val result = runSendMessageWorker(input, sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf(queued), radioController.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a pending persisted row is registered through the worker path and sent`() = runTest {
        val ownerToken = repository.saveQueuedPacket(42, CONTACT, queued.copy(id = 6), 2L).ownerToken
        val pendingId = PersistedPacketId(myNodeNum = 42, uuid = 99L)
        repository.seedPacket(pendingId, CONTACT, queued)

        val result = runSendMessageWorker(boundInput(pendingId, ownerToken), sender)

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf(queued), radioController.sentPackets)
        assertEquals(listOf(pendingId, pendingId), repository.claimQueuedPacketCalls)
    }

    private fun boundInput(id: PersistedPacketId, ownerToken: String) = workDataOf(
        SendMessageWorker.KEY_PACKET_UUID to id.uuid,
        SendMessageWorker.KEY_MY_NODE_NUM to id.myNodeNum,
        SendMessageWorker.KEY_OWNER_TOKEN to ownerToken,
    )

    private companion object {
        const val CONTACT = "0!remote"
    }
}
