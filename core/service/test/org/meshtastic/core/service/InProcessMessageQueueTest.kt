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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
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
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.sdk.ConnectionState
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class InProcessMessageQueueTest {

    @Test
    fun `concurrent enqueue sends only the caller that owns the queued claim`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val packet = queuedPacket()
        val saved = repository.saveQueued(packet)
        val sendStarted = CompletableDeferred<Unit>()
        val releaseSend = CompletableDeferred<Unit>()
        radio.onSendMessage = {
            sendStarted.complete(Unit)
            releaseSend.await()
        }
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(saved.id, saved.ownerToken)
        runCurrent()
        assertTrue(sendStarted.isCompleted)

        queue.enqueue(saved.id, saved.ownerToken)
        runCurrent()
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)

        releaseSend.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
    }

    @Test
    fun `a definite refusal rolls back only the exact claimed row`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio().apply { rejectOnSend = true }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val other = repository.saveQueued(queuedPacket().copy(id = 8), receivedTime = 2L)

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        val attempts = InProcessMessageQueue.MAX_DEFINITIVE_REFUSAL_ATTEMPTS
        assertEquals(List(attempts) { saved.id }, repository.rollbackEnroutePacketCalls)
        assertEquals(
            List<DatabaseSource?>(attempts) { repository.currentMessageSource.first() },
            repository.rollbackEnroutePacketSources,
        )
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(other.id)?.status)
    }

    @Test
    fun `a restored definite refusal retries within its bound and sends once`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        var attempts = 0
        val radio =
            connectedRadio().apply {
                onSendMessage = {
                    attempts++
                    if (attempts == 1) throw RadioRequestRejectedException("Data packet")
                }
            }
        val packet = queuedPacket()
        val saved = repository.saveQueued(packet, receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(2, attempts)
        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
    }

    @Test
    fun `a refusal settled through deferred recovery still consumes the attempt bound`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val claimedSource = DatabaseSource()
        repository.publishMessageSource(claimedSource)
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val replacement = DatabaseSource()
        val radio = connectedRadio()
        var sends = 0
        radio.onSendMessage = {
            sends += 1
            if (sends == 1) {
                // The owning storage stops being current before its refusal settles, so the rollback defers.
                repository.publishMessageSource(replacement)
            }
            throw RadioRequestRejectedException("Data packet")
        }

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        // Attempt one is waiting on its deferred settlement, not on a refused-restore retry.
        assertEquals(1, sends)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        repository.publishMessageSource(claimedSource)
        advanceUntilIdle()

        // Every send, including the one whose refusal settled deferred, counts against the bound.
        assertEquals(InProcessMessageQueue.MAX_DEFINITIVE_REFUSAL_ATTEMPTS, sends)
        assertEquals(
            InProcessMessageQueue.MAX_DEFINITIVE_REFUSAL_ATTEMPTS,
            repository.rollbackEnroutePacketCalls.size,
        )
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `enumeration applying a deferred requeue requeues the waiting send for its owner`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val claimedSource = DatabaseSource()
        repository.publishMessageSource(claimedSource)
        val packet = queuedPacket()
        val saved = repository.saveQueued(packet, receivedTime = 1L)
        val replacement = DatabaseSource()
        val radio = connectedRadio()
        var refusedOnce = false
        radio.onSendMessage = {
            if (!refusedOnce) {
                refusedOnce = true
                // The owning storage stops being current before the refusal settles, so the rollback defers.
                repository.publishMessageSource(replacement)
                throw RadioRequestRejectedException("Data packet")
            }
        }

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        // The refusal settled deferred: the row stays ENROUTE and the send waits on its owning storage.
        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        // The owning storage returns and enumeration applies the deferred rollback before the waiting send
        // re-evaluates, the way the reconnect requeue-all runs. The row is owner-registered queued work again.
        repository.publishMessageSource(claimedSource)
        assertEquals(listOf(saved.id), repository.getQueuedPackets().map { it.id })
        assertTrue(
            repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
            "a restored owner-registered row stays retryable for its waiting sender",
        )
        assertFalse(
            repository.awaitQueuedSendRecovery(saved.id, "foreign-owner"),
            "another storage cannot take the recovered row",
        )
        advanceUntilIdle()

        // The waiting send wakes onto the restored row and delivers it exactly once.
        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
        assertFalse(
            repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
            "the delivered send's active claim is not retryable work",
        )
    }

    @Test
    fun `enumeration applying a deferred failure settles the waiting send without resending`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val claimedSource = DatabaseSource()
        repository.publishMessageSource(claimedSource)
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val replacement = DatabaseSource()
        val radio = connectedRadio()
        var refusedOnce = false
        radio.onSendMessage = {
            if (!refusedOnce) {
                refusedOnce = true
                // The owning storage stops being current before the definite refusal settles, so the failure defers.
                repository.publishMessageSource(replacement)
                throw RadioRequestRejectedException("Message too long", permanent = true)
            }
        }

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        // Enumeration applies the deferred failure first: the row is settled, so the waiter must not retry it.
        repository.publishMessageSource(claimedSource)
        assertEquals(emptyList(), repository.getQueuedPackets().map { it.id })
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ERROR, repository.getPacketByPersistedId(saved.id)?.status)
        assertFalse(
            repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
            "a failed settlement never resumes the sender",
        )
    }

    @Test
    fun `a permanent pre-submit rejection fails the row without rollback or retry`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio =
            connectedRadio().apply {
                onSendMessage = {
                    throw RadioRequestRejectedException("Message too long", permanent = true)
                }
            }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ERROR, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a confirmed refusal still settles source bound when cancellation races`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val source = DatabaseSource()
        repository.publishMessageSource(source)
        val radio =
            connectedRadio().apply {
                onSendMessage = {
                    currentCoroutineContext()[Job]?.cancel()
                    throw RadioRequestRejectedException("Data packet")
                }
            }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf<DatabaseSource?>(source), repository.rollbackEnroutePacketSources)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `missing claim neither sends nor rolls back`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        queue(repository, radio, dispatcher).enqueue(id, "missing-owner")
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(id), repository.claimQueuedPacketCalls)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
    }

    @Test
    fun `a restored pending registration is registered and sent on re-attempt`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val packet = queuedPacket()
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)
        val ownerToken = repository.saveQueued(queuedPacket().copy(id = 6), receivedTime = 2L).ownerToken
        repository.seedPacket(id, CONTACT, packet)

        queue(repository, radio, dispatcher).enqueue(id, ownerToken)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(id, id), repository.claimQueuedPacketCalls)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
    }

    @Test
    fun `a foreign row is unavailable and neither sends nor rolls back`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val claimedSource = DatabaseSource()
        repository.publishMessageSource(claimedSource)
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        repository.publishMessageSource(DatabaseSource())
        val radio = connectedRadio()

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `enqueue without an owning storage binding fails closed`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(saved.id, null)
        queue.enqueue(saved.id, "")
        queue.enqueue(saved.id, "   ")
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a mismatched owner token never claims a current row`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio()
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(saved.id, "another-storage")
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `claim ordering matches the repository across pending foreign missing and handled outcomes`() = runTest {
        val repository = FakePacketRepository()
        val missing = PersistedPacketId(myNodeNum = 42, uuid = 999L)
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(missing, "some-owner"))

        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
        assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))

        val pendingId = PersistedPacketId(myNodeNum = 42, uuid = 77L)
        repository.seedPacket(pendingId, CONTACT, queuedPacket().copy(id = 8), receivedTime = 2L)
        assertIs<QueuedClaim.PendingRegistration>(repository.claimQueuedPacket(pendingId, saved.ownerToken))
        assertTrue(pendingId in repository.getQueuedPackets().map { it.id })
        assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(pendingId, saved.ownerToken))

        val sourceA = DatabaseSource()
        repository.publishMessageSource(sourceA)
        val rowA = repository.saveQueued(queuedPacket().copy(id = 9), receivedTime = 3L)
        repository.publishMessageSource(DatabaseSource())
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(rowA.id, rowA.ownerToken))
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(rowA.id))

        repository.publishMessageSource(sourceA)
        val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA.id, rowA.ownerToken))
        repository.publishMessageSource(DatabaseSource())
        assertEquals(
            QueuedSettlementOutcome.Deferred,
            repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
        )
        repository.publishMessageSource(sourceA)
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(rowA.id, "wrong-owner"))
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(rowA.id)?.status)
        assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA.id, rowA.ownerToken))
    }

    @Test
    fun `an ambiguous send failure leaves the row enroute and a retry does not duplicate it`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio().apply { throwOnSend = true }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        radio.throwOnSend = false
        queue.enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a definite refusal after a source switch records recovery for the owning storage only`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val claimedSource = DatabaseSource()
        repository.publishMessageSource(claimedSource)
        val packet = queuedPacket()
        val saved = repository.saveQueued(packet, receivedTime = 1L)
        val replacement = DatabaseSource()
        val radio = connectedRadio()
        var switchOnce = true
        radio.onSendMessage = {
            if (switchOnce) {
                switchOnce = false
                repository.publishMessageSource(replacement)
                throw RadioRequestRejectedException("Data packet")
            }
        }

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf<DatabaseSource?>(claimedSource), repository.rollbackEnroutePacketSources)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        repository.publishMessageSource(claimedSource)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `cancellation while a committed claim returns rolls that claim back non-cancellably`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var sendJob: Job? = null
        val ioDispatcher =
            object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    sendJob = context[Job]
                    dispatcher.dispatch(context, block)
                }
            }
        val delegate = FakePacketRepository()
        val saved = delegate.saveQueued(queuedPacket(), receivedTime = 1L)
        val claimCommitted = CompletableDeferred<Unit>()
        val releaseClaim = CompletableDeferred<Unit>()
        val repository =
            object : PacketRepository by delegate {
                override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim {
                    val claim = delegate.claimQueuedPacket(id, expectedOwner)
                    claimCommitted.complete(Unit)
                    releaseClaim.await()
                    currentCoroutineContext().ensureActive()
                    return claim
                }
            }
        val radio = connectedRadio()
        val queue =
            InProcessMessageQueue(
                packetRepository = repository,
                radioController = radio,
                dispatchers = CoroutineDispatchers(main = dispatcher, io = ioDispatcher, default = dispatcher),
            )

        queue.enqueue(saved.id, saved.ownerToken)
        runCurrent()
        assertTrue(claimCommitted.isCompleted)
        val job = checkNotNull(sendJob)
        job.cancel()
        releaseClaim.complete(Unit)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id), delegate.claimQueuedPacketCalls)
        assertEquals(listOf(saved.id), delegate.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.QUEUED, delegate.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `cancellation after the send starts leaves the row enroute without rolling back`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = connectedRadio().apply { onSendMessage = { throw CancellationException("send cancelled") } }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        radio.onSendMessage = {}
        queue.enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `cancellation while waiting for admission leaves the row enroute without rollback`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val sendStarted = CompletableDeferred<Unit>()
        val admissionWait = CompletableDeferred<Unit>()
        val radio =
            connectedRadio().apply {
                onSendMessage = {
                    sendStarted.complete(Unit)
                    admissionWait.await()
                }
            }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val queue = queue(repository, radio, dispatcher)

        queue.enqueue(saved.id, saved.ownerToken)
        runCurrent()
        assertTrue(sendStarted.isCompleted)

        admissionWait.cancel()
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)

        radio.onSendMessage = {}
        queue.enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.rollbackEnroutePacketCalls)
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
    }

    @Test
    fun `a re-enqueue during the handshake sends once the radio is connected`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connecting(attempt = 1)) }
        val packet = queuedPacket()
        val saved = repository.saveQueued(packet, receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueueSendMessage(saved.id, saved.ownerToken)
        advanceUntilIdle()
        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(emptyList(), repository.claimQueuedPacketCalls)

        radio.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertEquals(listOf(packet), radio.sentPackets)
        assertEquals(listOf(saved.id), repository.claimQueuedPacketCalls)
    }

    @Test
    fun `a handshake that fails leaves the packet queued`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connecting(attempt = 1)) }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueueSendMessage(saved.id, saved.ownerToken)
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
        val id = PersistedPacketId(myNodeNum = 42, uuid = 99L)
        repository.seedPacket(id, CONTACT, queuedPacket())
        val radio = connectedRadio()

        // The reconnect requeue-all observes the queued row under its owning generation before dispatching it.
        val queued = repository.getQueuedPackets().single()
        assertEquals(id, queued.id)
        assertTrue(queued.ownerToken.isNotEmpty())
        queue(repository, radio, dispatcher).enqueue(queued.id, queued.ownerToken)
        advanceUntilIdle()

        assertEquals(listOf(7), radio.sentPackets.map { it.id })
        assertEquals(listOf(source), radio.sentAdmittedSources)
        val sentClaim = radio.sentQueuedClaims.single()
        assertEquals(id, sentClaim.id)
        assertEquals(source, sentClaim.source)
        assertTrue(sentClaim.attemptToken != 0L)
    }

    @Test
    fun `a stale claim refusal ends without rollback retry or failure`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val source = repository.currentMessageSource.first()
        var replacementToken = 0L
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)
        val radio =
            connectedRadio().apply {
                rejectOnSend = true
                onSendMessage = {
                    val origin = checkNotNull(repository.resendMessage(saved.id.uuid, packetId = 8, source = source))
                    val replacement =
                        assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
                    replacementToken = replacement.attemptToken
                }
            }

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
        advanceUntilIdle()

        assertEquals(emptyList(), radio.sentPackets)
        assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
        assertEquals(listOf(saved.id), repository.rollbackEnroutePacketCalls)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
        assertEquals(replacementToken, repository.getActiveAttemptToken(saved.id))
    }

    @Test
    fun `a legacy claim carries the claiming database token`() = runTest {
        val repository = FakePacketRepository()
        val source = DatabaseSource()
        repository.publishMessageSource(source)
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacketByPacketIdIfUnique(queuedPacket().id))

        assertEquals(saved.id, claim.id)
        assertEquals(source, claim.source)
    }

    @Test
    fun `enqueue while disconnected neither claims nor sends`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakePacketRepository()
        val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Disconnected) }
        val saved = repository.saveQueued(queuedPacket(), receivedTime = 1L)

        queue(repository, radio, dispatcher).enqueue(saved.id, saved.ownerToken)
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

    private suspend fun FakePacketRepository.saveQueued(
        packet: DataPacket = queuedPacket(),
        receivedTime: Long = 1L,
    ): PersistedQueuedPacket = saveQueuedPacket(42, CONTACT, packet, receivedTime)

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
