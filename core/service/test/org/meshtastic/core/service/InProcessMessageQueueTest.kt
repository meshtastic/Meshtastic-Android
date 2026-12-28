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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class InProcessMessageQueueTest {

    @Test
    fun `concurrent enqueue sends only the caller that owns the queued claim`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val packet = queuedPacket()
        val id = repository.savePacket(42, CONTACT, packet, receivedTime = 1L)
        val sendStarted = CompletableDeferred<Unit>()
        val releaseSend = CompletableDeferred<Unit>()
        radio.onSendMessage = {
            sendStarted.complete(Unit)
            releaseSend.await()
        }
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(id)
        runCurrent()
        assertTrue(sendStarted.isCompleted)

        queue.enqueue(id)
        runCurrent()
        assertEquals(listOf(id, id), repository.claimQueuedPacketCalls)

        releaseSend.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
    }

    @Test
    fun `send failure rolls back only the exact claimed row`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio().apply { throwOnSend = true }
        val id = repository.savePacket(42, CONTACT, queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(id)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(id)?.status)
    }

    @Test
    fun `missing claim neither sends nor rolls back`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        queue(repository, radio, dispatcher).enqueue(id)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
    }

    @Test
    fun `a re-enqueue during the handshake sends once the radio is connected`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connecting(attempt = 1)) }
        val packet = queuedPacket()
        val id = repository.savePacket(42, CONTACT, packet, receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueueSendMessage(id)
        advanceUntilIdle()
        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.claimQueuedPacketCalls)

        radio.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(id), repository.claimQueuedPacketCalls)
    }

    @Test
    fun `a handshake that fails leaves the packet queued`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connecting(attempt = 1)) }
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        queue(repository, radio, dispatcher).enqueueSendMessage(id)
        advanceUntilIdle()
        radio.setConnectionState(ConnectionState.Disconnected)
        advanceUntilIdle()
        radio.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.claimQueuedPacketCalls)
    }

    @Test
    fun `the claimed row binds its database token onto the queue send`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val source = DatabaseSource()
        repository.publishMessageSource(source)
        repository.seedPacket(PersistedPacketId(myNodeNum = 42, uuid = 99L), CONTACT, queuedPacket())
        val radio = connectedRadio()

        queue(repository, radio, dispatcher).enqueue(PersistedPacketId(myNodeNum = 42, uuid = 99L))
        advanceUntilIdle()

        assertEquals(listOf(7), radio.sentPackets.map { it.id })
        assertEquals(listOf(source), radio.sentAdmittedSources)
    }

    @Test
    fun `enqueue while disconnected neither claims nor sends`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Disconnected) }
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        queue(repository, radio, dispatcher).enqueue(id)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.claimQueuedPacketCalls)
    }

    private fun queue(repository: FakePacketRepository, radio: FakeRadioController, dispatcher: TestDispatcher) =
        InProcessMessageQueue(
            packetRepository = repository,
            radioController = radio,
            dispatchers = CoroutineDispatchers(main = dispatcher, io = dispatcher, default = dispatcher),
        )

    private companion object {
        const val CONTACT = "0!remote"
    }

    private fun connectedRadio() = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }

    private fun queuedPacket() = DataPacket(
        id = 7,
        from = "^local",
        to = "!remote",
        bytes = "hello".encodeToByteArray().toByteString(),
        dataType = 1,
        status = MessageStatus.QUEUED,
    )
}
