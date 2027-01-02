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
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SendQueuedMessageTest {
    private val claims = FakeQueuedPacketClaims()
    private val radioController = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
    private val sender = SendQueuedMessage(claims, radioController)

    private class FakeQueuedPacketClaims : QueuedPacketClaims {
        val queued = mutableMapOf<PersistedPacketId, PersistedPacket>()
        val legacyQueued = mutableMapOf<Int, PersistedPacket>()
        val statuses = mutableMapOf<PersistedPacketId, MessageStatus>()
        val pending = mutableSetOf<PersistedPacketId>()
        val deferred = mutableSetOf<PersistedPacketId>()
        val foreign = mutableSetOf<PersistedPacketId>()
        val pendingLegacy = mutableSetOf<Int>()
        val claimed = mutableListOf<PersistedPacketId>()
        val legacyClaimed = mutableListOf<Int>()
        val claimedOwners = mutableListOf<String?>()
        val failed = mutableListOf<QueuedClaim.Claimed>()
        val rolledBack = mutableListOf<QueuedClaim.Claimed>()
        val rollbackRefusals = mutableListOf<Boolean>()
        var failureOutcome: QueuedSettlementOutcome? = null
        var getQueuedPacketsCalls = 0
        var refreshResolvesPending = false
        var onGetQueuedPackets: suspend () -> Unit = {}

        var claimCommitted: CompletableDeferred<Unit>? = null
        var holdClaimReturn: CompletableDeferred<Unit>? = null

        val owner = DatabaseOwner("storage-1")
        var source = DatabaseSource()
        private var nextAttemptToken = 1L

        fun enqueue(row: PersistedPacket, status: MessageStatus? = row.packet.status) {
            queued[row.id] = row
            statuses[row.id] = status ?: MessageStatus.UNKNOWN
        }

        fun enqueueLegacy(packetId: Int, row: PersistedPacket, status: MessageStatus? = row.packet.status) {
            enqueue(row, status)
            legacyQueued[packetId] = row
        }

        fun status(id: PersistedPacketId): MessageStatus? = statuses[id]

        override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim {
            claimed += id
            claimedOwners += expectedOwner
            val claim = resolveClaim(id)
            claimCommitted?.complete(Unit)
            holdClaimReturn?.await()
            return claim
        }

        override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?): QueuedClaim {
            legacyClaimed += packetId
            claimedOwners += expectedOwner
            if (packetId in pendingLegacy) return QueuedClaim.PendingRegistration
            val row = legacyQueued[packetId] ?: return QueuedClaim.Unavailable
            return claimRow(row)
        }

        override suspend fun getQueuedPackets(): List<PersistedQueuedPacket> {
            getQueuedPacketsCalls += 1
            onGetQueuedPackets()
            if (refreshResolvesPending) {
                pending.clear()
                pendingLegacy.clear()
            }
            return queued.values.map { PersistedQueuedPacket(it.id, owner.opaqueToken()) }
        }

        private fun resolveClaim(id: PersistedPacketId): QueuedClaim {
            if (id in pending) return QueuedClaim.PendingRegistration
            if (id in deferred) return QueuedClaim.Deferred
            if (id in foreign) return QueuedClaim.Unavailable
            val row = queued[id] ?: return QueuedClaim.Unavailable
            return claimRow(row)
        }

        private fun claimRow(row: PersistedPacket): QueuedClaim {
            val status = statuses.getOrPut(row.id) { row.packet.status ?: MessageStatus.UNKNOWN }
            if (status != MessageStatus.QUEUED) return QueuedClaim.AlreadyHandled
            statuses[row.id] = MessageStatus.ENROUTE
            return QueuedClaim.Claimed(
                persisted = row.copy(source = source, attemptToken = nextAttemptToken++),
                owner = owner,
            )
        }

        override suspend fun rollbackEnroutePacket(
            claim: QueuedClaim.Claimed,
            refusedBeforeSend: Boolean,
        ): QueuedSettlementOutcome {
            currentCoroutineContext().ensureActive()
            rolledBack += claim
            rollbackRefusals += refusedBeforeSend
            failureOutcome?.let {
                failureOutcome = null
                return it
            }
            if (!refusedBeforeSend || statuses[claim.id] != MessageStatus.ENROUTE) {
                return QueuedSettlementOutcome.Rejected
            }
            statuses[claim.id] = MessageStatus.QUEUED
            return QueuedSettlementOutcome.Applied
        }

        override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome {
            currentCoroutineContext().ensureActive()
            failed += claim
            failureOutcome?.let {
                failureOutcome = null
                return it
            }
            if (statuses[claim.id] != MessageStatus.ENROUTE) return QueuedSettlementOutcome.Rejected
            statuses[claim.id] = MessageStatus.ERROR
            return QueuedSettlementOutcome.Applied
        }
    }

    private fun queued(text: String, to: String = "dest", id: Int = 1) = DataPacket(
        to = to,
        bytes = text.encodeToByteArray().toByteString(),
        dataType = 1,
        id = id,
        status = MessageStatus.QUEUED,
    )

    private fun assertClaim(expected: PersistedPacket, actual: QueuedClaim.Claimed) {
        assertEquals(expected.id, actual.id)
        assertEquals(expected.packet, actual.packet)
        assertEquals(claims.owner, actual.owner)
        assertEquals(claims.source, actual.source)
        assertTrue(actual.packet.id != 0)
        assertTrue(actual.attemptToken != 0L)
    }

    @Test
    fun `a legacy job without a stored token sends the source-bound claim it acquired`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val packet = queued("Hello")
        claims.enqueue(PersistedPacket(packetId, packet))

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(listOf(packet), radioController.sentPackets)
        assertClaim(PersistedPacket(packetId, packet), radioController.sentQueuedClaims.single())
        assertEquals(listOf(claims.source), radioController.sentAdmittedSources)
        assertEquals(listOf(claims.source), radioController.sentQueuedClaims.map { it.source })
        assertEquals(listOf<String?>(null), claims.claimedOwners)
        assertEquals(listOf(packetId), claims.claimed)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
    }

    @Test
    fun `a stale claim refusal maps its rejected rollback to success without retry`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12346L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        radioController.rejectOnSend = true
        claims.failureOutcome = QueuedSettlementOutcome.Rejected

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(emptyList(), claims.failed)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
    }

    @Test
    fun `a disconnected radio retries without claiming the packet`() = runTest {
        radioController.setConnectionState(ConnectionState.Disconnected)

        val outcome = sender.run(12345L, 123, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.claimed)
    }

    @Test
    fun `a job without any packet id fails`() = runTest {
        val outcome = sender.run(0L, 0, 0)

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(emptyList(), claims.claimed)
        assertEquals(emptyList(), claims.legacyClaimed)
    }

    @Test
    fun `a restored pending registration refreshes once and retries without sending`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.pending += packetId

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
    }

    @Test
    fun `a restored legacy pending registration refreshes once and retries without sending`() = runTest {
        val meshPacketId = 77
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 9L)
        claims.enqueueLegacy(meshPacketId, PersistedPacket(packetId, queued("Hello", id = meshPacketId)))
        claims.pendingLegacy += meshPacketId

        val outcome = sender.run(0L, 0, meshPacketId)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(meshPacketId, meshPacketId), claims.legacyClaimed)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a pending owner bound claim refreshes queued rows and reclaims with the same owner`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 10L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        claims.pending += packetId
        claims.refreshResolvesPending = true

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a")

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertEquals(listOf<String?>("owner-a", "owner-a"), claims.claimedOwners)
        assertEquals(listOf(row.packet), radioController.sentPackets)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a pending legacy claim refreshes queued rows and reclaims the same legacy id`() = runTest {
        val meshPacketId = 78
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 11L)
        claims.enqueueLegacy(meshPacketId, PersistedPacket(packetId, queued("Hello", id = meshPacketId)))
        claims.pendingLegacy += meshPacketId
        claims.refreshResolvesPending = true

        val outcome = sender.run(0L, 0, meshPacketId)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(meshPacketId, meshPacketId), claims.legacyClaimed)
        assertEquals(listOf<String?>(null, null), claims.claimedOwners)
        assertEquals(listOf("Hello"), radioController.sentPackets.map { it.text })
    }

    @Test
    fun `a pending claim whose reclaim is deferred retries after one refresh`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.pending += packetId
        claims.refreshResolvesPending = true
        claims.onGetQueuedPackets = { claims.deferred += packetId }

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a")

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a pending claim whose reclaim is foreign unavailable fails without sending`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 13L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.pending += packetId
        claims.refreshResolvesPending = true
        claims.onGetQueuedPackets = { claims.foreign += packetId }

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a")

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a deferred claim retries without sending or consuming the row`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.deferred += packetId

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(0, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId), claims.claimed)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `a deferred definite refusal settlement retries and keeps the claim enroute`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        radioController.rejectOnSend = true
        claims.failureOutcome = QueuedSettlementOutcome.Deferred

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
    }

    @Test
    fun `a deferred permanent refusal settlement retries and keeps the claim enroute`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val row = PersistedPacket(packetId, queued("too long"))
        claims.enqueue(row)
        radioController.onSendMessage = {
            throw org.meshtastic.core.repository.RadioRequestRejectedException("Message too long", permanent = true)
        }
        claims.failureOutcome = QueuedSettlementOutcome.Deferred

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.failed.single())
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
    }

    @Test
    fun `an already handled row succeeds without sending`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.enqueue(
            PersistedPacket(packetId, queued("Hello").copy(status = MessageStatus.DELIVERED)),
            status = MessageStatus.DELIVERED,
        )

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
    }

    @Test
    fun `an unavailable row fails without sending`() = runTest {
        val outcome = sender.run(12345L, 123, 0)

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a row owned by another database is unavailable and stays queued`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.foreign += packetId

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "other-owner")

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(0, claims.getQueuedPacketsCalls)
        assertEquals(listOf<String?>("other-owner"), claims.claimedOwners)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a definite pre-send refusal rolls the exact claim back to queued and retries`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        // The row was claimed under a source the radio submit must re-see: the rollback carries exactly it.
        val claimedSource = DatabaseSource()
        claims.source = claimedSource
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        radioController.rejectOnSend = true

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(claimedSource, claims.rolledBack.single().source)
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `an ambiguous send failure leaves the row enroute and a retry does not duplicate it`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        radioController.throwOnSend = true

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))

        radioController.throwOnSend = false
        val retryOutcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, retryOutcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
    }

    @Test
    fun `two queued rows with the same mesh packet id both survive and send`() = runTest {
        val firstId = PersistedPacketId(myNodeNum = 123, uuid = 1L)
        val secondId = PersistedPacketId(myNodeNum = 123, uuid = 2L)
        claims.enqueue(PersistedPacket(firstId, queued("first", "!aaaa0001", id = 77)))
        claims.enqueue(PersistedPacket(secondId, queued("second", "!aaaa0001", id = 77)))

        val firstOutcome = sender.run(firstId.uuid, firstId.myNodeNum, 0)
        val secondOutcome = sender.run(secondId.uuid, secondId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, firstOutcome)
        assertEquals(WorkOutcome.Success, secondOutcome)
        assertEquals(listOf("first", "second"), radioController.sentPackets.map { it.text })
        assertEquals(listOf(firstId, secondId), claims.claimed)
    }

    @Test
    fun `a stalled radio send does not block an unrelated claimed row`() = runTest {
        val stalledId = PersistedPacketId(myNodeNum = 123, uuid = 1L)
        val otherId = PersistedPacketId(myNodeNum = 123, uuid = 2L)
        claims.enqueue(PersistedPacket(stalledId, queued("stalled", "!aaaa0001")))
        claims.enqueue(PersistedPacket(otherId, queued("other", "!bbbb0002")))
        val stalledSendStarted = CompletableDeferred<Unit>()
        val releaseStalledSend = CompletableDeferred<Unit>()
        radioController.onSendMessage = { packet ->
            if (packet.text == "stalled") {
                stalledSendStarted.complete(Unit)
                releaseStalledSend.await()
            }
        }

        val stalledOutcome = async { sender.run(stalledId.uuid, stalledId.myNodeNum, 0) }
        stalledSendStarted.await()
        val otherOutcome = sender.run(otherId.uuid, otherId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, otherOutcome)
        assertEquals(listOf("other"), radioController.sentPackets.map { it.text })

        releaseStalledSend.complete(Unit)
        assertEquals(WorkOutcome.Success, stalledOutcome.await())
        assertEquals(setOf("stalled", "other"), radioController.sentPackets.mapNotNull { it.text }.toSet())
    }

    @Test
    fun `legacy and UUID jobs coexist without duplicate send`() = runTest {
        val meshPacketId = 77
        val persistedId = PersistedPacketId(myNodeNum = 123, uuid = 9L)
        val packet = queued("upgrade", "!aaaa0001", id = meshPacketId)
        claims.enqueueLegacy(meshPacketId, PersistedPacket(persistedId, packet))

        val legacyOutcome = sender.run(0L, 0, meshPacketId)
        val stableOutcome = sender.run(persistedId.uuid, persistedId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, legacyOutcome)
        assertEquals(WorkOutcome.Success, stableOutcome)
        assertEquals(listOf("upgrade"), radioController.sentPackets.map { it.text })
        assertEquals(listOf(meshPacketId), claims.legacyClaimed)
        assertEquals(listOf(persistedId), claims.claimed)
    }

    @Test
    fun `a legacy job fails without sending when the packet id is ambiguous`() = runTest {
        val outcome = sender.run(0L, 0, 77)

        assertEquals(WorkOutcome.Failure, outcome)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
    }

    @Test
    fun `cancellation while a committed claim returns rolls that claim back non-cancellably`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 5L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        val committed = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        claims.claimCommitted = committed
        claims.holdClaimReturn = hold

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0) }
        committed.await()
        job.cancel()
        hold.complete(Unit)
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `a permanent pre-submit rejection fails the row without rollback or retry`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val row = PersistedPacket(packetId, queued("too long"))
        claims.enqueue(row)
        radioController.onSendMessage = {
            throw org.meshtastic.core.repository.RadioRequestRejectedException("Message too long", permanent = true)
        }

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Failure, outcome)
        assertClaim(row, claims.failed.single())
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
        assertEquals(MessageStatus.ERROR, claims.status(packetId))
    }

    @Test
    fun `an owner bound job passes its binding to the claim and retries pending registration`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        claims.pending += packetId

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a")

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf<String?>("owner-a", "owner-a"), claims.claimedOwners)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `cancellation while a refreshed claim returns rolls that claim back non-cancellably`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 14L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        claims.pending += packetId
        claims.refreshResolvesPending = true
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        claims.onGetQueuedPackets = {
            refreshStarted.complete(Unit)
            releaseRefresh.await()
        }

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a") }
        refreshStarted.await()
        job.cancel()
        releaseRefresh.complete(Unit)
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(1, claims.getQueuedPacketsCalls)
        assertEquals(listOf(packetId, packetId), claims.claimed)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `cancellation after the send starts leaves the claim enroute without rolling back`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 5L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))
        val sendStarted = CompletableDeferred<Unit>()
        val releaseSend = CompletableDeferred<Unit>()
        radioController.onSendMessage = {
            sendStarted.complete(Unit)
            releaseSend.await()
        }

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0) }
        sendStarted.await()
        job.cancel()
        releaseSend.complete(Unit)
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(emptyList(), radioController.sentPackets)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(emptyList(), claims.rollbackRefusals)
        assertEquals(MessageStatus.ENROUTE, claims.status(packetId))
    }

    @Test
    fun `a confirmed refusal settles source bound while cancellation propagates`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 6L)
        val claimedSource = DatabaseSource()
        claims.source = claimedSource
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)
        radioController.onSendMessage = {
            currentCoroutineContext()[Job]?.cancel()
            throw RadioRequestRejectedException("Data packet")
        }

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0) }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals(emptyList(), radioController.sentPackets)
        assertClaim(row, claims.rolledBack.single())
        assertEquals(claimedSource, claims.rolledBack.single().source)
        assertEquals(listOf(true), claims.rollbackRefusals)
        assertEquals(MessageStatus.QUEUED, claims.status(packetId))
    }

    @Test
    fun `a confirmed permanent refusal settles while cancellation propagates`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 7L)
        val claimedSource = DatabaseSource()
        claims.source = claimedSource
        val row = PersistedPacket(packetId, queued("too long"))
        claims.enqueue(row)
        radioController.onSendMessage = {
            currentCoroutineContext()[Job]?.cancel()
            throw RadioRequestRejectedException("Message too long", permanent = true)
        }

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0) }
        job.join()

        assertTrue(job.isCancelled)
        assertClaim(row, claims.failed.single())
        assertEquals(claimedSource, claims.failed.single().source)
        assertEquals(emptyList(), claims.rolledBack)
        assertEquals(MessageStatus.ERROR, claims.status(packetId))
    }

    @Test
    fun `a new job with an empty or whitespace owner token fails closed before claiming`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 8L)
        claims.enqueue(PersistedPacket(packetId, queued("Hello")))

        for (ownerToken in listOf("", "   ")) {
            val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = ownerToken)

            assertEquals(WorkOutcome.Failure, outcome)
            assertEquals(emptyList(), claims.claimed)
            assertEquals(emptyList(), radioController.sentPackets)
            assertEquals(MessageStatus.QUEUED, claims.status(packetId))
        }
    }

    @Test
    fun `a bound job carries its owning token through the claim`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 9L)
        val row = PersistedPacket(packetId, queued("Hello"))
        claims.enqueue(row)

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0, ownerToken = "owner-a")

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(listOf<String?>("owner-a"), claims.claimedOwners)
        assertEquals(listOf(packetId), claims.claimed)
        assertEquals(listOf(row.packet), radioController.sentPackets)
    }
}
