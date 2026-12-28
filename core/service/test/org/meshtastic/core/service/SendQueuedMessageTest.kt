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
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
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
        val byId = mutableMapOf<PersistedPacketId, PersistedPacket>()
        val byLegacyId = mutableMapOf<Int, PersistedPacket>()
        val claimed = mutableListOf<PersistedPacketId>()
        val legacyClaimed = mutableListOf<Int>()
        val rolledBack = mutableListOf<PersistedPacketId>()

        var claimCommitted: CompletableDeferred<Unit>? = null
        var holdClaimReturn: CompletableDeferred<Unit>? = null

        override suspend fun claimQueuedPacket(id: PersistedPacketId): PersistedPacket? {
            claimed += id
            claimCommitted?.complete(Unit)
            holdClaimReturn?.await()
            return byId[id]
        }

        override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int): PersistedPacket? {
            legacyClaimed += packetId
            return byLegacyId[packetId]
        }

        override suspend fun rollbackEnroutePacket(id: PersistedPacketId): Boolean {
            rolledBack += id
            return true
        }
    }

    private fun queued(text: String, to: String = "dest", id: Int = 0) = DataPacket(
        to = to,
        bytes = text.encodeToByteArray().toByteString(),
        dataType = 1,
        id = id,
        status = MessageStatus.QUEUED,
    )

    @Test
    fun `a queued packet is sent and the job succeeds`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val packet = queued("Hello")
        claims.byId[packetId] = PersistedPacket(packetId, packet)

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(listOf(packet), radioController.sentPackets)
        // An unbound claim carries no token: only the queue's own row identity binds a send.
        assertEquals(listOf(null), radioController.sentAdmittedSources)
        assertEquals(listOf(packetId), claims.claimed)
        assertEquals(emptyList(), claims.rolledBack)
    }

    @Test
    fun `a claimed row sends under the database token it was claimed from`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        val source = DatabaseSource()
        claims.byId[packetId] = PersistedPacket(packetId, queued("Hello"), source)

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Success, outcome)
        assertEquals(listOf(packetId), claims.claimed)
        assertEquals(listOf(source), radioController.sentAdmittedSources)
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
    fun `a failed send rolls the packet back to queued and retries`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 12345L)
        claims.byId[packetId] = PersistedPacket(packetId, queued("Hello"))
        radioController.throwOnSend = true

        val outcome = sender.run(packetId.uuid, packetId.myNodeNum, 0)

        assertEquals(WorkOutcome.Retry, outcome)
        assertEquals(listOf(packetId), claims.rolledBack)
    }

    @Test
    fun `two queued rows with the same mesh packet id both survive and send`() = runTest {
        val firstId = PersistedPacketId(myNodeNum = 123, uuid = 1L)
        val secondId = PersistedPacketId(myNodeNum = 123, uuid = 2L)
        claims.byId[firstId] = PersistedPacket(firstId, queued("first", "!aaaa0001", id = 77))
        claims.byId[secondId] = PersistedPacket(secondId, queued("second", "!aaaa0001", id = 77))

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
        claims.byId[stalledId] = PersistedPacket(stalledId, queued("stalled", "!aaaa0001"))
        claims.byId[otherId] = PersistedPacket(otherId, queued("other", "!bbbb0002"))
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
        claims.byLegacyId[meshPacketId] = PersistedPacket(persistedId, packet)

        val legacyOutcome = sender.run(0L, 0, meshPacketId)
        claims.byId[persistedId] = PersistedPacket(persistedId, packet.copy(status = MessageStatus.ENROUTE))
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
    }

    @Test
    fun `cancellation while a committed claim returns still sends or rolls the packet back`() = runTest {
        val packetId = PersistedPacketId(myNodeNum = 123, uuid = 5L)
        claims.byId[packetId] = PersistedPacket(packetId, queued("Hello"))
        val committed = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        claims.claimCommitted = committed
        claims.holdClaimReturn = hold

        val job = launch { sender.run(packetId.uuid, packetId.myNodeNum, 0) }
        committed.await()
        job.cancel()
        hold.complete(Unit)
        job.join()

        assertTrue(radioController.sentPackets.isNotEmpty() || claims.rolledBack == listOf(packetId))
    }
}
