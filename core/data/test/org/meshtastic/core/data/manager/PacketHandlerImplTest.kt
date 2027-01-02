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
package org.meshtastic.core.data.manager

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.util.appClock
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.LocalSendError
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedReaction
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.QueueStatus
import org.meshtastic.proto.Routing
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import org.meshtastic.sdk.testing.toFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PacketHandlerImplTest {
    @Test
    fun `SDK retains the wire ID and paces packets while admitting the next caller`() = runTest {
        val fixture = fixture()
        fixture.seedRow(101)
        fixture.seedRow(102)
        assertTrue(fixture.handler.sendToRadio(packet(101)))
        assertTrue(fixture.handler.sendToRadio(packet(102)))
        assertFalse(fixture.handler.sendToRadio(packet(102)))
        assertEquals(listOf(101), fixture.sentTextIds())

        fixture.queueStatus(101, result = 0)
        runCurrent()
        assertEquals(listOf(101, 102), fixture.sentTextIds())
        assertTrue(fixture.applied(packet(101), MessageStatus.ENROUTE) > 0)
        assertTrue(fixture.applied(packet(102), MessageStatus.ENROUTE) > 0)
        fixture.shutdown()
    }

    @Test
    fun `a duplicate in-flight packet ID is ambiguous through sendData and the original dispatches once`() = runTest {
        val fixture = fixture()
        fixture.seedRow(101)
        fixture.seedRow(102)

        fixture.handler.sendData(dataPacket(101))
        fixture.handler.sendData(dataPacket(102))
        runCurrent()
        assertEquals(listOf(101), fixture.sentTextIds())

        val duplicate = dataPacket(102)
        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendData(duplicate) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(MessageStatus.QUEUED, duplicate.status)
        assertEquals(0L, duplicate.time)
        assertEquals(listOf(101), fixture.sentTextIds())
        assertEquals(0, fixture.appliedData(102, MessageStatus.ENROUTE))

        fixture.queueStatus(101, result = 0)
        runCurrent()

        assertEquals(listOf(101, 102), fixture.sentTextIds())
        assertTrue(fixture.appliedData(102, MessageStatus.ENROUTE) > 0)
        assertEquals(0, fixture.appliedData(102, MessageStatus.ERROR))
        fixture.shutdown()
    }

    @Test
    fun `an unknown send failure is ambiguous rather than a definite refusal`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        fixture.seedRow(921)
        val packet = dataPacket(921)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendData(packet) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(MessageStatus.QUEUED, packet.status)
        assertEquals(0L, packet.time)
        assertTrue(fixture.sentTextIds().isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `an ambiguous unqueued reaction restores its original status instead of reporting refusal`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val source = fixture.databases.currentDb.value.source
        val reaction =
            dataPacket(923).copy(bytes = "+".encodeUtf8(), replyId = 77, emoji = 1, status = MessageStatus.UNKNOWN)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendData(reaction, source) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(listOf(923), fixture.sendPacedIds)
        assertEquals(MessageStatus.UNKNOWN, reaction.status)
        assertEquals(0L, reaction.time)
        fixture.shutdown()
    }

    @Test
    fun `a null paced submission with an active session is ambiguous`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> null })
        fixture.seedRow(922)
        val packet = dataPacket(922)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendData(packet) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(MessageStatus.QUEUED, packet.status)
        assertEquals(0L, packet.time)
        assertTrue(fixture.sentTextIds().isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a claimed send whose submission throws times out at the existing deadline without resending`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val claim = claimedRow(fixture, 923)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(MessageStatus.QUEUED, claim.packet.status)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertTrue(fixture.sentTextIds().isEmpty())
        // The throw keeps the accepted claim's evidence: the row stays ENROUTE with its attempt token active, so
        // re-arm and settlement still enumerate the claim the send accepted.
        assertEquals(claim.attemptToken, fixture.repository.getActiveAttemptToken(claim.id))
        assertEquals(
            listOf(claim.attemptToken),
            fixture.repository.getEnroutePackets().filter { it.id == claim.id }.map { it.attemptToken },
        )

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a null paced submission on a live session times out the claimed row at the existing deadline`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> null })
        val claim = claimedRow(fixture, 924)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure is RadioRequestRejectedException)
        assertEquals(MessageStatus.QUEUED, claim.packet.status)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertTrue(fixture.sentTextIds().isEmpty())

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a cancelled admission arms the timeout and propagates cancellation`() = runTest {
        val fixture =
            fixture(
                sendPacedOverride = { _, _ -> throw CancellationException("SDK submission cancelled") },
            )
        val claim = claimedRow(fixture, 925)

        val failure = assertFailsWith<CancellationException> { fixture.handler.sendQueuedData(claim) }

        assertEquals("SDK submission cancelled", failure.message)
        assertEquals(MessageStatus.QUEUED, claim.packet.status)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `an IdCollision on a claimed row times out while the accepted packet dispatches once`() = runTest {
        val fixture = fixture()
        val first = requireNotNull(fixture.client.sendPaced(packet(101)))
        assertTrue(first.awaitAdmission())
        val accepted = requireNotNull(fixture.client.sendPaced(packet(102)))
        assertTrue(accepted.awaitAdmission())
        runCurrent()
        val claim = claimedRow(fixture, 102)

        val failure = assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure is RadioRequestRejectedException)
        assertTrue(failure.message.orEmpty().contains("IdCollision"))
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertEquals(listOf(101), fixture.sentTextIds())

        fixture.queueStatus(101, result = 0)
        runCurrent()
        assertEquals(listOf(101, 102), fixture.sentTextIds())

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        assertEquals(listOf(101, 102), fixture.sentTextIds())
        fixture.shutdown()
    }

    @Test
    fun `an ambiguous send keeps an earlier timer for the same attempt`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val claim = claimedRow(fixture, 931)
        fixture.handler.rearmSendAckTimeouts()
        runCurrent()

        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        advanceTimeBy(PacketHandlerImpl.REARM_GRACE - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a delivered row before an ambiguous deadline keeps its settlement`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val claim = claimedRow(fixture, 927)
        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        fixture.repository.updateMessageStatus(claim.id, MessageStatus.DELIVERED)
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()

        assertEquals(MessageStatus.DELIVERED, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertFalse(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a stale ambiguous deadline never times out a newer claim for the same row and packet ID`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val claim = claimedRow(fixture, 928)
        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
        )
        val replacement =
            assertIs<QueuedClaim.Claimed>(
                fixture.repository.claimQueuedPacket(claim.id, claim.owner.opaqueToken()),
            )
        assertNotEquals(claim.attemptToken, replacement.attemptToken)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()

        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertFalse(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        assertEquals(replacement.attemptToken, fixture.repository.getActiveAttemptToken(claim.id))
        fixture.shutdown()
    }

    @Test
    fun `a stale ambiguous deadline never times out a replacement storage claim with the same IDs`() = runTest {
        val fixture = fixture(sendPacedOverride = { _, _ -> error("SDK submission failed") })
        val claim = claimedRow(fixture, 929)
        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claim) }

        fixture.databases.switchToNewDatabase()
        val replacementSource = fixture.databases.currentDb.value.source
        fixture.repository.publishMessageSource(replacementSource)
        fixture.repository.updateMessageStatus(claim.id, MessageStatus.QUEUED)
        val queued = fixture.repository.getQueuedPackets().single { it.id == claim.id }
        val replacement =
            assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claim.id, queued.ownerToken))
        assertNotEquals(claim.attemptToken, replacement.attemptToken)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()

        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertFalse(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        assertEquals(replacement.attemptToken, fixture.repository.getActiveAttemptToken(claim.id))
        fixture.shutdown()
    }

    @Test
    fun `a superseded claim cannot submit after its own settlement`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        val claimA = claimedRow(fixture, 972)
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCheck = true
        scripted.beforeCurrentClaim = { claim ->
            if (claim == claimA && firstCheck) {
                firstCheck = false
                captured.complete(Unit)
                release.await()
            }
        }
        val sendA = async {
            assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claimA) }
        }
        runCurrent()
        assertTrue(captured.isCompleted)
        assertTrue(fixture.sendPacedIds.isEmpty())

        // Claim A settles and a replacement claim takes the row while A's send is waiting to validate it.
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
        )
        val claimB =
            assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claimA.id, claimA.owner.opaqueToken()))
        assertNotEquals(claimA.attemptToken, claimB.attemptToken)

        release.complete(Unit)
        val failure = assertIs<RadioRequestRejectedException>(sendA.await())
        assertFalse(failure.permanent)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        assertEquals(claimB.attemptToken, fixture.repository.getActiveAttemptToken(claimB.id))
        fixture.shutdown()
    }

    @Test
    fun `a delayed ambiguous capture keeps a replacement attempt deadline for the same row`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture =
            fixture(
                sendPacedOverride = { _, _ -> error("SDK submission failed") },
                repository = fake,
                handlerRepository = scripted,
            )
        val claimA = claimedRow(fixture, 961)
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCheck = true
        scripted.beforeCurrentClaim = { claim ->
            if (claim == claimA && firstCheck) {
                firstCheck = false
                captured.complete(Unit)
                release.await()
            }
        }
        val sendA = async {
            assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claimA) }
        }
        runCurrent()
        assertTrue(captured.isCompleted)
        assertTrue(fixture.sendPacedIds.isEmpty())

        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
        )
        val claimB =
            assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claimA.id, claimA.owner.opaqueToken()))
        assertNotEquals(claimA.attemptToken, claimB.attemptToken)
        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claimB) }

        release.complete(Unit)
        runCurrent()
        assertIs<RadioRequestRejectedException>(sendA.await())
        assertEquals(listOf(961), fixture.sendPacedIds)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()

        assertTrue(fixture.timedOut(claimB.id, Routing.Error.TIMEOUT.value))
        assertNull(fixture.repository.getActiveAttemptToken(claimB.id))
        fixture.shutdown()
    }

    @Test
    fun `a delayed ambiguous capture in one storage keeps a colliding row deadline in another storage`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture =
            fixture(
                sendPacedOverride = { _, _ -> error("SDK submission failed") },
                repository = fake,
                handlerRepository = scripted,
            )
        val claimA = claimedRow(fixture, 962)
        val firstDatabase = fixture.databases.currentDb.value
        val secondDatabase = getInMemoryDatabaseBuilder().build()
        assertNotEquals(firstDatabase.storageIdentity, secondDatabase.storageIdentity)
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCheck = true
        scripted.beforeCurrentClaim = { claim ->
            if (claim == claimA && firstCheck) {
                firstCheck = false
                captured.complete(Unit)
                release.await()
            }
        }
        val sendA = async {
            assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claimA) }
        }
        runCurrent()
        assertTrue(captured.isCompleted)
        assertTrue(fixture.sendPacedIds.isEmpty())

        fixture.databases.switchTo(secondDatabase)
        fixture.repository.publishMessageSource(secondDatabase.source)
        fixture.repository.updateMessageStatus(claimA.id, MessageStatus.QUEUED)
        val queued = fixture.repository.getQueuedPackets().single { it.id == claimA.id }
        assertNotEquals(claimA.owner.opaqueToken(), queued.ownerToken)
        val claimB = assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claimA.id, queued.ownerToken))
        assertNotEquals(claimA.attemptToken, claimB.attemptToken)
        assertFailsWith<IllegalStateException> { fixture.handler.sendQueuedData(claimB) }

        fixture.databases.switchTo(firstDatabase)
        release.complete(Unit)
        runCurrent()
        assertIs<RadioRequestRejectedException>(sendA.await())
        assertEquals(listOf(962), fixture.sendPacedIds)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()

        assertTrue(fixture.timedOut(claimB.id, Routing.Error.TIMEOUT.value))
        assertNull(fixture.repository.getActiveAttemptToken(claimB.id))
        fixture.shutdown()
        secondDatabase.close()
    }

    @Test
    fun `a pre-admission refusal leaves a claimed row retryable without arming a timeout`() = runTest {
        val fixture = fixture()
        val claim = claimedRow(fixture, 930)
        fixture.radio.disconnect()

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure.permanent)
        assertEquals(MessageStatus.ERROR, claim.packet.status)
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
        )
        assertEquals(MessageStatus.QUEUED, fixture.repository.getPacketByPersistedId(claim.id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()

        assertEquals(MessageStatus.QUEUED, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        fixture.shutdown()
    }

    @Test
    fun `firmware local delivery settles the durable row as delivered`() = runTest {
        val fixture = fixture()
        fixture.seedRow(301, LOCAL_NODE)
        val outgoing = packet(301, destination = LOCAL_NODE)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        assertEquals(0, fixture.applied(outgoing, MessageStatus.DELIVERED))
        fixture.queueStatus(301, result = 35)
        runCurrent()

        assertTrue(fixture.applied(outgoing, MessageStatus.DELIVERED) > 0)
        fixture.shutdown()
    }

    @Test
    fun `a late rejection still settles the durable outgoing row`() = runTest {
        val fixture = fixture()
        fixture.seedRow(551)
        val outgoing = packet(551)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        advanceTimeBy(6.seconds)
        runCurrent()
        assertEquals(0, fixture.applied(outgoing, MessageStatus.ERROR))

        fixture.queueStatus(551, result = 32)
        runCurrent()
        assertTrue(fixture.applied(outgoing, MessageStatus.ERROR) > 0)
        fixture.shutdown()
    }

    @Test
    fun `a stale send receipt cannot write to the replacement radio database`() = runTest {
        val fixture = fixture()
        fixture.seedRow(601)
        val outgoing = packet(601)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        fixture.radio.disconnect()
        fixture.radio.setDeviceAddress("treplacement")
        fixture.radio.connect()
        fixture.databases.switchToNewDatabase()
        fixture.queueStatus(601, result = 32)
        runCurrent()

        assertEquals(0, fixture.applied(outgoing, MessageStatus.ERROR))
        fixture.shutdown()
    }

    @Test
    fun `an ENROUTE row still times out after its session ended with no reconnect`() = runTest {
        // Regression: a timer fenced on the session lease leaves the row ENROUTE forever once the session is gone.
        val fixture = fixture()
        fixture.seedRow(701)
        assertTrue(fixture.handler.sendToRadio(packet(701)))
        runCurrent()
        fixture.queueStatus(701, result = 0)
        runCurrent()
        fixture.radio.disconnect()
        fixture.client.disconnect()
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertTrue(fixture.timedOut(fixture.persistedId(701), Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a timeout armed before a disconnect does not write after the database switches`() = runTest {
        // Regression: a timer that writes whatever database is current would hit the replacement radio's database.
        val fixture = fixture()
        fixture.seedRow(711)
        assertTrue(fixture.handler.sendToRadio(packet(711)))
        runCurrent()
        fixture.queueStatus(711, result = 0)
        runCurrent()
        fixture.radio.disconnect()
        fixture.databases.switchToNewDatabase()
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertFalse(fixture.timedOut(fixture.persistedId(711), Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a timeout still writes when its storage reopens as a new pool while the session is active`() = runTest {
        // Regression: a database-instance fence drops this write on association merge or wedge reopen; a storage
        // identity fence keeps it, because a reopened pool over the same storage is the same backing storage.
        val fixture = fixture()
        val opened = fixture.databases.currentDb.value
        val reopened = getInMemoryDatabaseBuilder().build().also { it.storageIdentity = opened.storageIdentity }
        try {
            fixture.seedRow(721)
            assertTrue(fixture.handler.sendToRadio(packet(721)))
            runCurrent()
            fixture.queueStatus(721, result = 0)
            runCurrent()
            fixture.databases.switchTo(reopened)
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
            runCurrent()
            assertTrue(fixture.timedOut(fixture.persistedId(721), Routing.Error.TIMEOUT.value))
        } finally {
            fixture.shutdown()
            if (fixture.databases.currentDb.value === opened) reopened.close() else opened.close()
        }
    }

    @Test
    fun `a tokenless timeout does not write into a replacement storage while the session stays active`() = runTest {
        // Regression: storage-specific timer keys keep the earlier storage's timer armed after a switch; a tokenless
        // write through the provider would fail the replacement storage's colliding unclaimed ENROUTE row.
        val fixture = fixture()
        fixture.seedRow(731)
        assertTrue(fixture.handler.sendToRadio(packet(731)))
        runCurrent()
        fixture.queueStatus(731, result = 0)
        runCurrent()
        fixture.databases.switchToNewDatabase()
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertFalse(fixture.timedOut(fixture.persistedId(731), Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a re-armed tokenless timeout does not write into a replacement storage while the session stays active`() =
        runTest {
            val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
            appClock =
                object : Clock {
                    override fun now() = start + testScheduler.currentTime.milliseconds
                }
            try {
                val databases = FakeDatabaseProvider()
                val storageA = databases.currentDb.value
                val fakeA = FakePacketRepository()
                val fakeB = FakePacketRepository()
                val stores = mutableMapOf(storageA.storageIdentity to fakeA)
                val routed =
                    StorageScopedPacketRepository(
                        currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                        stores = stores,
                        delegate = fakeA,
                    )
                val fixture = fixture(repository = fakeA, handlerRepository = routed, databases = databases)
                val contactKey = "0" + NodeAddress.numToDefaultId(PEER)
                val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
                val id = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 761L)
                fakeA.seedPacket(
                    id,
                    contactKey = contactKey,
                    packet =
                    DataPacket(
                        to = NodeAddress.numToDefaultId(PEER),
                        bytes = null,
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                        id = 761,
                        status = MessageStatus.ENROUTE,
                        time = rowTime,
                    ),
                    receivedTime = rowTime,
                )
                val session = requireNotNull(fixture.radio.activeSession.value)
                val armedAt = testScheduler.currentTime

                fixture.handler.rearmSendAckTimeouts()
                runCurrent()
                assertEquals(listOf(listOf(0L)), routed.enrouteRequests.map { rows -> rows.map { it.attemptToken } })
                assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(id)?.status)

                fixture.databases.switchToNewDatabase()
                val storageB = fixture.databases.currentDb.value
                assertNotEquals(storageA.storageIdentity, storageB.storageIdentity)
                fakeB.publishMessageSource(storageB.source)
                stores[storageB.storageIdentity] = fakeB
                fakeB.seedPacket(
                    id,
                    contactKey = contactKey,
                    packet =
                    DataPacket(
                        to = NodeAddress.numToDefaultId(PEER),
                        bytes = null,
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                        id = 761,
                        status = MessageStatus.ENROUTE,
                        time = rowTime,
                    ),
                    receivedTime = rowTime,
                )
                assertTrue(fixture.radio.isSessionActive(session))
                assertTrue(routed.timeoutCalls.isEmpty())

                advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
                runCurrent()
                assertTrue(routed.timeoutCalls.isEmpty())

                advanceTimeBy(2.milliseconds)
                runCurrent()
                assertTrue(
                    testScheduler.currentTime - armedAt > PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds,
                )
                assertTrue(routed.timeoutCalls.isEmpty())
                assertEquals(MessageStatus.ENROUTE, fakeB.getPacketByPersistedId(id)?.status)
                assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(id)?.status)
                storageA.close()
                fixture.shutdown()
            } finally {
                appClock = Clock.System
            }
        }

    @Test
    fun `a re-armed tokenless timeout still fires on a same-storage reopen and passes a null token`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val storage = databases.currentDb.value
            val fake = FakePacketRepository()
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = mutableMapOf(storage.storageIdentity to fake),
                    delegate = fake,
                )
            val fixture = fixture(repository = fake, handlerRepository = routed, databases = databases)
            val contactKey = "0" + NodeAddress.numToDefaultId(PEER)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val unclaimedId = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 771L)
            fake.seedPacket(
                unclaimedId,
                contactKey = contactKey,
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 771,
                    status = MessageStatus.ENROUTE,
                    time = rowTime,
                ),
                receivedTime = rowTime,
            )
            val queued =
                fake.saveQueuedPacket(
                    myNodeNum = LOCAL_NODE,
                    contactKey = contactKey,
                    packet =
                    DataPacket(
                        to = NodeAddress.numToDefaultId(PEER),
                        bytes = null,
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                        id = 772,
                        status = MessageStatus.QUEUED,
                        time = rowTime,
                    ),
                    receivedTime = rowTime,
                )
            val claim = assertIs<QueuedClaim.Claimed>(fake.claimQueuedPacket(queued.id, queued.ownerToken))
            val armedAt = testScheduler.currentTime

            fixture.handler.rearmSendAckTimeouts()
            runCurrent()
            assertEquals(
                listOf(listOf(0L, claim.attemptToken)),
                routed.enrouteRequests.map { rows -> rows.map { it.attemptToken } },
            )
            val reopened = getInMemoryDatabaseBuilder().build().also { it.storageIdentity = storage.storageIdentity }
            assertNotEquals(storage, reopened)
            assertEquals(storage.storageIdentity, reopened.storageIdentity)
            fixture.databases.switchTo(reopened)

            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
            runCurrent()
            assertTrue(routed.timeoutCalls.isEmpty())
            assertEquals(MessageStatus.ENROUTE, fake.getPacketByPersistedId(unclaimedId)?.status)
            assertEquals(MessageStatus.ENROUTE, fake.getPacketByPersistedId(claim.id)?.status)

            advanceTimeBy(2.milliseconds)
            runCurrent()
            assertTrue(
                testScheduler.currentTime - armedAt > PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds,
            )
            assertEquals(2, routed.timeoutCalls.size)
            assertTrue(routed.timeoutCalls.all { it.storageIdentity == storage.storageIdentity })
            assertTrue(routed.timeoutCalls.all { it.armedSource === storage.source })
            assertTrue(routed.timeoutCalls.all { it.armedSource.sameStorageKey == reopened.source.sameStorageKey })
            assertNull(routed.timeoutCalls.single { it.id == unclaimedId }.expectedAttemptToken)
            assertEquals(claim.attemptToken, routed.timeoutCalls.single { it.id == claim.id }.expectedAttemptToken)
            assertTrue(fixture.timedOut(unclaimedId, Routing.Error.TIMEOUT.value))
            assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
            assertNull(fake.getActiveAttemptToken(claim.id))
            storage.close()
            fixture.shutdown()
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `re-armed deadlines fire after disconnect and a same-storage pool reopen`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val opened = databases.currentDb.value
            val fake = FakePacketRepository()
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = mutableMapOf(opened.storageIdentity to fake),
                    delegate = fake,
                )
            val fixture = fixture(repository = fake, handlerRepository = routed, databases = databases)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val targets = seedDeadlineTargets(fake, rowTime)
            val session = requireNotNull(fixture.radio.activeSession.value)
            val reopened = getInMemoryDatabaseBuilder().build().also { it.storageIdentity = opened.storageIdentity }
            try {
                fixture.handler.rearmSendAckTimeouts()
                runCurrent()
                assertEquals(
                    listOf(listOf(0L, targets.claim.attemptToken)),
                    routed.enrouteRequests.map { rows -> rows.map { it.attemptToken } },
                )
                assertEquals(1, routed.reactionRequests.size)

                fixture.radio.disconnect()
                fixture.client.disconnect()
                runCurrent()
                assertFalse(fixture.radio.isSessionActive(session))
                assertNotEquals(opened, reopened)
                assertEquals(opened.storageIdentity, reopened.storageIdentity)
                fixture.databases.switchTo(reopened)

                advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
                runCurrent()
                assertTrue(routed.timeoutCalls.isEmpty())
                assertTrue(routed.reactionTimeoutCalls.isEmpty())
                assertEquals(MessageStatus.ENROUTE, fake.getPacketByPersistedId(targets.unclaimed)?.status)
                assertEquals(MessageStatus.ENROUTE, fake.getPacketByPersistedId(targets.claim.id)?.status)
                assertEquals(MessageStatus.ENROUTE, fake.getReactionByPacketId(targets.reactionPacketId)?.status)

                advanceTimeBy(2.milliseconds)
                runCurrent()
                assertEquals(2, routed.timeoutCalls.size)
                assertEquals(1, routed.reactionTimeoutCalls.size)
                assertTrue(routed.timeoutCalls.all { it.storageIdentity == opened.storageIdentity })
                assertTrue(routed.timeoutCalls.all { it.armedSource === opened.source })
                assertNull(routed.timeoutCalls.single { it.id == targets.unclaimed }.expectedAttemptToken)
                assertEquals(
                    targets.claim.attemptToken,
                    routed.timeoutCalls.single { it.id == targets.claim.id }.expectedAttemptToken,
                )
                assertEquals(targets.reactionPacketId, routed.reactionTimeoutCalls.single().packetId)
                assertTrue(routed.reactionTimeoutCalls.single().armedSource === opened.source)
                assertTrue(fixture.timedOut(targets.unclaimed, Routing.Error.TIMEOUT.value))
                assertTrue(fixture.timedOut(targets.claim.id, Routing.Error.TIMEOUT.value))
                assertEquals(MessageStatus.ERROR, fake.getReactionByPacketId(targets.reactionPacketId)?.status)
                assertEquals(
                    Routing.Error.TIMEOUT.value,
                    fake.getReactionByPacketId(targets.reactionPacketId)?.routingError,
                )
                assertNull(fake.getActiveAttemptToken(targets.claim.id))
            } finally {
                fixture.shutdown()
                if (fixture.databases.currentDb.value === opened) reopened.close() else opened.close()
            }
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `deadlines after disconnect do not write into a replacement storage`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val storageA = databases.currentDb.value
            val fakeA = FakePacketRepository()
            val fakeB = FakePacketRepository()
            val stores = mutableMapOf(storageA.storageIdentity to fakeA)
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = stores,
                    delegate = fakeA,
                )
            val fixture = fixture(repository = fakeA, handlerRepository = routed, databases = databases)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val targets = seedDeadlineTargets(fakeA, rowTime)
            try {
                fixture.handler.rearmSendAckTimeouts()
                runCurrent()
                assertEquals(2, routed.enrouteRequests.single().size)
                assertEquals(1, routed.reactionRequests.size)

                fixture.radio.disconnect()
                fixture.client.disconnect()
                runCurrent()
                fixture.databases.switchToNewDatabase()
                val storageB = fixture.databases.currentDb.value
                assertNotEquals(storageA.storageIdentity, storageB.storageIdentity)
                fakeB.publishMessageSource(storageB.source)
                stores[storageB.storageIdentity] = fakeB
                val replacement = seedDeadlineTargets(fakeB, rowTime)

                advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
                runCurrent()
                assertTrue(routed.timeoutCalls.isEmpty())
                assertTrue(routed.reactionTimeoutCalls.isEmpty())
                assertEquals(MessageStatus.ENROUTE, fakeB.getPacketByPersistedId(replacement.unclaimed)?.status)
                assertEquals(MessageStatus.ENROUTE, fakeB.getPacketByPersistedId(replacement.claim.id)?.status)
                assertEquals(
                    MessageStatus.ENROUTE,
                    fakeB.getReactionByPacketId(replacement.reactionPacketId)?.status,
                )
                assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(targets.unclaimed)?.status)
                assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(targets.claim.id)?.status)
                assertEquals(
                    MessageStatus.ENROUTE,
                    fakeA.getReactionByPacketId(targets.reactionPacketId)?.status,
                )
            } finally {
                fixture.shutdown()
            }
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `a re-arm pass superseded mid-read restarts and arms replacement rows against their own storage`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val storageA = databases.currentDb.value
            val fakeA = FakePacketRepository()
            val fakeB = FakePacketRepository()
            val stores = mutableMapOf(storageA.storageIdentity to fakeA)
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = stores,
                    delegate = fakeA,
                )
            val fixture = fixture(repository = fakeA, handlerRepository = routed, databases = databases)
            val contactKey = "0" + NodeAddress.numToDefaultId(PEER)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val id = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 781L)
            fakeA.seedPacket(
                id,
                contactKey = contactKey,
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 781,
                    status = MessageStatus.ENROUTE,
                    time = rowTime,
                ),
                receivedTime = rowTime,
            )
            val replacementDatabases = mutableListOf<MeshtasticDatabase>()
            val replacementSources = mutableListOf<DatabaseSource>()
            // The replacement is admitted while the packet enumeration is still in flight, so the rows this pass
            // holds were read from storage A after storage B was already published. The switch fires once: a restart
            // pass must re-read the live publication coherently, not switch again.
            routed.onEnrouteRead = onEnrouteRead@{
                if (replacementDatabases.isNotEmpty()) return@onEnrouteRead
                databases.switchToNewDatabase()
                val storageB = databases.currentDb.value
                replacementDatabases += storageB
                replacementSources += storageB.source
                fakeB.publishMessageSource(storageB.source)
                stores[storageB.storageIdentity] = fakeB
                fakeB.seedPacket(
                    id,
                    contactKey = contactKey,
                    packet =
                    DataPacket(
                        to = NodeAddress.numToDefaultId(PEER),
                        bytes = null,
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                        id = 781,
                        status = MessageStatus.ENROUTE,
                        time = rowTime,
                    ),
                    receivedTime = rowTime,
                )
            }
            val armedAt = testScheduler.currentTime

            fixture.handler.rearmSendAckTimeouts()
            runCurrent()
            // The torn pass armed nothing.
            assertTrue(routed.timeoutCalls.isEmpty())
            assertTrue(routed.reactionTimeoutCalls.isEmpty())

            advanceTimeBy(PacketHandlerImpl.REARM_RESTART_PAUSE)
            runCurrent()
            // The restart re-read the live publication: one torn pass, one coherent pass.
            assertEquals(2, routed.enrouteRequests.size)
            assertEquals(
                listOf(listOf(0L), listOf(0L)),
                routed.enrouteRequests.map { rows -> rows.map { it.attemptToken } },
            )
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - PacketHandlerImpl.REARM_RESTART_PAUSE - 1.milliseconds)
            runCurrent()
            assertTrue(routed.timeoutCalls.isEmpty())
            assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(id)?.status)

            advanceTimeBy(2.milliseconds)
            runCurrent()
            assertTrue(testScheduler.currentTime - armedAt > PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds)
            val storageB = replacementDatabases.single()
            assertEquals(storageB.storageIdentity, routed.timeoutCalls.single().storageIdentity)
            assertTrue(routed.timeoutCalls.single().armedSource === replacementSources.single())
            assertNull(routed.timeoutCalls.single().expectedAttemptToken)
            assertEquals(MessageStatus.ERROR, fakeB.getPacketByPersistedId(id)?.status)
            assertEquals(Routing.Error.TIMEOUT.value, fakeB.storedRoutingError(id))
            assertEquals(MessageStatus.ENROUTE, fakeA.getPacketByPersistedId(id)?.status)
            storageA.close()
            fixture.shutdown()
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `a re-arm pass superseded during the reaction read restarts and arms the replacement reaction`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val storageA = databases.currentDb.value
            val fakeA = FakePacketRepository()
            val fakeB = FakePacketRepository()
            val stores = mutableMapOf(storageA.storageIdentity to fakeA)
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = stores,
                    delegate = fakeA,
                )
            val fixture = fixture(repository = fakeA, handlerRepository = routed, databases = databases)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val enrouteReaction =
                Reaction(
                    replyId = 82,
                    user = User.Builder().also { u -> u.id = NodeAddress.numToDefaultId(PEER) }.build(),
                    emoji = "👍",
                    timestamp = rowTime,
                    snr = null,
                    rssi = null,
                    hopsAway = 0,
                    packetId = 782,
                    status = MessageStatus.ENROUTE,
                )
            fakeA.seedReaction(enrouteReaction)
            val replacementDatabases = mutableListOf<MeshtasticDatabase>()
            val replacementSources = mutableListOf<DatabaseSource>()
            // The switch lands while the reaction enumeration is in flight, so the pass holds storage A's row after
            // storage B was already published. The switch fires once: a restart pass must re-read the live
            // publication coherently, not switch again.
            routed.onEnrouteReactionRead = onEnrouteReactionRead@{
                if (replacementDatabases.isNotEmpty()) return@onEnrouteReactionRead
                databases.switchToNewDatabase()
                val storageB = databases.currentDb.value
                replacementDatabases += storageB
                replacementSources += storageB.source
                fakeB.publishMessageSource(storageB.source)
                stores[storageB.storageIdentity] = fakeB
                fakeB.seedReaction(enrouteReaction)
            }
            val armedAt = testScheduler.currentTime

            fixture.handler.rearmSendAckTimeouts()
            runCurrent()
            // The torn pass armed nothing.
            assertTrue(routed.timeoutCalls.isEmpty())
            assertTrue(routed.reactionTimeoutCalls.isEmpty())

            advanceTimeBy(PacketHandlerImpl.REARM_RESTART_PAUSE)
            runCurrent()
            // The restart re-read the live publication: one torn pass, one coherent pass.
            assertEquals(2, routed.enrouteRequests.size)
            assertTrue(routed.enrouteRequests.all { it.isEmpty() })
            assertEquals(2, routed.reactionRequests.size)
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - PacketHandlerImpl.REARM_RESTART_PAUSE - 1.milliseconds)
            runCurrent()
            assertTrue(routed.reactionTimeoutCalls.isEmpty())
            assertEquals(MessageStatus.ENROUTE, fakeA.getReactionByPacketId(782)?.status)

            advanceTimeBy(2.milliseconds)
            runCurrent()
            assertTrue(testScheduler.currentTime - armedAt > PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds)
            val storageB = replacementDatabases.single()
            assertEquals(storageB.storageIdentity, routed.reactionTimeoutCalls.single().storageIdentity)
            assertTrue(routed.reactionTimeoutCalls.single().armedSource === replacementSources.single())
            assertEquals(782, routed.reactionTimeoutCalls.single().packetId)
            assertEquals(MessageStatus.ERROR, fakeB.getReactionByPacketId(782)?.status)
            assertEquals(Routing.Error.TIMEOUT.value, fakeB.getReactionByPacketId(782)?.routingError)
            assertEquals(MessageStatus.ENROUTE, fakeA.getReactionByPacketId(782)?.status)
            storageA.close()
            fixture.shutdown()
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `a re-arm pass superseded by a same-storage reopen restarts and still arms the reopened pool`() = runTest {
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            val databases = FakeDatabaseProvider()
            val storage = databases.currentDb.value
            val fake = FakePacketRepository()
            val routed =
                StorageScopedPacketRepository(
                    currentStorageIdentity = { databases.currentDb.value.storageIdentity },
                    stores = mutableMapOf(storage.storageIdentity to fake),
                    delegate = fake,
                )
            val fixture = fixture(repository = fake, handlerRepository = routed, databases = databases)
            val contactKey = "0" + NodeAddress.numToDefaultId(PEER)
            val rowTime = start.toEpochMilliseconds() + testScheduler.currentTime
            val id = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 791L)
            fake.seedPacket(
                id,
                contactKey = contactKey,
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 791,
                    status = MessageStatus.ENROUTE,
                    time = rowTime,
                ),
                receivedTime = rowTime,
            )
            val reopened = getInMemoryDatabaseBuilder().build().also { it.storageIdentity = storage.storageIdentity }
            assertNotEquals(storage, reopened)
            assertEquals(storage.storageIdentity, reopened.storageIdentity)
            // The reopen lands mid-read: same storage, different pool and publication revision, so the pass must
            // restart rather than arm the superseded handle.
            routed.onEnrouteRead = { databases.switchTo(reopened) }
            val armedAt = testScheduler.currentTime

            fixture.handler.rearmSendAckTimeouts()
            runCurrent()
            // The torn pass armed nothing.
            assertTrue(routed.timeoutCalls.isEmpty())

            advanceTimeBy(PacketHandlerImpl.REARM_RESTART_PAUSE)
            runCurrent()
            // The restart re-read the live publication: one torn pass, one coherent pass.
            assertEquals(2, routed.enrouteRequests.size)
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - PacketHandlerImpl.REARM_RESTART_PAUSE - 1.milliseconds)
            runCurrent()
            assertTrue(routed.timeoutCalls.isEmpty())

            advanceTimeBy(2.milliseconds)
            runCurrent()
            assertTrue(testScheduler.currentTime - armedAt > PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds)
            assertEquals(1, routed.timeoutCalls.size)
            assertEquals(storage.storageIdentity, routed.timeoutCalls.single().storageIdentity)
            assertTrue(routed.timeoutCalls.single().armedSource === reopened.source)
            assertTrue(routed.timeoutCalls.single().armedSource.sameStorageKey == storage.source.sameStorageKey)
            assertNull(routed.timeoutCalls.single().expectedAttemptToken)
            assertTrue(fixture.timedOut(id, Routing.Error.TIMEOUT.value))
            reopened.close()
            storage.close()
            fixture.shutdown()
        } finally {
            appClock = Clock.System
        }
    }

    @Test
    fun `a dispatched send that fails as disconnected is marked ERROR after its session is gone`() = runTest {
        // Regression: Unconfirmed plus Disconnected fell through and the write was refused by a lease already gone.
        val fixture = fixture()
        fixture.seedRow(801)
        val outgoing = packet(801)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        fixture.radio.disconnect()
        fixture.client.disconnect()
        runCurrent()
        assertTrue(fixture.applied(outgoing, MessageStatus.ERROR) > 0)
        assertEquals(LocalSendError.CONNECTION_LOST, fixture.repository.storedRoutingError(fixture.persistedId(801)))
        fixture.shutdown()
    }

    @Test
    fun `a send still waiting in the SDK queue when the link drops is marked connection lost`() = runTest {
        val fixture = fixture()
        fixture.seedRow(811)
        fixture.seedRow(812)
        assertTrue(fixture.handler.sendToRadio(packet(811)))
        assertTrue(fixture.handler.sendToRadio(packet(812)))
        runCurrent()
        assertEquals(listOf(811), fixture.sentTextIds())

        fixture.radio.disconnect()
        fixture.client.disconnect()
        runCurrent()
        assertTrue(fixture.applied(packet(812), MessageStatus.ERROR) > 0)
        assertEquals(LocalSendError.CONNECTION_LOST, fixture.repository.storedRoutingError(fixture.persistedId(812)))
        fixture.shutdown()
    }

    @Test
    fun `a send whose ACK wait times out becomes TIMEOUT without any app timer`() = runTest {
        // Regression: AckTimeout not projected, so the row waits for a re-arm that never comes while connected.
        val fixture = fixture()
        fixture.seedRow(901)
        val outgoing = packet(901)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        advanceTimeBy(6.seconds)
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertTrue(fixture.timedOut(fixture.persistedId(901), Routing.Error.TIMEOUT.value))
        assertEquals(0, fixture.applied(outgoing, MessageStatus.ERROR))
        fixture.shutdown()
    }

    @Test
    fun `a status write still lands when the database is republished while the session is active`() = runTest {
        // Regression: gating the status write on the selected database alone drops it after an in-session republish.
        val fixture = fixture()
        val outgoing = packet(902)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        fixture.seedRow(902)
        fixture.databases.switchToNewDatabase()
        advanceTimeBy(PacketHandlerImpl.PERSISTED_STATUS_RETRY_DELAY)
        runCurrent()
        assertEquals(2, fixture.applied(outgoing, MessageStatus.ENROUTE))
        fixture.shutdown()
    }

    @Test
    fun `a status waits for a row the sender writes seconds after queueing`() = runTest {
        // Regression: a 1 s wait dropped ENROUTE for a row a busy database wrote late, and the next connect re-sent it.
        val fixture = fixture()
        val outgoing = packet(903)
        assertTrue(fixture.handler.sendToRadio(outgoing))
        runCurrent()
        advanceTimeBy(5.seconds)
        fixture.seedRow(903)
        advanceTimeBy(PacketHandlerImpl.PERSISTED_STATUS_RETRY_DELAY)
        runCurrent()

        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(fixture.persistedId(903))?.status)
        fixture.shutdown()
    }

    @Test
    fun `reconnect re-arms a persisted timeout for the selected database`() = runTest {
        val fixture = fixture()
        fixture.repository.seedPacket(
            PERSISTED_ID,
            contactKey = "0!000001c8",
            packet =
            DataPacket(
                bytes = null,
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 741,
                status = MessageStatus.ENROUTE,
                time = 0,
            ),
        )
        fixture.handler.rearmSendAckTimeouts()
        advanceTimeBy(PacketHandlerImpl.REARM_GRACE)
        runCurrent()
        assertTrue(fixture.timedOut(PERSISTED_ID, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a stale re-arm timeout never fails a replacement claim that reuses the packet ID`() = runTest {
        val fixture = fixture()
        val queued =
            fixture.repository.saveQueuedPacket(
                myNodeNum = LOCAL_NODE,
                contactKey = "0" + NodeAddress.numToDefaultId(PEER),
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 742,
                    status = MessageStatus.QUEUED,
                    time = 0,
                ),
                receivedTime = 0L,
            )
        val first = assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
        fixture.handler.rearmSendAckTimeouts()
        runCurrent()
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(first, refusedBeforeSend = true),
        )
        val second = assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
        assertNotEquals(first.attemptToken, second.attemptToken)

        advanceTimeBy(PacketHandlerImpl.REARM_GRACE)
        runCurrent()

        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(queued.id)?.status)
        assertFalse(fixture.timedOut(queued.id, Routing.Error.TIMEOUT.value))

        fixture.handler.rearmSendAckTimeouts()
        runCurrent()
        advanceTimeBy(PacketHandlerImpl.REARM_GRACE)
        runCurrent()

        assertTrue(fixture.timedOut(queued.id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a re-armed timeout armed before any claim cannot fail a newer claim with the same packet ID`() = runTest {
        val fixture = fixture()
        val id = fixture.persistedId(743)
        fixture.repository.seedPacket(
            id,
            contactKey = "0" + NodeAddress.numToDefaultId(PEER),
            packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = null,
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 743,
                status = MessageStatus.QUEUED,
                time = 0,
            ),
        )
        fixture.repository.updateMessageStatus(id, MessageStatus.ENROUTE)
        fixture.handler.rearmSendAckTimeouts()
        runCurrent()

        fixture.repository.updateMessageStatus(id, MessageStatus.QUEUED)
        val queued = fixture.repository.getQueuedPackets().single { it.id == id }
        assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(id, queued.ownerToken))
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(id)?.status)

        advanceTimeBy(PacketHandlerImpl.REARM_GRACE)
        runCurrent()

        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(id)?.status)
        assertFalse(fixture.timedOut(id, Routing.Error.TIMEOUT.value))

        fixture.handler.rearmSendAckTimeouts()
        runCurrent()
        advanceTimeBy(PacketHandlerImpl.REARM_GRACE)
        runCurrent()

        assertTrue(fixture.timedOut(id, Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `reconnect gives a message resent long after it was written the rest of its ACK window`() = runTest {
        // Regression: the re-arm counted from the row's original timestamp, leaving a resend only REARM_GRACE.
        val start = Instant.fromEpochMilliseconds(EPOCH_MILLIS)
        appClock =
            object : Clock {
                override fun now() = start + testScheduler.currentTime.milliseconds
            }
        try {
            resendThenReconnectAfter(2.minutes)
        } finally {
            appClock = Clock.System
        }
    }

    private suspend fun TestScope.resendThenReconnectAfter(offline: Duration) {
        val fixture = fixture()
        fixture.repository.seedPacket(
            fixture.persistedId(751),
            contactKey = "0" + NodeAddress.numToDefaultId(PEER),
            packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = null,
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 751,
                status = MessageStatus.QUEUED,
                time = 0,
            ),
        )
        assertTrue(fixture.handler.sendToRadio(packet(751)))
        runCurrent()
        fixture.queueStatus(751, result = 0)
        runCurrent()
        fixture.radio.disconnect()
        fixture.client.disconnect()
        runCurrent()
        advanceTimeBy(offline)
        fixture.radio.connect()
        fixture.handler.rearmSendAckTimeouts()
        runCurrent()
        val rest = PacketHandlerImpl.SEND_ACK_TIMEOUT - offline
        advanceTimeBy(rest - 1.seconds)
        runCurrent()
        assertFalse(fixture.timedOut(fixture.persistedId(751), Routing.Error.TIMEOUT.value))
        advanceTimeBy(2.seconds)
        runCurrent()
        assertTrue(fixture.timedOut(fixture.persistedId(751), Routing.Error.TIMEOUT.value))
        fixture.shutdown()
    }

    @Test
    fun `a data packet goes out under its persisted ID with its reply and emoji`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = "👍".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = 1,
                replyId = 77,
                wantAck = true,
                emoji = 1,
            )
                .also { it.id = 901 }

        fixture.handler.sendData(packet)
        runCurrent()

        val sent = fixture.transport.outboundPackets().single { it.decoded?.portnum == PortNum.TEXT_MESSAGE_APP }
        assertEquals(901, sent.id)
        assertEquals(LOCAL_NODE, sent.from)
        assertEquals(PEER, sent.to)
        assertEquals(1, sent.channel)
        assertTrue(sent.want_ack)
        assertEquals(77, sent.decoded?.reply_id)
        assertEquals(1, sent.decoded?.emoji)
        assertEquals(MessageStatus.QUEUED, packet.status)
        assertTrue(packet.time > 0)
        fixture.shutdown()
    }

    @Test
    fun `a data packet without its own hop limit goes out with firmware's default rather than zero`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, bytes = "x".encodeUtf8(), dataType = PortNum.ATAK_PLUGIN.value)

        fixture.handler.sendData(packet)
        runCurrent()

        val sent = fixture.transport.outboundPackets().single { it.decoded?.portnum == PortNum.ATAK_PLUGIN }
        assertEquals(NodeAddress.NODENUM_BROADCAST, sent.to)
        assertEquals(packet.id, sent.id)
        // HOP_RELIABLE in firmware's MeshTypes.h; the handshake here carries no LoRa config.
        assertEquals(3, sent.hop_limit)
        fixture.shutdown()
    }

    @Test
    fun `a data packet without an ID takes the next ID from the SDK client's counter`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, bytes = "x".encodeUtf8(), dataType = PortNum.ATAK_PLUGIN.value)

        fixture.handler.sendData(packet)

        // RadioClient.nextPacketId steps its counter by one, so the SDK's own next send cannot reuse the row's ID.
        assertEquals(packet.id + 1, fixture.client.nextPacketId().raw)
        fixture.shutdown()
    }

    @Test
    fun `a direct message on the PKI channel is encrypted to the stored key on channel 0`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = "hi".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                channel = NodeAddress.PKC_CHANNEL_INDEX,
            )

        fixture.handler.sendData(packet)
        runCurrent()

        val sent = fixture.transport.outboundPackets().single { it.decoded?.portnum == PortNum.TEXT_MESSAGE_APP }
        assertTrue(sent.pki_encrypted)
        assertEquals(PEER_KEY, sent.public_key)
        assertEquals(0, sent.channel)
        fixture.shutdown()
    }

    @Test
    fun `a data packet the session refuses is marked failed and throws`() = runTest {
        val fixture = fixture()
        fixture.radio.disconnect()
        val packet = DataPacket(to = NodeAddress.ID_BROADCAST, bytes = "x".encodeUtf8(), dataType = 1, time = 0)

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet) }

        assertFalse(failure.permanent)
        assertEquals(MessageStatus.ERROR, packet.status)
        assertEquals(0L, packet.time)
        fixture.shutdown()
    }

    @Test
    fun `a send bound to a database that has switched away refuses at the submit`() = runTest {
        val fixture = fixture()
        val admitted = fixture.databases.currentDb.value.source
        val packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = "👍".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                replyId = 77,
                wantAck = true,
                emoji = 1,
            )
                .also { it.id = 905 }
        // The caller read its token while this database was current and the switch lands before the submit reads the
        // current one. The send must refuse instead of riding the replacement database's radio session.
        fixture.databases.switchToNewDatabase()

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet, admitted) }
        assertFalse(failure.permanent)
        runCurrent()

        assertEquals(MessageStatus.ERROR, packet.status)
        assertTrue(fixture.sentTextIds().isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a send bound to the database that is still current transmits exactly once`() = runTest {
        val fixture = fixture()
        val admitted = fixture.databases.currentDb.value.source
        val packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = "👍".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                replyId = 77,
                wantAck = true,
                emoji = 1,
            )
                .also { it.id = 906 }

        fixture.handler.sendData(packet, admitted)
        runCurrent()

        assertEquals(listOf(906), fixture.sentTextIds())
        fixture.shutdown()
    }

    @Test
    fun `a data packet over the encoded Data limit is refused before it is queued`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(
                to = NodeAddress.ID_BROADCAST,
                bytes = ByteString.of(*ByteArray(300) { 0x42 }),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet) }
        runCurrent()

        assertTrue(failure.permanent)
        assertTrue(failure.message.orEmpty().contains("Message too long"))
        assertEquals(MessageStatus.ERROR, packet.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a zero port packet is permanently rejected with error status before any dispatch`() = runTest {
        val fixture = fixture()
        val packet = DataPacket(to = NodeAddress.ID_BROADCAST, bytes = "x".encodeUtf8(), dataType = 0)

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet) }
        runCurrent()

        assertTrue(failure.permanent)
        assertEquals(MessageStatus.ERROR, packet.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a direct message to an unknown node ID is permanently rejected before any dispatch`() = runTest {
        val fixture = fixture()
        val packet =
            DataPacket(
                to = "!peer-name",
                bytes = "x".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet) }
        runCurrent()

        assertTrue(failure.permanent)
        assertEquals(
            "Unknown node ID !peer-name was not accepted by the app's radio session",
            failure.message,
        )
        assertEquals(MessageStatus.ERROR, packet.status)
        assertTrue(fixture.sentTextIds().isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a direct message to an unseen numeric node transmits`() = runTest {
        val fixture = fixture()
        val unseen = 999
        val packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(unseen),
                bytes = "x".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
            )
                .also { it.id = 907 }

        fixture.handler.sendData(packet)
        runCurrent()

        val sent = fixture.transport.outboundPackets().single { it.decoded?.portnum == PortNum.TEXT_MESSAGE_APP }
        assertEquals(907, sent.id)
        assertEquals(unseen, sent.to)
        assertEquals(MessageStatus.QUEUED, packet.status)
        fixture.shutdown()
    }

    @Test
    fun `cancelling a claimed send while its claim validation resolves arms the guarded deadline`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        val claim = claimedRow(fixture, 971)
        val resolving = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCheck = true
        scripted.beforeCurrentClaim = { _ ->
            if (firstCheck) {
                firstCheck = false
                resolving.complete(Unit)
                release.await()
            }
        }
        var thrown: Throwable? = null
        val send = launch {
            try {
                fixture.handler.sendQueuedData(claim)
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        runCurrent()
        assertTrue(resolving.isCompleted)
        assertTrue(fixture.sendPacedIds.isEmpty())
        send.cancel()
        release.complete(Unit)
        runCurrent()
        send.join()

        assertIs<CancellationException>(thrown)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT - 1.milliseconds)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        advanceTimeBy(2.milliseconds)
        runCurrent()
        assertTrue(fixture.timedOut(claim.id, Routing.Error.TIMEOUT.value))
        assertTrue(fixture.sendPacedIds.isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `cancelling a superseded claim does not arm a deadline for its replacement`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        val claimA = claimedRow(fixture, 974)
        val resolving = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var firstCheck = true
        scripted.beforeCurrentClaim = { current ->
            if (current == claimA && firstCheck) {
                firstCheck = false
                resolving.complete(Unit)
                release.await()
            }
        }
        var thrown: Throwable? = null
        val send = launch {
            try {
                fixture.handler.sendQueuedData(claimA)
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        runCurrent()
        assertTrue(resolving.isCompleted)
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
        )
        val claimB =
            assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claimA.id, claimA.owner.opaqueToken()))
        assertNotEquals(claimA.attemptToken, claimB.attemptToken)
        send.cancel()
        release.complete(Unit)
        runCurrent()
        send.join()

        assertIs<CancellationException>(thrown)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        assertEquals(claimB.attemptToken, fixture.repository.getActiveAttemptToken(claimB.id))
        fixture.shutdown()
    }

    @Test
    fun `a claimed send with a zero attempt token refuses before submit without arming a timeout`() = runTest {
        val fixture = fixture()
        val claim = claimedRow(fixture, 972)
        val invalid = claim.copy(persisted = claim.persisted.copy(attemptToken = 0L))

        val refusal = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(invalid) }

        assertFalse(refusal.permanent)
        assertEquals(MessageStatus.ERROR, invalid.packet.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertEquals(claim.attemptToken, fixture.repository.getActiveAttemptToken(claim.id))
        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        fixture.shutdown()
    }

    @Test
    fun `a claimed send with a missing source refuses before submit`() = runTest {
        val fixture = fixture()
        val claim = claimedRow(fixture, 941)
        val invalid = claim.copy(persisted = claim.persisted.copy(source = null))

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(invalid) }

        assertFalse(failure.permanent)
        assertEquals(MessageStatus.ERROR, invalid.packet.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        fixture.shutdown()
    }

    @Test
    fun `a claimed send refuses before submit when its claim identity is not the active attempt`() = runTest {
        val fixture = fixture()
        val claim = claimedRow(fixture, 942)
        val variants =
            listOf(
                "wrong owner" to claim.copy(owner = DatabaseOwner("another-storage")),
                "wrong token" to
                    claim.copy(
                        persisted =
                        claim.persisted.copy(
                            packet = claim.packet.copy(),
                            attemptToken = claim.attemptToken + 1,
                        ),
                    ),
                "wrong packet id" to
                    claim.copy(
                        persisted =
                        claim.persisted.copy(
                            packet = claim.packet.copy(id = 999),
                            attemptToken = claim.attemptToken,
                        ),
                    ),
                "wrong source" to
                    claim.copy(
                        persisted =
                        claim.persisted.copy(
                            packet = claim.packet.copy(),
                            source = DatabaseSource(),
                            attemptToken = claim.attemptToken,
                        ),
                    ),
            )
        for ((label, forged) in variants) {
            val failure =
                assertFailsWith<RadioRequestRejectedException>(label) { fixture.handler.sendQueuedData(forged) }
            assertFalse(failure.permanent, label)
            assertTrue(fixture.sendPacedIds.isEmpty(), label)
            assertTrue(fixture.sentTextIds().isEmpty(), label)
            assertTrue(fixture.repository.applyOutgoingQueueStatusCalls.isEmpty(), label)
        }
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        assertEquals(claim.attemptToken, fixture.repository.getActiveAttemptToken(claim.id))
        fixture.shutdown()
    }

    @Test
    fun `a claimed send refuses before submit when claim validation throws`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        scripted.beforeCurrentClaim = { error("claim validation failed") }
        val claim = claimedRow(fixture, 945)

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure.permanent)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        fixture.shutdown()
    }

    @Test
    fun `a claimed send submits without re-resolving its timeout identity`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        scripted.resolveOutgoing = { error("claimed send must not resolve the row") }
        scripted.enroute = { error("claimed send must not read enroute rows") }
        scripted.attemptToken = { error("claimed send must not read the current attempt token") }
        val claim = claimedRow(fixture, 944)

        fixture.handler.sendQueuedData(claim)
        runCurrent()

        assertEquals(listOf(944), fixture.sentTextIds())
        assertEquals(listOf(944), fixture.sendPacedIds)
        fixture.shutdown()
    }

    @Test
    fun `a claimed send refuses before submit when the database changes during validation`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        val claim = claimedRow(fixture, 946)
        var firstCheck = true
        scripted.beforeCurrentClaim = { _ ->
            if (firstCheck) {
                firstCheck = false
                fixture.databases.switchToNewDatabase()
            }
        }

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure.permanent)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a claimed send refuses before submit when the session changes during validation`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        val claim = claimedRow(fixture, 947)
        var firstCheck = true
        scripted.beforeCurrentClaim = { _ ->
            if (firstCheck) {
                firstCheck = false
                fixture.radio.disconnect()
            }
        }

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claim) }

        assertFalse(failure.permanent)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a direct unbound send still transmits when timeout lookup fails`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        scripted.resolveOutgoing = { error("lookup failed") }
        val packet = dataPacket(948)

        fixture.handler.sendData(packet)
        runCurrent()

        assertEquals(listOf(948), fixture.sentTextIds())
        assertEquals(listOf(948), fixture.sendPacedIds)
        assertTrue(packet.time > 0)
        fixture.shutdown()
    }

    @Test
    fun `a current claim transmits exactly once`() = runTest {
        val fixture = fixture()
        val claim = claimedRow(fixture, 949)

        fixture.handler.sendQueuedData(claim)
        runCurrent()

        assertEquals(listOf(949), fixture.sentTextIds())
        assertEquals(listOf(949), fixture.sendPacedIds)
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claim.id)?.status)
        fixture.shutdown()
    }

    @Test
    fun `a claim superseded before entry refuses without touching the replacement`() = runTest {
        val fixture = fixture()
        val claimA = claimedRow(fixture, 973)
        assertEquals(
            QueuedSettlementOutcome.Applied,
            fixture.repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
        )
        val claimB =
            assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(claimA.id, claimA.owner.opaqueToken()))
        assertNotEquals(claimA.attemptToken, claimB.attemptToken)

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendQueuedData(claimA) }

        assertFalse(failure.permanent)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(claimB.id)?.status)
        assertEquals(claimB.attemptToken, fixture.repository.getActiveAttemptToken(claimB.id))

        fixture.handler.sendQueuedData(claimB)
        runCurrent()
        assertEquals(listOf(973), fixture.sendPacedIds)
        assertEquals(listOf(973), fixture.sentTextIds())
        fixture.shutdown()
    }

    @Test
    fun `a persisted data send bound to a source without its claim refuses before submit`() = runTest {
        val fixture = fixture()
        val source = fixture.databases.currentDb.value.source
        fixture.repository.publishMessageSource(source)
        val packet = dataPacket(906)

        val failure = assertFailsWith<RadioRequestRejectedException> { fixture.handler.sendData(packet, source) }

        assertFalse(failure.permanent)
        assertEquals(MessageStatus.ERROR, packet.status)
        assertTrue(fixture.sendPacedIds.isEmpty())
        assertTrue(fixture.sentTextIds().isEmpty())
        fixture.shutdown()
    }

    @Test
    fun `a reaction send with a source token transmits without a data timeout lookup`() = runTest {
        val fake = FakePacketRepository()
        val scripted = ScriptedPacketRepository(fake)
        val fixture = fixture(repository = fake, handlerRepository = scripted)
        scripted.resolveOutgoing = { error("reaction must not look up a data timeout") }
        scripted.enroute = { error("reaction must not read enroute data") }
        scripted.attemptToken = { error("reaction must not read a data attempt token") }
        val admitted = fixture.databases.currentDb.value.source
        val reaction =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = "👍".encodeUtf8(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                replyId = 77,
                wantAck = true,
                emoji = 1,
            )
                .also { it.id = 951 }

        fixture.handler.sendData(reaction, admitted)
        runCurrent()

        assertEquals(listOf(951), fixture.sentTextIds())
        fixture.shutdown()
    }

    private data class DeadlineTargets(
        val unclaimed: PersistedPacketId,
        val claim: QueuedClaim.Claimed,
        val reactionPacketId: Int,
    )

    private suspend fun seedDeadlineTargets(fake: FakePacketRepository, rowTime: Long): DeadlineTargets {
        val contactKey = "0" + NodeAddress.numToDefaultId(PEER)
        val unclaimed = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 771L)
        fake.seedPacket(
            unclaimed,
            contactKey = contactKey,
            packet =
            DataPacket(
                to = NodeAddress.numToDefaultId(PEER),
                bytes = null,
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 771,
                status = MessageStatus.ENROUTE,
                time = rowTime,
            ),
            receivedTime = rowTime,
        )
        val queued =
            fake.saveQueuedPacket(
                myNodeNum = LOCAL_NODE,
                contactKey = contactKey,
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 772,
                    status = MessageStatus.QUEUED,
                    time = rowTime,
                ),
                receivedTime = rowTime,
            )
        val claim = assertIs<QueuedClaim.Claimed>(fake.claimQueuedPacket(queued.id, queued.ownerToken))
        fake.seedReaction(
            Reaction(
                replyId = 82,
                user = User.Builder().also { u -> u.id = NodeAddress.numToDefaultId(PEER) }.build(),
                emoji = "👍",
                timestamp = rowTime,
                snr = null,
                rssi = null,
                hopsAway = 0,
                packetId = 773,
                status = MessageStatus.ENROUTE,
            ),
        )
        return DeadlineTargets(unclaimed = unclaimed, claim = claim, reactionPacketId = 773)
    }

    private suspend fun claimedRow(fixture: Fixture, id: Int): QueuedClaim.Claimed {
        val source = fixture.databases.currentDb.value.source
        fixture.repository.publishMessageSource(source)
        val queued =
            fixture.repository.saveQueuedPacket(
                myNodeNum = LOCAL_NODE,
                contactKey = "0" + NodeAddress.numToDefaultId(PEER),
                packet = dataPacket(id),
                receivedTime = 0L,
            )
        return assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
    }

    private suspend fun TestScope.fixture(
        sendPacedOverride: ((RadioSessionContext, MeshPacket) -> PacedMessageHandle?)? = null,
        repository: FakePacketRepository = FakePacketRepository(),
        handlerRepository: PacketRepository = repository,
        databases: FakeDatabaseProvider = FakeDatabaseProvider(),
    ): Fixture {
        repository.publishMessageSource(databases.currentDb.value.source)
        val transport =
            FakeRadioTransport(TransportIdentity("fake:outgoing"), autoHandshake = true, nodeNum = LOCAL_NODE)
        val client =
            RadioClient.Builder()
                .transport(transport)
                .storage(InMemoryStorageProvider())
                .coroutineContext(backgroundScope.coroutineContext)
                .autoSyncTimeOnConnect(false)
                .sendAckTimeout(PacketHandlerImpl.SEND_ACK_TIMEOUT)
                .build()
        client.connect()
        val radio =
            FakeRadioInterfaceService(backgroundScope).apply {
                setDeviceAddress("tselected")
                connect()
                this.client = client
            }
        val service = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
        val sendPacedIds = mutableListOf<Int>()
        val radioService =
            object : RadioInterfaceService by radio {
                override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? {
                    sendPacedIds += packet.id
                    val overrideFn = sendPacedOverride
                    return when {
                        overrideFn != null -> overrideFn(session, packet)
                        radio.isSessionActive(session) -> client.sendPaced(packet)
                        else -> null
                    }
                }
            }
        val handler =
            PacketHandlerImpl(
                lazy { handlerRepository },
                databases,
                radioService,
                service,
                nodeManager(),
                backgroundScope.asServiceScope(),
            )
        return Fixture(handler, repository, databases, service, radio, transport, client, sendPacedIds)
    }

    /**
     * Routes queued-send enumeration and timeout writes through the store registered for the current database's storage
     * identity, so a reopened pool over the same storage shares one store while a distinct replacement storage resolves
     * to its own store.
     */
    private class StorageScopedPacketRepository(
        private val currentStorageIdentity: () -> String,
        private val stores: MutableMap<String, FakePacketRepository>,
        delegate: FakePacketRepository,
    ) : PacketRepository by delegate {
        data class TimeoutCall(
            val storageIdentity: String,
            val armedSource: DatabaseSource,
            val id: PersistedPacketId,
            val packetId: Int,
            val expectedAttemptToken: Long?,
        )

        data class ReactionTimeoutCall(
            val storageIdentity: String,
            val armedSource: DatabaseSource,
            val id: PersistedReactionId,
            val packetId: Int,
        )

        val enrouteRequests = mutableListOf<List<PersistedPacket>>()
        val reactionRequests = mutableListOf<List<PersistedReaction>>()
        val timeoutCalls = mutableListOf<TimeoutCall>()
        val reactionTimeoutCalls = mutableListOf<ReactionTimeoutCall>()

        /** Runs inside [getEnroutePackets] once its rows resolved, so a test can land a switch mid-read. */
        var onEnrouteRead: () -> Unit = {}

        /** Runs inside [getEnrouteReactions] once its rows resolved, so a test can land a switch mid-read. */
        var onEnrouteReactionRead: () -> Unit = {}

        private fun currentStore(): FakePacketRepository = stores.getValue(currentStorageIdentity())

        override suspend fun getEnroutePackets(): List<PersistedPacket> = currentStore().getEnroutePackets().also {
            onEnrouteRead()
            enrouteRequests += it
        }

        override suspend fun getEnrouteReactions(): List<PersistedReaction> =
            currentStore().getEnrouteReactions().also {
                onEnrouteReactionRead()
                reactionRequests += it
            }

        override suspend fun timeOutEnroutePacket(
            id: PersistedPacketId,
            packetId: Int,
            routingError: Int,
            armedSource: DatabaseSource,
            expectedAttemptToken: Long?,
        ): Boolean {
            timeoutCalls += TimeoutCall(currentStorageIdentity(), armedSource, id, packetId, expectedAttemptToken)
            return currentStore().timeOutEnroutePacket(id, packetId, routingError, armedSource, expectedAttemptToken)
        }

        override suspend fun timeOutEnrouteReaction(
            id: PersistedReactionId,
            packetId: Int,
            routingError: Int,
            armedSource: DatabaseSource,
        ): Boolean {
            reactionTimeoutCalls += ReactionTimeoutCall(currentStorageIdentity(), armedSource, id, packetId)
            return currentStore().timeOutEnrouteReaction(id, packetId, routingError, armedSource)
        }
    }

    private class ScriptedPacketRepository(private val delegate: FakePacketRepository) : PacketRepository by delegate {
        var resolveOutgoing: suspend (MeshPacket) -> PersistedPacket? = { delegate.resolveOutgoingPacket(it) }

        var enroute: suspend () -> List<PersistedPacket> = { delegate.getEnroutePackets() }

        var attemptToken: suspend (PersistedPacketId) -> Long? = { delegate.getActiveAttemptToken(it) }

        var beforeCurrentClaim: suspend (QueuedClaim.Claimed) -> Unit = {}

        override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? = resolveOutgoing(packet)

        override suspend fun getEnroutePackets(): List<PersistedPacket> = enroute()

        override suspend fun getActiveAttemptToken(id: PersistedPacketId): Long? = attemptToken(id)

        override suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T? {
            beforeCurrentClaim(claim)
            return delegate.withCurrentQueuedClaim(claim, block)
        }
    }

    private class Fixture(
        val handler: PacketHandlerImpl,
        val repository: FakePacketRepository,
        val databases: FakeDatabaseProvider,
        val service: FakeServiceRepository,
        val radio: FakeRadioInterfaceService,
        val transport: FakeRadioTransport,
        val client: RadioClient,
        /** Every packet ID passed to the radio submission, whether or not the SDK admitted it. */
        val sendPacedIds: List<Int>,
    ) {
        suspend fun shutdown() {
            client.disconnect()
            databases.close()
        }

        fun queueStatus(id: Int, result: Int) {
            val status =
                QueueStatus.Builder()
                    .also {
                        it.mesh_packet_id = id
                        it.res = result
                    }
                    .build()
            transport.injectFrame(FromRadio.Builder().also { it.queueStatus = status }.build().toFrame())
        }

        fun seedRow(id: Int, destination: Int = PEER) {
            repository.seedPacket(
                persistedId(id),
                contactKey = "0" + NodeAddress.numToDefaultId(destination),
                packet =
                DataPacket(
                    to = NodeAddress.numToDefaultId(destination),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = id,
                    status = MessageStatus.QUEUED,
                ),
            )
        }

        fun persistedId(id: Int) = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = id.toLong())

        fun applied(packet: MeshPacket, status: MessageStatus) =
            repository.applyOutgoingQueueStatusCalls.count { it == packet to status }

        fun appliedData(id: Int, status: MessageStatus) =
            repository.applyOutgoingQueueStatusCalls.count { (packet, packetStatus) ->
                packet.id == id && packetStatus == status
            }

        /** Whether a timeout actually failed row [id], not just whether one was attempted. */
        suspend fun timedOut(id: PersistedPacketId, routingError: Int) =
            repository.getPacketByPersistedId(id)?.status == MessageStatus.ERROR &&
                repository.storedRoutingError(id) == routingError

        fun sentTextIds(): List<Int> =
            transport.outboundPackets().filter { it.decoded?.portnum == PortNum.TEXT_MESSAGE_APP }.map { it.id }
    }

    private fun nodeManager(): NodeManager = FakeNodeManager().also {
        it.setMyNodeNum(LOCAL_NODE)
        it.putNode(Node(num = PEER, user = User.Builder().also { u -> u.public_key = PEER_KEY }.build()))
    }

    private fun dataPacket(id: Int, destination: Int = PEER): DataPacket = DataPacket(
        to = NodeAddress.numToDefaultId(destination),
        bytes = null,
        dataType = PortNum.TEXT_MESSAGE_APP.value,
        id = id,
        status = MessageStatus.QUEUED,
        time = 0,
    )

    private fun packet(id: Int, destination: Int = PEER): MeshPacket = MeshPacket.Builder()
        .also {
            it.id = id
            it.from = LOCAL_NODE
            it.to = destination
            it.want_ack = true
            it.decoded = Data.Builder().also { data -> data.portnum = PortNum.TEXT_MESSAGE_APP }.build()
        }
        .build()

    private companion object {
        const val LOCAL_NODE = 123
        const val PEER = 456
        val PEER_KEY = ByteArray(32) { 0x2B.toByte() }.toByteString()
        val PERSISTED_ID = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = 456L)
        const val EPOCH_MILLIS = 1_800_000_000_000L
    }
}
