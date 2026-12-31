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
package org.meshtastic.core.data.repository

import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.cachedIn
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.cash.turbine.test
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.DbFlowStalledException
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.ContactSettings
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.paging.PagingDataTestPresenter
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.User
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

abstract class CommonPacketRepositoryTest {

    protected lateinit var dbProvider: FakeDatabaseProvider

    /**
     * The one scheduler this fixture runs on: the repository's dispatchers and every subclass's [runTest] share it, so
     * repository delays always advance with the test's own clock.
     */
    protected val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = testDispatcher, io = testDispatcher, default = testDispatcher)

    private companion object {
        /** Virtual-time window drained before the count is read; a scheduled retry lands inside it. */
        private const val RETRY_DRAIN_MS = 60_000L
    }

    protected lateinit var repository: PacketRepositoryImpl

    @BeforeTest
    fun setupRepo() {
        dbProvider = FakeDatabaseProvider()
        repository = PacketRepositoryImpl(dbProvider, dispatchers)
    }

    @AfterTest
    fun tearDown() {
        dbProvider.close()
    }

    @Test
    fun `savePacket persists and retrieves waypoints`() = runTest(testDispatcher) {
        val myNodeNum = 1
        val contact = "contact"

        // Ensure my_node is present so getMessageCount finds the packet
        dbProvider.currentDb.value
            .nodeInfoDao()
            .setMyNodeInfo(
                MyNodeEntity(
                    myNodeNum = myNodeNum,
                    model = "model",
                    firmwareVersion = "1.0",
                    minAppVersion = 0,
                    hasWifi = false,
                ),
            )

        val packet = DataPacket(to = "0!ffffffff", bytes = okio.ByteString.EMPTY, dataType = 1, id = 123)

        repository.savePacket(myNodeNum, contact, packet, 1000L)

        // Verify it was saved.
        val count = repository.getMessageCount(contact)
        assertEquals(1, count)
    }

    @Test
    fun `clearAllUnreadCounts works with real DB`() = runTest(testDispatcher) {
        repository.clearAllUnreadCounts()
        // No exception thrown
    }

    @Test
    fun `same mesh packet id persists as distinct durable rows`() = runTest(testDispatcher) {
        val first =
            DataPacket(
                to = "!aaaa0001",
                bytes = "first".encodeToByteArray().toByteString(),
                dataType = 1,
                id = 77,
                status = MessageStatus.QUEUED,
            )
        val second =
            DataPacket(
                to = "!aaaa0001",
                bytes = "second".encodeToByteArray().toByteString(),
                dataType = 1,
                id = 77,
                status = MessageStatus.QUEUED,
            )

        val firstId = repository.savePacket(0, "0!aaaa0001", first, 1L)
        val secondId = repository.savePacket(0, "0!aaaa0001", second, 2L)
        val meshPacket =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = 1
                    wb.to = 0xAAAA0001.toInt()
                    wb.id = 77
                    wb.decoded = Data.Builder().also { wb -> wb.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                }
                .build()

        assertNotEquals(firstId, secondId)
        assertEquals("first", repository.getPacketByPersistedId(firstId)?.text)
        assertEquals("second", repository.getPacketByPersistedId(secondId)?.text)
        assertEquals(setOf(firstId, secondId), repository.getQueuedPackets().map { it.id }.toSet())
        assertNull(repository.getPacketByPacketIdIfUnique(77))
        assertNull(repository.updateOutgoingMessageStatus(meshPacket, MessageStatus.ENROUTE))
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(firstId)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(secondId)?.status)

        repository.updateMessageStatus(firstId, MessageStatus.ENROUTE)

        assertEquals(firstId, repository.updateOutgoingMessageStatus(meshPacket, MessageStatus.ENROUTE))
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(firstId)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(secondId)?.status)
    }

    @Test
    fun `queued row can be claimed for send only once`() = runTest(testDispatcher) {
        val queued =
            DataPacket(
                to = "!aaaa0001",
                bytes = "claim".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 81,
                status = MessageStatus.QUEUED,
            )
        val id = repository.savePacket(0, "0!aaaa0001", queued, 1L)

        val firstClaim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(id))

        assertEquals(MessageStatus.QUEUED, firstClaim.packet.status, "first caller owns the send")
        assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(id), "later caller must not send again")
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(id)?.status)
    }

    @Test
    fun `isCurrentQueuedClaim requires the active row owner packet id and token`() = runTest(testDispatcher) {
        val queued =
            DataPacket(
                to = "!aaaa0001",
                bytes = "claim identity".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 82,
                status = MessageStatus.QUEUED,
            )
        val source = dbProvider.currentDb.value.source
        val saved = repository.saveQueuedPacket(0, "0!aaaa0001", queued, 1L)
        val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))

        assertTrue(repository.isCurrentQueuedClaim(claim))
        assertFalse(repository.isCurrentQueuedClaim(claim.copy(owner = DatabaseOwner("another-storage"))))
        assertFalse(
            repository.isCurrentQueuedClaim(claim.copy(persisted = claim.persisted.copy(attemptToken = 0L))),
        )
        assertFalse(
            repository.isCurrentQueuedClaim(
                claim.copy(persisted = claim.persisted.copy(packet = claim.packet.copy(id = 83))),
            ),
        )
        assertFalse(
            repository.isCurrentQueuedClaim(
                claim.copy(persisted = claim.persisted.copy(attemptToken = claim.attemptToken + 1)),
            ),
        )
        assertFalse(repository.isCurrentQueuedClaim(claim.copy(persisted = claim.persisted.copy(source = null))))
        assertFalse(
            repository.isCurrentQueuedClaim(
                claim.copy(persisted = claim.persisted.copy(source = DatabaseSource())),
            ),
        )

        // Requeue and reclaim supersede the original tuple even when the packet id is reused.
        val origin = assertNotNull(repository.resendMessage(saved.id.uuid, packetId = queued.id, source = source))
        assertEquals(
            QueuedSettlementOutcome.Rejected,
            repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
        )
        assertFalse(repository.isCurrentQueuedClaim(claim))
        val replacement = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
        assertNotEquals(claim.attemptToken, replacement.attemptToken)
        assertTrue(repository.isCurrentQueuedClaim(replacement))
        assertFalse(repository.isCurrentQueuedClaim(claim))
    }

    @Test
    fun `withCurrentQueuedClaim runs only for the current database active claim`() = runTest(testDispatcher) {
        val queued =
            DataPacket(
                to = "!aaaa0001",
                bytes = "claim guard".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 84,
                status = MessageStatus.QUEUED,
            )
        val source = dbProvider.currentDb.value.source
        val saved = repository.saveQueuedPacket(0, "0!aaaa0001", queued, 1L)
        val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
        var calls = 0
        fun countCall(): Int {
            calls += 1
            return calls
        }

        assertEquals(1, repository.withCurrentQueuedClaim(claim) { countCall() })
        val staleClaims =
            listOf(
                claim.copy(owner = DatabaseOwner("another-storage")),
                claim.copy(persisted = claim.persisted.copy(attemptToken = 0L)),
                claim.copy(persisted = claim.persisted.copy(attemptToken = claim.attemptToken + 1)),
                claim.copy(persisted = claim.persisted.copy(packet = claim.packet.copy(id = 85))),
                claim.copy(persisted = claim.persisted.copy(packet = claim.packet.copy(id = 0))),
                claim.copy(persisted = claim.persisted.copy(source = null)),
                claim.copy(persisted = claim.persisted.copy(source = DatabaseSource())),
            )
        for (stale in staleClaims) {
            assertNull(repository.withCurrentQueuedClaim(stale) { countCall() })
        }
        assertEquals(1, calls)

        // Requeue and reclaim supersede the original tuple even when the packet id is reused.
        val origin = assertNotNull(repository.resendMessage(saved.id.uuid, packetId = queued.id, source = source))
        assertNull(repository.withCurrentQueuedClaim(claim) { countCall() })
        val replacement = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
        assertNotEquals(claim.attemptToken, replacement.attemptToken)
        assertNull(repository.withCurrentQueuedClaim(claim) { countCall() })
        assertEquals(2, repository.withCurrentQueuedClaim(replacement) { countCall() })

        // A resend with a new packet id also retires the prior claim in the same owning storage.
        val newOrigin = assertNotNull(repository.resendMessage(saved.id.uuid, packetId = 85, source = source))
        assertNull(repository.withCurrentQueuedClaim(replacement) { countCall() })
        val newReplacement =
            assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(newOrigin.id, newOrigin.ownerToken))
        assertNotEquals(replacement.attemptToken, newReplacement.attemptToken)
        assertNull(repository.withCurrentQueuedClaim(replacement) { countCall() })
        assertEquals(3, repository.withCurrentQueuedClaim(newReplacement) { countCall() })
        assertEquals(3, calls)
    }

    @Test
    fun `concurrent UUID and legacy claims produce one send owner`() = runTest(testDispatcher) {
        val racingRepository =
            PacketRepositoryImpl(
                dbProvider,
                CoroutineDispatchers(
                    main = testDispatcher,
                    io = Dispatchers.Default,
                    default = Dispatchers.Default,
                ),
            )
        val queued =
            DataPacket(
                to = "!aaaa0001",
                bytes = "upgrade race".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 86,
                status = MessageStatus.QUEUED,
            )
        val id = racingRepository.savePacket(0, "0!aaaa0001", queued, 1L)
        val start = CompletableDeferred<Unit>()
        val enteredProvider = Channel<Unit>(capacity = 2)
        val releaseProvider = CompletableDeferred<Unit>()
        dbProvider.beforeWithDb = {
            enteredProvider.send(Unit)
            releaseProvider.await()
        }
        val stableClaim =
            async(Dispatchers.Default) {
                start.await()
                racingRepository.claimQueuedPacket(id)
            }
        val legacyClaim =
            async(Dispatchers.Default) {
                start.await()
                racingRepository.claimQueuedPacketByPacketIdIfUnique(queued.id)
            }

        start.complete(Unit)
        repeat(2) { enteredProvider.receive() }
        releaseProvider.complete(Unit)
        val claims = listOf(stableClaim, legacyClaim).awaitAll()
        dbProvider.beforeWithDb = {}

        val claimed = claims.filterIsInstance<QueuedClaim.Claimed>()
        assertEquals(1, claimed.size, "one caller owns the send")
        assertEquals(1, claims.count { it is QueuedClaim.AlreadyHandled }, "one caller observes the claim")
        assertEquals(setOf(id), claimed.map { it.id }.toSet())
        assertEquals(MessageStatus.QUEUED, claimed.single().packet.status)
        assertEquals(MessageStatus.ENROUTE, racingRepository.getPacketByPersistedId(id)?.status)
    }

    @Test
    fun `legacy claim returns exact row identity and fails closed when ambiguous`() = runTest(testDispatcher) {
        val unique =
            DataPacket(
                to = "!aaaa0001",
                bytes = "unique".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 82,
                status = MessageStatus.QUEUED,
            )
        val uniqueId = repository.savePacket(0, "0!aaaa0001", unique, 1L)

        val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacketByPacketIdIfUnique(unique.id))

        assertEquals(uniqueId, claim.id)
        assertEquals(
            dbProvider.currentDb.value.source,
            claim.source,
            "the legacy claim carries the claiming database token",
        )
        assertEquals(MessageStatus.QUEUED, claim.packet.status)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(uniqueId)?.status)

        val colliding = unique.copy(id = 83, bytes = "first".encodeToByteArray().toByteString())
        val firstId = repository.savePacket(0, "0!aaaa0001", colliding, 2L)
        val secondId =
            repository.savePacket(
                0,
                "0!aaaa0001",
                colliding.copy(bytes = "second".encodeToByteArray().toByteString()),
                3L,
            )

        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacketByPacketIdIfUnique(colliding.id))
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(firstId)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(secondId)?.status)
    }

    @Test
    fun `failed-send rollback is exact and preserves a racing ACK`() = runTest(testDispatcher) {
        val packet =
            DataPacket(
                to = "!aaaa0001",
                bytes = "rollback".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 84,
                status = MessageStatus.QUEUED,
            )
        val ackedId = repository.savePacket(0, "0!aaaa0001", packet, 1L)
        val failedId = repository.savePacket(0, "0!aaaa0001", packet.copy(id = 85), 2L)
        val ackedClaim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(ackedId))
        val failedClaim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(failedId))

        repository.updateMessageStatus(ackedId, MessageStatus.DELIVERED)

        assertEquals(
            QueuedSettlementOutcome.Rejected,
            repository.rollbackEnroutePacket(ackedClaim, refusedBeforeSend = true),
            "ACK advanced the row beyond ENROUTE",
        )
        assertEquals(
            QueuedSettlementOutcome.Applied,
            repository.rollbackEnroutePacket(failedClaim, refusedBeforeSend = true),
            "the exact failed row is still ENROUTE",
        )
        assertEquals(MessageStatus.DELIVERED, repository.getPacketByPersistedId(ackedId)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(failedId)?.status)
    }

    @Test
    fun `outgoing status update ignores inbound and different-port ID collisions`() = runTest(testDispatcher) {
        val packetId = 91
        val outgoing =
            DataPacket(
                from = "^local",
                to = "!22222222",
                bytes = "outgoing".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = packetId,
                status = MessageStatus.QUEUED,
            )
        val inbound =
            DataPacket(
                from = "!33333333",
                to = "!11111111",
                bytes = "inbound".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = packetId,
                status = MessageStatus.RECEIVED,
            )
        val otherPort =
            DataPacket(
                from = "^local",
                to = "!22222222",
                bytes = byteArrayOf(1).toByteString(),
                dataType = PortNum.ADMIN_APP.value,
                id = packetId,
                status = MessageStatus.QUEUED,
            )
        val inboundId = repository.savePacket(0, "0!33333333", inbound, 1L)
        val otherPortId = repository.savePacket(0, "0!22222222", otherPort, 2L)
        val outgoingId = repository.savePacket(0, "0!22222222", outgoing, 3L)

        val updated =
            repository.updateOutgoingMessageStatus(
                MeshPacket.Builder()
                    .also { wb ->
                        wb.from = 0x11111111
                        wb.to = 0x22222222
                        wb.id = packetId
                        wb.decoded = Data.Builder().also { wb -> wb.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                    }
                    .build(),
                MessageStatus.ENROUTE,
            )

        assertEquals(outgoingId, updated)
        assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(outgoingId)?.status)
        assertEquals(MessageStatus.RECEIVED, repository.getPacketByPersistedId(inboundId)?.status)
        assertEquals(MessageStatus.QUEUED, repository.getPacketByPersistedId(otherPortId)?.status)
    }

    @Test
    fun `a limited history leaves filtered messages out without spending the limit on them`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            fun text(body: String, id: Int) = DataPacket(
                from = "!aaaa0001",
                to = "^all",
                bytes = body.encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = id,
                status = MessageStatus.RECEIVED,
            )
            repository.savePacket(0, contact, text("oldest", 1), 1L)
            repository.savePacket(0, contact, text("older", 2), 2L)
            repository.savePacket(0, contact, text("newer", 3), 3L)
            repository.savePacket(0, contact, text("filtered", 4), 4L, filtered = true)

            val messages =
                repository.getMessagesFrom(contact, limit = 2, includeFiltered = false, getNode = ::testNode).first()

            assertEquals(listOf("newer", "older"), messages.map { it.text })
        }

    @Test
    fun `reply lookups stay in the current conversation when packet IDs collide`() = runTest(testDispatcher) {
        val contactA = "0!aaaa0001"
        val contactB = "0!bbbb0002"
        val parentId = 77
        val parentB =
            DataPacket(
                from = "!bbbb0002",
                to = "^local",
                bytes = "parent B".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = parentId,
                status = MessageStatus.RECEIVED,
            )
        val parentA = parentB.copy(from = "!aaaa0001", bytes = "parent A".encodeToByteArray().toByteString())
        val replyB =
            DataPacket(
                from = "!bbbb0002",
                to = "^local",
                bytes = "reply B".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 78,
                status = MessageStatus.RECEIVED,
                replyId = parentId,
            )
        // Insert the wrong-conversation parent first so an old global LIMIT 1 lookup selects the wrong row.
        repository.savePacket(0, contactA, parentA, 1L)
        repository.savePacket(0, contactB, parentB, 2L)
        repository.savePacket(0, contactB, replyB, 3L)

        val messages = repository.getMessagesFrom(contactB, getNode = ::testNode).first()
        val reply = messages.single { it.packetId == replyB.id }
        val pagedParent =
            dbProvider.currentDb.value.packetDao().getPacketsByPacketIdAndContact(parentId, contactB).singleOrNull()

        assertEquals("parent B", reply.originalMessage?.text)
        assertEquals("parent B", pagedParent?.packet?.data?.text)
    }

    @Test
    fun `reply parent fails closed for same-conversation ID collisions`() = runTest(testDispatcher) {
        val contact = "0^all"
        val parentId = 44
        val firstParent =
            DataPacket(
                from = "!aaaa0001",
                to = "^all",
                bytes = "first parent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = parentId,
                status = MessageStatus.RECEIVED,
            )
        val secondParent =
            firstParent.copy(from = "!bbbb0002", bytes = "second parent".encodeToByteArray().toByteString())
        val reply =
            DataPacket(
                from = "!cccc0003",
                to = "^all",
                bytes = "ambiguous reply".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = 45,
                status = MessageStatus.RECEIVED,
                replyId = parentId,
            )
        repository.savePacket(0, contact, firstParent, 1L)
        repository.savePacket(0, contact, secondParent, 2L)
        repository.savePacket(0, contact, reply, 3L)

        val replyMessage =
            repository.getMessagesFrom(contact, getNode = ::testNode).first().single { it.packetId == reply.id }
        val pagedCandidates =
            dbProvider.currentDb.value.packetDao().getPacketsByPacketIdAndContact(parentId, contact)

        assertNull(replyMessage.originalMessage)
        assertEquals(2, pagedCandidates.size)
        assertNull(pagedCandidates.singleOrNull())
    }

    @Test
    fun `getMessagesFrom follows the active database across a device switch`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)

        repository.getMessagesFrom(contact, getNode = ::testNode).test {
            assertEquals(listOf("device A"), awaitItem().map { it.text })

            dbProvider.switchToNewDatabase()
            assertEquals(emptyList(), awaitItem().map { it.text })

            repository.savePacket(0, contact, textPacket(id = 2, text = "device B"), 2L)
            assertEquals(listOf("device B"), awaitItem().map { it.text })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a draft write scoped to a replaced database writes nothing into the replacement`() = runTest(testDispatcher) {
        val contact = "0^all"
        val tokenA = repository.activeSource()
        repository.setDraft(contact, "typed in A", tokenA)
        assertEquals("typed in A", repository.getDraft(contact, tokenA))

        dbProvider.switchToNewDatabase()
        val tokenB = repository.activeSource()

        // The flush captured under the replaced database persists nothing into the replacement, and reads
        // scoped to it are refused as well; the replacement's own flush is what lands.
        repository.setDraft(contact, "still typed in A", tokenA)
        assertNull(repository.getDraft(contact, tokenA), "a superseded token reads nothing")
        assertEquals("", repository.getDraft(contact, tokenB), "the replacement stores nothing from A's flush")

        repository.setDraft(contact, "typed in B", tokenB)
        assertEquals("typed in B", repository.getDraft(contact, tokenB))

        // And the replacement database's stored draft survives a further superseded write attempt.
        repository.setDraft(contact, "still typed in A", tokenA)
        assertEquals("typed in B", repository.getDraft(contact, tokenB))
    }

    @Test
    fun `a source-bound queued send refuses a replaced database and writes only its captured source`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val tokenA = repository.activeSource()
            val queuedA = textPacket(id = 1, text = "queued in A").copy(status = MessageStatus.QUEUED)
            val savedA = repository.saveQueuedPacketAdmitted(0, contact, queuedA, 1L, source = tokenA)
            assertNotNull(savedA)
            assertEquals("queued in A", repository.getPacketByPersistedId(savedA.id)?.text)

            dbProvider.switchToNewDatabase()
            val tokenB = repository.activeSource()
            val queuedForA = textPacket(id = 2, text = "late A").copy(status = MessageStatus.QUEUED)
            assertNull(repository.saveQueuedPacketAdmitted(0, contact, queuedForA, 2L, source = tokenA))
            assertNull(repository.getPacketByPersistedId(savedA.id), "the replacement stores nothing from A")
            assertEquals(0, repository.getMessageCount(contact), "the replacement stores nothing from A")

            val queuedB = textPacket(id = 3, text = "queued in B").copy(status = MessageStatus.QUEUED)
            val savedB = repository.saveQueuedPacketAdmitted(0, contact, queuedB, 3L, source = tokenB)
            assertNotNull(savedB)
            assertEquals("queued in B", repository.getPacketByPersistedId(savedB.id)?.text)
        }

    @Test
    fun `an admitted queued send retires the stored draft it submitted in the same write`() = runTest(testDispatcher) {
        val contact = "0^all"
        val tokenA = repository.activeSource()
        repository.setDraft(contact, "  submitted draft\n", tokenA)

        val queued = textPacket(id = 1, text = "submitted draft").copy(status = MessageStatus.QUEUED)
        val clear = DraftClear("submitted draft ")
        val saved =
            repository.saveQueuedPacketAdmitted(
                0,
                contact,
                queued,
                1L,
                source = tokenA,
                clearDraftMatching = clear,
            )
        assertNotNull(saved)
        assertTrue(clear.saveStarted, "the admitted entry marks the save boundary")
        assertTrue(clear.saveCommitted, "the committed transaction records its positive persisted result")
        assertEquals("", repository.getDraft(contact, tokenA), "the accepted send retires its stored draft")
        assertNotNull(repository.getPacketByPersistedId(saved.id), "the queued row itself is persisted")

        // Opposite padding and newlines on the submitted side match the exact stored bytes read in the transaction.
        repository.setDraft(contact, "submitted draft", tokenA)
        repository.saveQueuedPacketAdmitted(
            0,
            contact,
            textPacket(id = 2, text = "submitted draft").copy(status = MessageStatus.QUEUED),
            2L,
            source = tokenA,
            clearDraftMatching = DraftClear("\tsubmitted draft\r\n"),
        )
        assertEquals("", repository.getDraft(contact, tokenA), "surrounding whitespace on the submission matches")

        // A stored draft a newer edit already replaced does not match the submitted text and survives the send.
        repository.setDraft(contact, " newer edit ", tokenA)
        repository.saveQueuedPacketAdmitted(
            0,
            contact,
            textPacket(id = 3, text = "submitted draft").copy(status = MessageStatus.QUEUED),
            3L,
            source = tokenA,
            clearDraftMatching = DraftClear("submitted draft"),
        )
        assertEquals(" newer edit ", repository.getDraft(contact, tokenA), "a newer edit is not the sent draft")

        // A superseded save is refused, clears nothing, and never touches either database's draft.
        val dbA = dbProvider.currentDb.value
        repository.setDraft(contact, "kept in A", tokenA)
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            dbProvider.switchTo(dbB)
            val tokenB = repository.activeSource()
            repository.setDraft(contact, "draft in B", tokenB)
            val supersededClear = DraftClear("draft in B")
            assertNull(
                repository.saveQueuedPacketAdmitted(
                    0,
                    contact,
                    textPacket(id = 4, text = "kept in A").copy(status = MessageStatus.QUEUED),
                    4L,
                    source = tokenA,
                    clearDraftMatching = supersededClear,
                ),
            )
            assertTrue(supersededClear.saveStarted, "the admitted entry was reached before source refusal")
            assertFalse(
                supersededClear.saveCommitted,
                "a superseded save that writes no row records no persisted result",
            )
            assertEquals("draft in B", repository.getDraft(contact, tokenB), "the replacement's draft is untouched")
            assertEquals(
                "kept in A",
                dbA.packetDao().getDraft(contact),
                "the superseded database's draft is untouched",
            )
        } finally {
            dbProvider.switchTo(dbA)
            dbB.close()
        }
    }

    @Test
    fun `an invalidated draft clear keeps the matching stored draft while the queued packet is admitted`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val tokenA = repository.activeSource()
            repository.setDraft(contact, "submitted draft", tokenA)
            val clear = DraftClear("submitted draft")
            clear.invalidate()
            assertNull(clear.text, "invalidation retires the token")

            val queued = textPacket(id = 1, text = "submitted draft").copy(status = MessageStatus.QUEUED)
            val saved =
                repository.saveQueuedPacketAdmitted(
                    0,
                    contact,
                    queued,
                    1L,
                    source = tokenA,
                    clearDraftMatching = clear,
                )
            assertNotNull(saved)
            assertEquals(
                "submitted draft",
                repository.getDraft(contact, tokenA),
                "an invalidated clear keeps the identical stored draft",
            )
            assertEquals(
                "submitted draft",
                repository.getPacketByPersistedId(saved.id)?.text,
                "the queued row is still admitted",
            )
        }

    @Test
    fun anAdmittedQueuedSendRetiresItsPositivelyKnownPriorPersistedDraftOnly() = runTest(testDispatcher) {
        val contact = "0^all"
        val tokenA = repository.activeSource()
        repository.setDraft(contact, "old stored", tokenA)
        val saved =
            repository.saveQueuedPacketAdmitted(
                0,
                contact,
                textPacket(id = 1, text = "new sent").copy(status = MessageStatus.QUEUED),
                1L,
                source = tokenA,
                clearDraftMatching = DraftClear("new sent", priorStoredDraft = "old stored"),
            )
        assertNotNull(saved)
        assertEquals(
            "",
            repository.getDraft(contact, tokenA),
            "the admitted send retires its prior persisted draft",
        )

        repository.setDraft(contact, "unrelated stored", tokenA)
        val mismatch =
            repository.saveQueuedPacketAdmitted(
                0,
                contact,
                textPacket(id = 2, text = "new sent").copy(status = MessageStatus.QUEUED),
                2L,
                source = tokenA,
                clearDraftMatching = DraftClear("new sent", priorStoredDraft = "old stored"),
            )
        assertNotNull(mismatch)
        assertEquals(
            "unrelated stored",
            repository.getDraft(contact, tokenA),
            "a stored draft the submission never observed is preserved",
        )

        repository.setDraft(contact, "old stored", tokenA)
        val invalidated = DraftClear("new sent", priorStoredDraft = "old stored")
        invalidated.invalidate()
        val invalidatedSave =
            repository.saveQueuedPacketAdmitted(
                0,
                contact,
                textPacket(id = 3, text = "new sent").copy(status = MessageStatus.QUEUED),
                3L,
                source = tokenA,
                clearDraftMatching = invalidated,
            )
        assertNotNull(invalidatedSave)
        assertEquals("old stored", repository.getDraft(contact, tokenA), "an invalidated token clears nothing")
    }

    @Test
    fun `an admitted queued send whose transaction rolls back records failure and releases its clear for retry`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val tokenA = repository.activeSource()
            repository.setDraft(contact, "sent draft", tokenA)
            dbProvider.currentDb.value.useWriterConnection {
                it.executeSQL(
                    """
                    CREATE TRIGGER fail_admitted_draft_insert
                    BEFORE INSERT ON packet
                    BEGIN
                        SELECT RAISE(ABORT, 'forced admitted insert failure');
                    END
                    """
                        .trimIndent(),
                )
            }
            val queued = textPacket(id = 1, text = "sent draft").copy(status = MessageStatus.QUEUED)
            val clear = DraftClear("sent draft")
            assertFailsWith<Exception> {
                repository.saveQueuedPacketAdmitted(0, contact, queued, 1L, source = tokenA, clearDraftMatching = clear)
            }
            assertTrue(clear.saveStarted, "the admitted entry reached the transaction that rolled back")
            assertFalse(clear.saveCommitted, "a rolled-back transaction records no commit")
            assertEquals(
                DraftClear.SaveInterruption.FAILED,
                clear.interruptSave(),
                "the repository recorded the rollback resolution inside its callback",
            )
            assertEquals("sent draft", repository.getDraft(contact, tokenA), "the failed transaction cleared nothing")
            assertTrue(repository.getQueuedPackets().isEmpty(), "the failed transaction inserted no queued row")

            dbProvider.currentDb.value.useWriterConnection { it.executeSQL("DROP TRIGGER fail_admitted_draft_insert") }
            val retry = DraftClear("sent draft")
            val saved =
                repository.saveQueuedPacketAdmitted(
                    0,
                    contact,
                    queued,
                    2L,
                    source = tokenA,
                    clearDraftMatching = retry,
                )
            assertNotNull(saved, "a fresh token retries the send after the rollback")
            assertTrue(retry.saveCommitted)
            assertEquals("", repository.getDraft(contact, tokenA), "the retried transaction clears its matching draft")
        }

    @Test
    fun `a cancelled composer admission keeps the queued row and cleared draft for a fresh repository`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val tokenA = repository.activeSource()
            repository.setDraft(contact, "submitted draft", tokenA)
            val armed = atomic(false)
            val admitted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val gatedProvider =
                object : DatabaseProvider by dbProvider {
                    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
                        val result = dbProvider.withDb(block)
                        if (armed.value) {
                            armed.value = false
                            admitted.complete(Unit)
                            release.await()
                        }
                        return result
                    }
                }
            val gatedRepository = PacketRepositoryImpl(gatedProvider, dispatchers)
            val packet = textPacket(id = 1, text = "submitted draft").copy(status = MessageStatus.QUEUED)
            val clear = DraftClear("submitted draft")
            val cancellationObserved = CompletableDeferred<Unit>()
            armed.value = true
            val admission = launch {
                try {
                    gatedRepository.saveQueuedPacketAdmitted(
                        0,
                        contact,
                        packet,
                        1L,
                        source = tokenA,
                        clearDraftMatching = clear,
                    )
                    // Returning from the non-cancellable write on the same dispatcher resumes the caller with its
                    // result rather than throwing; cancellation is observed at the first real checkpoint.
                    currentCoroutineContext().ensureActive()
                } catch (_: CancellationException) {
                    cancellationObserved.complete(Unit)
                    return@launch
                }
                throw AssertionError("the cancelled caller must observe cancellation at its checkpoint")
            }
            admitted.await()
            assertTrue(
                clear.saveStarted,
                "the committed save marks its token at the boundary, before the commit settles",
            )
            assertTrue(
                clear.saveCommitted,
                "the committed transaction records its positive persisted result inside the write",
            )
            // Committed and paused; cancel the caller before it can act on the result.
            admission.cancel()
            release.complete(Unit)
            // The deferred releases only through the caller's own catch, and joining is a pure scheduler barrier:
            // the queued gate resumption runs before the join's own resumption, with no virtual timer to race.
            admission.join()
            assertTrue(admission.isCancelled, "the caller job must actually be cancelled")
            assertTrue(
                cancellationObserved.isCompleted,
                "the cancelled caller must have observed cancellation at its checkpoint",
            )

            val db = dbProvider.currentDb.value
            val fresh = PacketRepositoryImpl(dbProvider, dispatchers)
            val queued = fresh.getQueuedPackets().single()
            assertEquals(
                MessageStatus.QUEUED,
                db.packetDao().getPacketByPersistedId(0, queued.id.uuid)?.data?.status,
                "the owning storage keeps the admitted row queued",
            )
            assertEquals(
                DatabaseOwner(db.storageIdentity).opaqueToken(),
                queued.ownerToken,
                "the admitted row belongs to the storage that committed it",
            )
            assertEquals("submitted draft", fresh.getPacketByPersistedId(queued.id)?.text)
            assertEquals("", fresh.getDraft(contact, tokenA), "the admitted clear survives caller cancellation")
        }

    @Test
    fun `a caller cancelled before its preflight return commits no admitted save`() = runTest(testDispatcher) {
        val contact = "0^all"
        val tokenA = repository.activeSource()
        repository.setDraft(contact, "kept draft", tokenA)
        val packet = textPacket(id = 1, text = "cancelled send").copy(status = MessageStatus.QUEUED)
        val preflight = CompletableDeferred<Unit>()
        val clear = DraftClear("kept draft")
        val caller =
            launch(start = CoroutineStart.UNDISPATCHED) {
                // The caller parks in its last preflight read the way a non-cooperative read returns: the job is
                // cancelled while parked, the read still completes with its expected result, and no checkpoint runs
                // between that return and the durable write — so the save itself must refuse a dead caller instead
                // of committing a send that can never schedule.
                withContext(NonCancellable) { preflight.await() }
                repository.saveQueuedPacketAdmitted(
                    0,
                    contact,
                    packet,
                    1L,
                    source = tokenA,
                    clearDraftMatching = clear,
                )
                throw AssertionError("the already cancelled caller must not commit its admitted save")
            }
        caller.cancel()
        preflight.complete(Unit)
        caller.join()

        assertTrue(caller.isCancelled, "the durable entry refuses a dead caller with its own cancellation")
        assertFalse(
            clear.saveStarted,
            "the entry refusal leaves the token unmarked, so the send's caller may re-arm its draft",
        )
        assertFalse(
            clear.saveCommitted,
            "an entry refusal that commits no save records no persisted result",
        )
        assertTrue(repository.getQueuedPackets().isEmpty(), "the cancelled save persists no queued row")
        assertEquals("kept draft", repository.getDraft(contact, tokenA), "the cancelled save clears no draft")
    }

    @Test
    fun `getMessagesFromPaged follows the active database across a device switch`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
        val dbB = getInMemoryDatabaseBuilder().build()

        // Paging's producer pipeline never progresses on the virtual-time test scheduler: its loads complete on
        // Room's own real query context (configureCommon's setQueryCoroutineContext), so the pager collection and
        // every snapshot wait run on real dispatchers with bounded real-time awaits on the snapshots flow — the
        // same reasoning as MessageViewModelTest's eventually helper — instead of pumping or polling the scheduler.
        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)

        val presenter = PagingDataTestPresenter<Message>()
        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collectLatest { presenter.collectFrom(it) }
            }

        suspend fun awaitSnapshot(texts: List<String>) {
            withContext(Dispatchers.Default) {
                withTimeout(5_000L) {
                    presenter.snapshots.first { it.map { message -> message.text } == texts }
                }
            }
        }

        try {
            awaitSnapshot(listOf("device A"))

            // Production keeps the old pool open across the switch, so B replaces A while A stays open: the first
            // B snapshot is the empty new database, not A's rows.
            dbProvider.switchTo(dbB)

            awaitSnapshot(emptyList())

            repository.savePacket(0, contact, textPacket(id = 2, text = "device B"), 2L)
            awaitSnapshot(listOf("device B"))

            repository.savePacket(0, contact, textPacket(id = 3, text = "device B live"), 3L)
            awaitSnapshot(listOf("device B live", "device B"))

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            // Also runs when a snapshot await fails: the body job is already cancelled there, so plain cancel()
            // stops the pager and collector without suspending, and both databases are handed back settled.
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
            dbProvider.switchTo(dbA)
        }
    }

    @Test
    fun `getMessagesFromPaged without the screen toggle follows the active database across a switch`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            val dbB = getInMemoryDatabaseBuilder().build()

            val cachingJob = Job()
            val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
            val presenter = PagingDataTestPresenter<Message>()
            val collector =
                launch(Dispatchers.Default) {
                    repository
                        .getMessagesFromPaged(contact, getNode = ::testNode)
                        .cachedIn(cachingScope)
                        .collectLatest { presenter.collectFrom(it) }
                }

            suspend fun awaitSnapshot(texts: List<String>) {
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) {
                        presenter.snapshots.first { it.map { message -> message.text } == texts }
                    }
                }
            }

            try {
                awaitSnapshot(listOf("device A"))
                dbProvider.switchTo(dbB)
                awaitSnapshot(emptyList())
                repository.savePacket(0, contact, textPacket(id = 2, text = "device B"), 2L)
                awaitSnapshot(listOf("device B"))

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `paged reply parents omit a retired generation and resolve the active one`() = runTest(testDispatcher) {
        val contact = "0^all"
        val parentId = 31
        // Each database carries a different parent under the SAME packet id, so any lookup that
        // escapes the generation's own database resolves the collision against the wrong parent.
        repository.savePacket(0, contact, textPacket(id = parentId, text = "A parent"), 1L)
        repository.savePacket(0, contact, textPacket(id = 32, text = "A reply").copy(replyId = parentId), 2L)
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        dbProvider.switchTo(dbB)
        repository.savePacket(0, contact, textPacket(id = parentId, text = "B parent"), 1L)
        repository.savePacket(0, contact, textPacket(id = 33, text = "B reply").copy(replyId = parentId), 2L)
        dbProvider.switchTo(dbA)

        // Paging's producer pipeline never progresses on the virtual-time test scheduler (same
        // reasoning as the db-switch test above): collection and history waits run on real
        // dispatchers. The recorded history presenter is non-conflated, so the first page a
        // generation presents is asserted directly and a wrong first page cannot hide behind a
        // later, corrected one.
        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
        val presenter = RecordingPresenter()
        // The fixtures share one sender node, so each generation's decoration makes exactly one
        // getNode call; the gate parks the first decoration while the switch is in flight.
        val firstDecorationStarted = CompletableDeferred<Unit>()
        val firstDecorationReleased = CompletableDeferred<Unit>()
        var decorationCalls = 0
        suspend fun gatingGetNode(id: String?): Node {
            if (++decorationCalls == 1) {
                firstDecorationStarted.complete(Unit)
                firstDecorationReleased.await()
            }
            return testNode(id)
        }

        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, getNode = { gatingGetNode(it) })
                    .cachedIn(cachingScope)
                    .collect { presenter.collectFrom(it) }
            }

        fun pageTextsOf(page: List<Message>) = page.map { it.text }
        val aPageTexts = listOf("A reply", "A parent")
        val bPageTexts = listOf("B reply", "B parent")

        suspend fun awaitFirstRecordedPage(texts: List<String>): List<Message> = withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                presenter.events
                    .first { events -> events.any { pageTextsOf(it) == texts } }
                    .first { pageTextsOf(it) == texts }
            }
        }

        suspend fun awaitLastRecordedPage(texts: List<String>): List<Message> = withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                presenter.events
                    .first { events -> events.isNotEmpty() && pageTextsOf(events.last()) == texts }
                    .last()
            }
        }

        try {
            // The A generation's decoration starts while A is still the active database.
            withContext(Dispatchers.Default) { withTimeout(5_000L) { firstDecorationStarted.await() } }

            // Move the active read target to B without notifying paging, holding the in-flight
            // window of a switch open: the decoration is parked, the pager has not been replaced,
            // and the old A generation is no longer the read target. Its reply lookup must see
            // that the captured generation was retired, so it omits the preview instead of
            // reading B's colliding parent or touching A's evictable pool.
            dbProvider.switchReadTargetTo(dbB)
            firstDecorationReleased.complete(Unit)

            // No replacement generation exists to close the parked one, so it deterministically
            // finishes presenting: its page still carries both A rows, with the preview omitted.
            val aPage = awaitFirstRecordedPage(aPageTexts)
            val retiredReply = aPage.single { it.text == "A reply" }
            assertNull(
                retiredReply.originalMessage,
                "a retired generation must omit its reply preview, not read another radio's parent",
            )

            // Notifying paging of the switch replaces the generation: B's page presents next and
            // resolves its own parent under the same colliding id.
            dbProvider.switchTo(dbB)
            val bPage = awaitFirstRecordedPage(bPageTexts)
            assertEquals("B parent", bPage.single { it.text == "B reply" }.originalMessage?.text)

            // Back on A as the active database, its generation resolves its own parent again.
            dbProvider.switchTo(dbA)
            val aPageAgain = awaitLastRecordedPage(aPageTexts)
            assertEquals("A parent", aPageAgain.single { it.text == "A reply" }.originalMessage?.text)

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            // Releases a decoration still parked in the gate when an assertion above has failed,
            // so no collector coroutine outlives the test on a failure path.
            firstDecorationReleased.complete(Unit)
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
            dbProvider.switchTo(dbA)
        }
    }

    @Test
    fun `paged reply decoration omits the preview when a switch evicts the captured pool`() = runTest(testDispatcher) {
        val contact = "0^all"
        val parentId = 41
        repository.savePacket(0, contact, textPacket(id = parentId, text = "A parent"), 1L)
        repository.savePacket(0, contact, textPacket(id = 42, text = "A reply").copy(replyId = parentId), 2L)
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        dbProvider.switchTo(dbB)
        repository.savePacket(0, contact, textPacket(id = parentId, text = "B parent"), 1L)
        repository.savePacket(0, contact, textPacket(id = 43, text = "B reply").copy(replyId = parentId), 2L)
        dbProvider.switchTo(dbA)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
        val presenter = RecordingPresenter()
        val firstDecorationStarted = CompletableDeferred<Unit>()
        val firstDecorationReleased = CompletableDeferred<Unit>()
        var decorationCalls = 0
        suspend fun gatingGetNode(id: String?): Node {
            if (++decorationCalls == 1) {
                firstDecorationStarted.complete(Unit)
                firstDecorationReleased.await()
            }
            return testNode(id)
        }
        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, getNode = { gatingGetNode(it) })
                    .cachedIn(cachingScope)
                    .collect { presenter.collectFrom(it) }
            }

        fun pageTextsOf(page: List<Message>) = page.map { it.text }
        val aPageTexts = listOf("A reply", "A parent")
        val bPageTexts = listOf("B reply", "B parent")
        suspend fun awaitFirstRecordedPage(texts: List<String>): List<Message> = withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                presenter.events
                    .first { events -> events.any { page -> pageTextsOf(page) == texts } }
                    .first { page -> pageTextsOf(page) == texts }
            }
        }

        try {
            withContext(Dispatchers.Default) { withTimeout(5_000L) { firstDecorationStarted.await() } }

            // The read target moves to B without publishing the switch — publishing would
            // replace the generation and cancel the parked page's own event pipeline — and the
            // old A pool is closed as eviction would. Any DAO use of A would fail here; reading
            // B's colliding parent would attach the wrong radio's preview.
            dbProvider.switchReadTargetTo(dbB)
            dbA.close()
            firstDecorationReleased.complete(Unit)

            val aPage = awaitFirstRecordedPage(aPageTexts)
            val retiredReply = aPage.single { it.text == "A reply" }
            assertNull(
                retiredReply.originalMessage,
                "an evicted generation must omit its reply preview, not touch its closed pool or read B",
            )

            // Publishing the switch replaces the generation: B's page presents next and resolves
            // its own parent under the same colliding id.
            dbProvider.switchTo(dbB)

            val bPage = awaitFirstRecordedPage(bPageTexts)
            assertEquals("B parent", bPage.single { it.text == "B reply" }.originalMessage?.text)

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            firstDecorationReleased.complete(Unit)
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
        }
    }

    @Test
    fun `switched database's first load applies its own filtering setting`() = runTest(testDispatcher) {
        val contact = "0^all"
        // A disables filtering for this contact, so its generation includes the filtered row.
        repository.setContactFilteringDisabled(contact, true)
        repository.savePacket(0, contact, textPacket(id = 1, text = "A normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "A filtered"), 2L, filtered = true)
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        dbProvider.switchTo(dbB)
        // B keeps filtering enabled: B's first load must not show its filtered row on the previous
        // database's effective filter, whatever the switch timing is.
        repository.savePacket(0, contact, textPacket(id = 3, text = "B normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 4, text = "B filtered"), 2L, filtered = true)
        dbProvider.switchTo(dbA)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
        val presenter = RecordingPresenter()
        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collectLatest { presenter.collectFrom(it) }
            }

        try {
            presenter.awaitPresentedContent(listOf("A filtered", "A normal"))

            // Clear the recorded history before each switch so the full window holds only pages
            // that generation presents: a wrong-filter first page cannot hide behind an index marker.
            presenter.clearRecordedPages()
            dbProvider.switchTo(dbB)
            presenter.awaitPresentedContent(listOf("B normal"))
            assertFalse(
                presenter.events.value.any {
                    it.map { message -> message.text } == listOf("B filtered", "B normal")
                },
                "the switch generation must apply B's own filter on its first load",
            )

            presenter.clearRecordedPages()
            dbProvider.switchTo(dbA)
            presenter.awaitPresentedContent(listOf("A filtered", "A normal"))
            assertFalse(
                presenter.events.value.any {
                    it.map { message -> message.text } == listOf("A normal")
                },
                "the switch-back generation must restore A's own filter on its first load",
            )

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
            dbProvider.switchTo(dbA)
        }
    }

    @Test
    fun `switched database's first load includes filtered rows when its setting disables filtering`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            // A keeps filtering enabled for this contact, so its generation hides the filtered row.
            repository.savePacket(0, contact, textPacket(id = 1, text = "A normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "A filtered"), 2L, filtered = true)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            // B disables filtering: its first load must include its filtered row on its own setting,
            // not wait for a later recomputation to correct the previous database's filter.
            repository.setContactFilteringDisabled(contact, true)
            repository.savePacket(0, contact, textPacket(id = 3, text = "B normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 4, text = "B filtered"), 2L, filtered = true)
            dbProvider.switchTo(dbA)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
            val presenter = RecordingPresenter()
            val collector =
                launch(Dispatchers.Default) {
                    repository
                        .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                        .cachedIn(cachingScope)
                        .collectLatest { presenter.collectFrom(it) }
                }

            try {
                presenter.awaitPresentedContent(listOf("A normal"))

                // Clear the recorded history before each switch so the full window holds only pages
                // that generation presents: a wrong-filter first page cannot hide behind an index marker.
                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(listOf("B filtered", "B normal"))
                assertFalse(
                    presenter.events.value.any {
                        it.map { message -> message.text } == listOf("B normal")
                    },
                    "the switch generation must include B's filtered rows on its first load",
                )

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbA)
                presenter.awaitPresentedContent(listOf("A normal"))
                assertFalse(
                    presenter.events.value.any {
                        it.map { message -> message.text } == listOf("A filtered", "A normal")
                    },
                    "the switch-back generation must restore A's own filter on its first load",
                )

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `showFiltered presents its rows without reading the conversation settings`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "filtered"), 2L, filtered = true)
        val stalledGate = CompletableDeferred<ContactSettings?>()
        val provider = SettingsFaultProvider(dbProvider) { flow<ContactSettings?> { stalledGate.await() } }
        repository = PacketRepositoryImpl(provider, dispatchers)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
        val presenter = PagingDataTestPresenter<Message>()
        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = true, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collectLatest { presenter.collectFrom(it) }
            }

        try {
            withContext(Dispatchers.Default) {
                withTimeout(5_000L) {
                    presenter.snapshots.first { it.map { message -> message.text } == listOf("filtered", "normal") }
                }
            }
            assertEquals(
                0,
                provider.liveSettingsLatches.value,
                "the show-filtered request must not start a settings observation",
            )
            assertEquals(
                0,
                provider.faultedLatchStarts.value,
                "the show-filtered request must not start a settings observation, even one that cancels before the rows present",
            )
            assertFalse(
                stalledGate.isCompleted,
                "the stalled settings flow must stay parked while the rows present",
            )

            // The bypass keeps the pager live on its own: rows keep streaming while the settings
            // read stays parked.
            val liveRows = listOf("live", "filtered", "normal")
            repository.savePacket(0, contact, textPacket(id = 3, text = "live"), 3L)
            withContext(Dispatchers.Default) {
                withTimeout(5_000L) {
                    presenter.snapshots.first { it.map { message -> message.text } == liveRows }
                }
            }

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
        }
    }

    @Test
    fun `a wedged settings pool recovers into the replacement database's filtered page`() = runTest(testDispatcher) {
        val contact = "0^all"
        // The wedged pool keeps filtering enabled, so its own page would hide the filtered row.
        val dbA = getInMemoryDatabaseBuilder().build()
        val dbB = getInMemoryDatabaseBuilder().build()
        // The replacement pool disables filtering for the contact, so the recovered page must
        // carry the replacement's own effective filter and include its filtered row. Its rows
        // are written through a repository bound to it, because the test's own repository still
        // points at the wedged pool.
        dbB.packetDao()
            .upsertContactSettings(listOf(ContactSettings(contact_key = contact, filteringDisabled = true)))
        val dbBRepository = PacketRepositoryImpl(WedgedSettingsPoolProvider(dbB) { dbB }, dispatchers)
        dbBRepository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
        dbBRepository.savePacket(0, contact, textPacket(id = 4, text = "b filtered"), 2L, filtered = true)
        repository = PacketRepositoryImpl(WedgedSettingsPoolProvider(dbA) { dbB }, dispatchers)
        repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(Dispatchers.Default + cachingJob)
        val presenter = PagingDataTestPresenter<Message>()
        val collector =
            launch(Dispatchers.Default) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collectLatest { presenter.collectFrom(it) }
            }

        suspend fun awaitSnapshot(texts: List<String>) = withContext(Dispatchers.Default) {
            withTimeout(5_000L) { presenter.snapshots.first { it.map { message -> message.text } == texts } }
        }

        try {
            // The wedged first latch can never present; recovery publishes the replacement pool
            // and reads its own settings, so the first presented page is dbB's filtered content.
            awaitSnapshot(listOf("b filtered", "b normal"))

            // A settings write to the retired pool must not resurrect it as the pager's source.
            // The next await is the proof, not a timer: the row it waits for is committed to the
            // replacement pool after this write, so a pager resurrecting the retired pool could
            // never present it and the wait would time out.
            dbA.packetDao()
                .upsertContactSettings(listOf(ContactSettings(contact_key = contact, filteringDisabled = true)))

            // The recovered generation keeps streaming the replacement pool's rows live.
            repository.savePacket(0, contact, textPacket(id = 5, text = "b live"), 3L)
            awaitSnapshot(listOf("b live", "b filtered", "b normal"))

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
            dbA.close()
            dbB.close()
        }
    }

    @Test
    fun `incidental contact settings keep the pager generation`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "older"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "newer"), 2L)
        repository.savePacket(0, contact, textPacket(id = 3, text = "hidden"), 3L, filtered = true)

        val pipeline = SettingsPipelineProvider(dbProvider.currentDb.value)
        repository = PacketRepositoryImpl(pipeline, dispatchers)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var generations = 0
        val collector =
            launch(testDispatcher) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collect {
                        generations++
                        presenter.collectFrom(it)
                    }
            }

        try {
            presenter.awaitPresentedContent(listOf("newer", "older"))
            advanceUntilIdle()
            pipeline.processedSettings.first { it >= 1 }
            val initialGenerations = generations
            // Record from the settled initial page so the full-history invariant covers every later
            // presentation: a replacement generation presents a clearing page before loading, so a
            // transient empty page masked by the final snapshot stays visible here.
            presenter.clearRecordedPages()

            // Draft, read-marker and mute writes re-emit the generation's contact settings without
            // changing what the query includes, so they must not replace the pager or its content.
            // Each write is acknowledged by the provider wrapper: when its processed count steps,
            // the emission has been consumed past the dedup stage, and the drained dispatcher plus
            // the unchanged generation count and full-history invariant prove it replaced nothing —
            // no timing window. The sibling filter test is the positive control for this detector.
            repository.setDraft(contact, "typed", repository.activeSource())
            pipeline.processedSettings.first { it == 2 }
            advanceUntilIdle()
            assertEquals(
                initialGenerations,
                generations,
                "a deduplicated settings emission must not replace the pager",
            )

            repository.setMuteUntil(listOf(contact), Long.MAX_VALUE)
            pipeline.processedSettings.first { it == 3 }
            advanceUntilIdle()
            assertEquals(initialGenerations, generations)

            repository.updateLastReadMessage(contact, messageUuid = 1L, lastReadTimestamp = 2L)
            pipeline.processedSettings.first { it == 4 }
            advanceUntilIdle()
            assertEquals(
                initialGenerations,
                generations,
                "draft, read-marker and mute updates must not replace the pager",
            )

            assertEquals(
                listOf("newer", "older"),
                presenter.snapshots.value.map { it.text },
                "incidental settings writes keep the presented page",
            )
            assertTrue(
                presenter.events.value.none { it.isEmpty() },
                "incidental settings writes must not present a temporary clearing page",
            )
            assertTrue(
                presenter.events.value.all { page -> page.map { it.text } == listOf("newer", "older") },
                "the full recorded history must remain the unchanged page after incidental settings writes",
            )

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
        }
    }

    @Test
    fun `an effective filter change replaces the pager and its content`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "older"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "newer"), 2L)
        repository.savePacket(0, contact, textPacket(id = 3, text = "hidden"), 3L, filtered = true)

        val pipeline = SettingsPipelineProvider(dbProvider.currentDb.value)
        repository = PacketRepositoryImpl(pipeline, dispatchers)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var generations = 0
        val collector =
            launch(testDispatcher) {
                repository
                    .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                    .cachedIn(cachingScope)
                    .collect {
                        generations++
                        presenter.collectFrom(it)
                    }
            }

        try {
            presenter.awaitPresentedContent(listOf("newer", "older"))
            advanceUntilIdle()
            pipeline.processedSettings.first { it >= 1 }
            val beforeFilterChange = generations

            // A change to what the query includes replaces the pager exactly once: the forwarded
            // boolean is the positive control for the sibling incidental test's detector, and the
            // presented content proves the replacement pager query ran before the swap is counted.
            repository.setContactFilteringDisabled(contact, true)
            pipeline.processedSettings.first { it == 2 }
            presenter.awaitPresentedContent(listOf("hidden", "newer", "older"))
            assertEquals(
                beforeFilterChange + 1,
                generations,
                "an effective filter change must replace the pager exactly once",
            )
            assertEquals(
                listOf("hidden", "newer", "older"),
                presenter.snapshots.value.map { it.text },
                "the effective filter change presents the replacement page",
            )

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
        }
    }

    @Test
    fun `switching databases with the same effective filter rebinds the pager to the new rows`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 2, text = "b normal"), 1L)
            dbProvider.switchTo(dbA)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a normal"))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(listOf("b normal"))

                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a normal")
                    },
                    "a same-filter switch must not retain or replay the previous database's rows",
                )
                assertEquals(listOf("b normal"), presenter.snapshots.value.map { it.text })

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `returning to a database reads its current settings instead of replaying the previous visit`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
            dbProvider.switchTo(dbA)
            val bStallGate = CompletableDeferred<ContactSettings?>()
            val provider =
                SettingsFaultProvider(dbProvider) { db ->
                    if (db === dbB) {
                        flow<ContactSettings?> { bStallGate.await() }
                    } else {
                        null
                    }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a normal"))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(emptyList())

                // While B's settings read is parked, A's stored setting changes. Returning to A
                // must apply A's own current setting rather than replaying the previous visit.
                dbA.packetDao()
                    .upsertContactSettings(listOf(ContactSettings(contact_key = contact, filteringDisabled = true)))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbA)
                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a normal")
                    },
                    "the previous visit's settings value must not replay onto the returned database",
                )

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `a settings flow that completes after a value keeps its pager live`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
        val completingProvider =
            object : DatabaseProvider by dbProvider {
                override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
                    dbProvider.observeCurrentDb(name) { db -> query(db).take(1) }
            }
        repository = PacketRepositoryImpl(completingProvider, dispatchers)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

        try {
            presenter.awaitPresentedContent(listOf("a normal"))
            // Full recorded history is checked, not the settled snapshot: an empty fallback page
            // presented before the retained live page would be hidden by the final content alone.
            presenter.clearRecordedPages()

            repository.savePacket(0, contact, textPacket(id = 2, text = "a live"), 2L)
            presenter.awaitPresentedContent(listOf("a live", "a normal"))
            assertFalse(
                presenter.events.value.any { it.isEmpty() },
                "ordinary settings completion must not present an empty fallback page",
            )

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
        }
    }

    @Test
    fun `a settings flow that completes before the hub observes its value keeps its pager live`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            val completingProvider =
                object : DatabaseProvider by dbProvider {
                    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
                        dbProvider.observeCurrentDb(name) { db -> query(db).take(1) }
                }
            repository = PacketRepositoryImpl(completingProvider, dispatchers)

            val singleThread = Dispatchers.Default.limitedParallelism(1)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(singleThread + cachingJob)
            val presenter = RecordingPresenter()
            val collector =
                launch(singleThread) {
                    repository
                        .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                        .cachedIn(cachingScope)
                        .collect { presenter.collectFrom(it) }
                }

            try {
                presenter.awaitPresentedContent(listOf("a normal"))
                // Full recorded history is checked, not the settled snapshot: an empty fallback page
                // presented before the retained live page would be hidden by the final content alone.
                presenter.clearRecordedPages()

                repository.savePacket(0, contact, textPacket(id = 2, text = "a live"), 2L)
                presenter.awaitPresentedContent(listOf("a live", "a normal"))
                assertFalse(
                    presenter.events.value.any { it.isEmpty() },
                    "ordinary settings completion must not present an empty fallback page",
                )

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
            }
        }

    @Test
    fun `one settings observation spans a paging request and closes on cancellation`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        dbProvider.switchTo(dbB)
        repository.savePacket(0, contact, textPacket(id = 2, text = "b normal"), 1L)
        dbProvider.switchTo(dbA)
        val observingProvider =
            object : DatabaseProvider by dbProvider {
                val observeCalls = atomic(0)
                val liveLatches = atomic(0)

                override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> {
                    observeCalls.incrementAndGet()
                    return dbProvider.observeCurrentDb(name) { db ->
                        flow {
                            liveLatches.incrementAndGet()
                            try {
                                emitAll(query(db))
                            } finally {
                                liveLatches.decrementAndGet()
                            }
                        }
                    }
                }
            }
        repository = PacketRepositoryImpl(observingProvider, dispatchers)

        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

        try {
            presenter.awaitPresentedContent(listOf("a normal"))

            dbProvider.switchTo(dbB)
            presenter.awaitPresentedContent(listOf("b normal"))

            dbProvider.switchTo(dbA)
            presenter.awaitPresentedContent(listOf("a normal"))

            assertEquals(
                1,
                observingProvider.observeCalls.value,
                "one paging request keeps one settings observation across database switches",
            )
            assertEquals(1, observingProvider.liveLatches.value, "the current switch has one live settings latch")

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
            advanceUntilIdle()
            assertEquals(
                0,
                observingProvider.liveLatches.value,
                "cancelling the paging request closes its settings observation",
            )
        } finally {
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
            dbProvider.switchTo(dbA)
        }
    }

    @Test
    fun `resendMessage keeps the row's uuid and timestamp and queues it under a fresh packet id`() =
        runTest(testDispatcher) {
            val failed = textPacket(id = 1, text = "original").copy(status = MessageStatus.ERROR)
            val original = repository.savePacket(0, "0^all", failed, 1_000L)

            val origin =
                assertNotNull(
                    repository.resendMessage(
                        original.uuid,
                        packetId = 2,
                        source = dbProvider.currentDb.value.source,
                    ),
                )

            assertEquals(original, origin.id)
            assertTrue(origin.ownerToken.isNotEmpty())
            val row = assertNotNull(dbProvider.currentDb.value.packetDao().getPacketByUuid(original.uuid))
            assertEquals(1_000L, row.received_time)
            assertEquals(2, row.packetId)
            assertEquals(2, row.data.id)
            assertEquals(MessageStatus.QUEUED, row.data.status)
            assertEquals("original", row.data.text)
        }

    @Test
    fun `resendMessage returns the row and owning storage token before scheduling work`() = runTest(testDispatcher) {
        val failed = textPacket(id = 1, text = "original").copy(status = MessageStatus.ERROR)
        val original = repository.savePacket(0, "0^all", failed, 1_000L)
        val source = dbProvider.currentDb.value.source

        val origin = assertNotNull(repository.resendMessage(original.uuid, packetId = 2, source = source))

        assertEquals(original, origin.id)
        assertTrue(origin.ownerToken.isNotEmpty(), "the resend carries its owning storage token")
        val claimed = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
        assertEquals(MessageStatus.QUEUED, claimed.packet.status, "the resend is claimable as soon as it is queued")
        assertEquals(source, claimed.source, "the resend claim carries its row's database token")
    }

    @Test
    fun `resendMessage keeps the reply link`() = runTest(testDispatcher) {
        val reply = textPacket(id = 1, text = "reply").copy(replyId = 777, status = MessageStatus.ERROR)
        val original = repository.savePacket(0, "0^all", reply, 1_000L)

        assertNotNull(
            repository.resendMessage(original.uuid, packetId = 2, source = dbProvider.currentDb.value.source),
        )

        assertEquals(777, repository.getPacketByPersistedId(original)?.replyId)
    }

    @Test
    fun `resendMessage returns null for a missing row`() = runTest(testDispatcher) {
        assertNull(
            repository.resendMessage(uuid = 12345L, packetId = 2, source = dbProvider.currentDb.value.source),
        )
    }

    @Test
    fun `resendMessage retains its queued owner across a switch and repository recreation`() = runTest(testDispatcher) {
        val contact = "0^all"
        val failed = textPacket(id = 1, text = "failed in A").copy(status = MessageStatus.ERROR)
        val row = repository.savePacket(0, contact, failed, 1_000L)
        val dbA = dbProvider.currentDb.value
        val origin = assertNotNull(repository.resendMessage(row.uuid, packetId = 2, source = dbA.source))
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            dbProvider.switchTo(dbB)
            val colliding =
                repository.savePacket(
                    0,
                    contact,
                    textPacket(id = 3, text = "failed in B").copy(status = MessageStatus.ERROR),
                    2_000L,
                )
            assertEquals(row, colliding)
            assertEquals(
                MessageStatus.ERROR,
                dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                "B's colliding failed row is untouched",
            )
            val retained = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, row.uuid))
            assertEquals(MessageStatus.QUEUED, retained.data.status, "A keeps the committed resend queued")
            assertEquals(2, retained.packetId)
            assertEquals("failed in A", retained.data.text)

            dbProvider.switchTo(dbA)
            val recreated =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            val queued = recreated.getQueuedPackets().single()
            assertEquals(origin, queued)
            val claimed = assertIs<QueuedClaim.Claimed>(recreated.claimQueuedPacket(queued.id, queued.ownerToken))
            assertEquals(dbA.source, claimed.source)
            assertEquals("failed in A", claimed.packet.text)
        } finally {
            dbProvider.switchTo(dbA)
            dbB.close()
        }
    }

    /**
     * Models a wedged Room pool and DatabaseManager's recovery of it: the first settings latch never serves a first
     * emission and fails as [DbFlowStalledException], the provider answers by reopening — publishing a replacement
     * database — and swallowing the stall so flatMapLatest restarts the query on the replacement, exactly as
     * DatabaseManager.observeCurrentDb does. A settings read that bypasses observeCurrentDb never reaches this recovery
     * loop, so the pager would stay on the wedged pool's page.
     */
    private class WedgedSettingsPoolProvider(
        initial: MeshtasticDatabase,
        private val reopen: () -> MeshtasticDatabase,
    ) : DatabaseProvider {
        private val current = MutableStateFlow(initial)

        override val currentDb: StateFlow<MeshtasticDatabase> = current

        private var firstLatchWedged = true

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            current.flatMapLatest { database ->
                flow {
                    if (firstLatchWedged) {
                        firstLatchWedged = false
                        throw DbFlowStalledException("the wedged pool never serves its first settings emission")
                    }
                    emitAll(query(database))
                }
                    .catch { failure ->
                        when {
                            failure is CancellationException -> throw failure
                            failure is DbFlowStalledException -> current.value = reopen()
                            else -> throw failure
                        }
                    }
            }

        override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = block(current.value)

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? = block(current.value)
    }

    /**
     * Waits for the settled presented page whose texts match [texts], bounded in real time. The predicate is an
     * equality check on the presenter's snapshot, not an event-history index, so scheduling order cannot affect it.
     */
    private suspend fun RecordingPresenter.awaitPresentedContent(texts: List<String>): List<Message> =
        withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                snapshots.first { page -> page.map { it.text } == texts }
            }
        }

    /**
     * Records every presented page non-conflated for full-history invariants, so a temporary clearing page or a wrong
     * first page cannot hide behind a later, corrected snapshot. [snapshots] exposes the settled current page.
     */
    private class RecordingPresenter : PagingDataPresenter<Message>(EmptyCoroutineContext) {
        private val _events = MutableStateFlow<List<List<Message>>>(emptyList())
        val events: StateFlow<List<List<Message>>> = _events

        private val _snapshots = MutableStateFlow<List<Message>>(emptyList())
        val snapshots: StateFlow<List<Message>> = _snapshots

        val presentations = MutableSharedFlow<List<Message>>(extraBufferCapacity = 64)

        fun clearRecordedPages() {
            _events.value = emptyList()
        }

        override suspend fun presentPagingDataEvent(event: PagingDataEvent<Message>) {
            val items = snapshot().items
            // Record the page before publishing it: a test that wakes on [snapshots] and clears the history must
            // observe this event in the recorded list rather than have it appended after the clear.
            _events.update { it + listOf(items) }
            _snapshots.value = items
            presentations.emit(items)
        }
    }

    private fun textPacket(id: Int, text: String) = DataPacket(
        from = "!aaaa0001",
        to = "^all",
        bytes = text.encodeToByteArray().toByteString(),
        dataType = PortNum.TEXT_MESSAGE_APP.value,
        id = id,
        status = MessageStatus.RECEIVED,
    )

    private fun testNode(id: String?): Node =
        Node(num = 0, user = User.Builder().also { wb -> wb.id = id.orEmpty() }.build())

    private class TerminalSettingsFailure(message: String) : IllegalStateException(message)

    /**
     * Delegates to [fake], but replaces the settings read of any database [settingsFor] maps, so the request's settings
     * latch can stall, fail terminally, or stay unreadable per instance. The faulted-latch and live-latch counters pin
     * that a terminal failure is not retried and that a switched-away latch is cancelled instead of stacked; the
     * successful latches of healthy databases are outside both counts.
     */
    private class SettingsFaultProvider(
        private val fake: FakeDatabaseProvider,
        private val settingsFor: (MeshtasticDatabase) -> Flow<ContactSettings?>?,
    ) : DatabaseProvider by fake {
        val faultedLatchStarts = atomic(0)
        val liveSettingsLatches = MutableStateFlow(0)
        val firstFaultedLatchStarted = CompletableDeferred<Unit>()

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            fake.observeCurrentDb(name) { db ->
                flow {
                    liveSettingsLatches.update { it + 1 }
                    val settings = settingsFor(db)
                    if (settings != null) {
                        // Latch the failing database through the repository's query callback even though
                        // this fake replaces its settings flow with the fault below.
                        query(db)
                        faultedLatchStarts.incrementAndGet()
                        firstFaultedLatchStarted.complete(Unit)
                    }
                    try {
                        // The faulted branch carries a ContactSettings flow, which only this test
                        // suite collects through the settings latch; the cast is contained there.
                        @Suppress("UNCHECKED_CAST")
                        emitAll((settings ?: query(db)) as Flow<T>)
                    } finally {
                        liveSettingsLatches.update { it - 1 }
                    }
                }
            }
    }

    private fun CoroutineScope.launchPagedCollector(
        contact: String,
        showFiltered: Boolean,
        cachingScope: CoroutineScope,
        presenter: RecordingPresenter,
    ): Job = launch(testDispatcher) {
        repository
            .getMessagesFromPaged(contact, showFiltered = showFiltered, getNode = ::testNode)
            .cachedIn(cachingScope)
            .collect { presenter.collectFrom(it) }
    }

    @Test
    fun `a stalled settings read after a switch evicts the old rows until a later publication`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val dbC = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 2, text = "b normal"), 1L)
            dbProvider.switchTo(dbC)
            repository.savePacket(0, contact, textPacket(id = 3, text = "c normal"), 1L)
            dbProvider.switchTo(dbA)
            val bStallGate = CompletableDeferred<ContactSettings?>()
            val provider =
                SettingsFaultProvider(dbProvider) { db ->
                    if (db === dbB) {
                        flow<ContactSettings?> { bStallGate.await() }
                    } else {
                        null
                    }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a normal"))

                // Clear the recorded history before the switch so the full window covers every page
                // the switch generations present without relying on an event-history marker.
                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { provider.firstFaultedLatchStarted.await() }
                }

                // While B's settings latch stays parked on its gate, the displayed snapshot must
                // already be the empty eviction page: the stale rows leave the screen while the
                // replacement database is still blocked, not only when C publishes.
                val evictedPage = presenter.awaitPresentedContent(emptyList())
                assertTrue(
                    evictedPage.isEmpty(),
                    "the displayed page must be empty while B's settings read is parked",
                )
                assertFalse(
                    bStallGate.isCompleted,
                    "B's stalled settings read must stay parked while its empty page is shown",
                )
                assertTrue(
                    provider.liveSettingsLatches.value > 0,
                    "B's parked settings latch must stay live while its page is shown",
                )

                // Straight to the replacement while B's settings are still stalled, so the switch
                // notifications arrive back to back.
                dbProvider.switchTo(dbC)
                presenter.awaitPresentedContent(listOf("c normal"))
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a normal") || page.map { it.text } == listOf("b normal")
                    },
                    "neither the evicted rows nor the stalled database's rows may repopulate",
                )
                assertEquals(
                    1,
                    provider.liveSettingsLatches.value,
                    "cancelled generations must not keep settings latches alive",
                )

                // The recovered generation keeps streaming the replacement's rows live.
                repository.savePacket(0, contact, textPacket(id = 4, text = "c live"), 2L)
                presenter.awaitPresentedContent(listOf("c live", "c normal"))

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbC.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `a terminal settings failure evicts the stale page and the next publication repages`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val dbC = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbC)
            repository.savePacket(0, contact, textPacket(id = 2, text = "c normal"), 1L)
            dbProvider.switchTo(dbA)
            val failGate = CompletableDeferred<Unit>()
            val provider =
                SettingsFaultProvider(dbProvider) { db ->
                    if (db === dbB) {
                        flow<ContactSettings?> {
                            failGate.await()
                            throw TerminalSettingsFailure("the settings read failed terminally")
                        }
                    } else {
                        null
                    }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)
            var fallbackEmpty: Deferred<List<Message>>? = null

            try {
                presenter.awaitPresentedContent(listOf("a normal"))

                // Clear the recorded history before the switch so the full window covers every page
                // the failed generation and its replacements present without a history marker.
                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)

                // The paging pipeline cancels the previous generation and finishes its Room reads on
                // the real query context, so every await of a presented page or a latch completion
                // runs on Dispatchers.Default: runTest would otherwise advance virtual time to the
                // timeout while the collector's real thread is still finishing. The latch start
                // proves the settings watch read B; its flow stays parked on failGate, so the shell's
                // eviction page is presented before the terminal failure can replace it.
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { provider.firstFaultedLatchStarted.await() }
                }
                presenter.awaitPresentedContent(emptyList())
                assertFalse(
                    failGate.isCompleted,
                    "B's terminal failure must not run before its eviction page is presented",
                )
                assertTrue(
                    provider.liveSettingsLatches.value > 0,
                    "B's parked settings latch must stay live while its eviction page is shown",
                )

                // Releasing the gate throws the terminal settings failure. The fallback empty page is
                // a new PagingData, and no publication follows until C: subscribing to the next empty
                // presentation before releasing the gate proves the failure handling (catch and
                // fallback) completed without relying on an event-history marker.
                val emptyFallback =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        presenter.presentations.first { it.isEmpty() }
                    }
                fallbackEmpty = emptyFallback
                failGate.complete(Unit)
                testDispatcher.scheduler.runCurrent()
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) {
                        provider.liveSettingsLatches.first { it == 0 }
                        emptyFallback.await()
                    }
                }

                // Any retry a regression schedules rides this test's scheduler; draining a bounded
                // window while B stays current lets a delayed retry land before the count is read,
                // which happens before switching to C so C's cancellation cannot hide it.
                testDispatcher.scheduler.advanceTimeBy(RETRY_DRAIN_MS)
                advanceUntilIdle()
                assertEquals(
                    1,
                    provider.faultedLatchStarts.value,
                    "a terminal settings failure must not retry the faulted latch",
                )
                assertEquals(
                    0,
                    provider.liveSettingsLatches.value,
                    "the terminal settings watch must close without leaving a live latch",
                )

                // The failed latch stops watching without a retry, and the displayed snapshot
                // must already be the empty page while the replacement database is
                // still unpublished, not only when C arrives.
                assertEquals(
                    emptyList<Message?>(),
                    presenter.snapshot().items,
                    "the displayed page must be empty while the replacement is still unpublished",
                )
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a normal")
                    },
                    "the failed generation must not keep the previous database's rows on screen",
                )

                dbProvider.switchTo(dbC)
                presenter.awaitPresentedContent(listOf("c normal"))

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                fallbackEmpty?.cancel()
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbC.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `a terminal stall from a retired database does not fail the newly current database`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)
            repository.setContactFilteringDisabled(contact, true)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 4, text = "b filtered"), 2L, filtered = true)
            dbProvider.switchTo(dbA)

            val failGate = CompletableDeferred<Unit>()
            val failingObservationStarted = atomic(false)
            val observeCalls = atomic(0)
            val provider =
                object : DatabaseProvider by dbProvider {
                    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
                        flow {
                            observeCalls.incrementAndGet()
                            if (failingObservationStarted.compareAndSet(false, true)) {
                                coroutineScope {
                                    val queryJob = launch { query(dbA).collect {} }
                                    try {
                                        failGate.await()
                                    } finally {
                                        queryJob.cancelAndJoin()
                                    }
                                }
                                throw TerminalSettingsFailure("A's settings failed after the pager switched to B")
                            }
                            emitAll(dbProvider.observeCurrentDb(name, query))
                        }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(emptyList())
                failGate.complete(Unit)

                presenter.awaitPresentedContent(listOf("b normal"))
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a filtered", "a normal")
                    },
                    "A's stale rows or filter must not replay onto B",
                )
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("b filtered", "b normal")
                    },
                    "B must use its own settings, not A's retired filter",
                )
                assertEquals(2, observeCalls.value, "the failed A observation is not retried; B is observed once")

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `a conflated switch rollback keeps the live settings latch and its current settings`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
            dbProvider.switchTo(dbA)

            val seenFilteringDisabled = MutableStateFlow<Boolean?>(null)
            val observeCalls = atomic(0)
            val provider =
                object : DatabaseProvider by dbProvider {
                    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
                        flow {
                            observeCalls.incrementAndGet()
                            emitAll(
                                query(dbA).onEach { value ->
                                    seenFilteringDisabled.value =
                                        (value as? ContactSettings)?.filteringDisabled ?: false
                                },
                            )
                        }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a normal"))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(emptyList())

                dbA.packetDao()
                    .upsertContactSettings(listOf(ContactSettings(contact_key = contact, filteringDisabled = true)))
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { seenFilteringDisabled.first { it == true } }
                }

                dbProvider.switchTo(dbA)
                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))
                assertFalse(
                    presenter.events.value.any { page ->
                        page.map { it.text } == listOf("a normal")
                    },
                    "the returned pager must not replay the previous visit's filter",
                )
                assertEquals(1, observeCalls.value, "the conflated rollback keeps the one live settings latch")

                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `a conflated return reads the current filter before its first page while the old read is gated`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
            dbProvider.switchTo(dbA)

            var emitted = 0
            val firstValueDelivered = CompletableDeferred<Unit>()
            val releaseOldRead = CompletableDeferred<Unit>()
            val observeCalls = atomic(0)
            val provider =
                object : DatabaseProvider by dbProvider {
                    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
                        flow {
                            observeCalls.incrementAndGet()
                            emitAll(
                                query(dbA).transform { value ->
                                    emit(value)
                                    if (emitted++ == 0) {
                                        firstValueDelivered.complete(Unit)
                                        releaseOldRead.await()
                                    }
                                },
                            )
                        }
                }
            repository = PacketRepositoryImpl(provider, dispatchers)

            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            val collector = launchPagedCollector(contact, showFiltered = false, cachingScope, presenter)

            try {
                presenter.awaitPresentedContent(listOf("a normal"))
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { firstValueDelivered.await() }
                }

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbB)
                presenter.awaitPresentedContent(emptyList())

                // Commit the filter change while the observation's old, conflated read stays gated, so its
                // update cannot arrive before the return to A. The returning visit must start its own inner
                // settings read instead of accepting the retained filter.
                dbA.packetDao()
                    .upsertContactSettings(listOf(ContactSettings(contact_key = contact, filteringDisabled = true)))

                presenter.clearRecordedPages()
                dbProvider.switchTo(dbA)
                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))
                assertFalse(
                    presenter.events.value.any { page -> page.map { it.text } == listOf("a normal") },
                    "the returning generation must not create its first pager from the retained filter",
                )

                repository.savePacket(0, contact, textPacket(id = 4, text = "a live"), 3L)
                presenter.awaitPresentedContent(listOf("a live", "a filtered", "a normal"))
                assertEquals(1, observeCalls.value, "the returning visit shares the request's one observation")
                assertFalse(
                    releaseOldRead.isCompleted,
                    "the old read stays gated while the fresh visit serves live data",
                )

                releaseOldRead.complete(Unit)
                collector.cancelAndJoin()
                cachingJob.cancelAndJoin()
            } finally {
                releaseOldRead.complete(Unit)
                collector.cancel()
                cachingJob.cancel()
                dbB.close()
                dbProvider.switchTo(dbA)
            }
        }

    @Test
    fun `showFiltered pages live without a readable settings flow`() = runTest(testDispatcher) {
        val contact = "0^all"
        repository.savePacket(0, contact, textPacket(id = 1, text = "a normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 2, text = "a filtered"), 2L, filtered = true)
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        dbProvider.switchTo(dbB)
        repository.savePacket(0, contact, textPacket(id = 3, text = "b normal"), 1L)
        repository.savePacket(0, contact, textPacket(id = 4, text = "b filtered"), 2L, filtered = true)
        dbProvider.switchTo(dbA)
        repository =
            PacketRepositoryImpl(
                SettingsFaultProvider(dbProvider) { _ ->
                    flow<ContactSettings?> { throw TerminalSettingsFailure("settings are unreadable") }
                },
                dispatchers,
            )

        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        val collector = launchPagedCollector(contact, showFiltered = true, cachingScope, presenter)

        try {
            presenter.awaitPresentedContent(listOf("a filtered", "a normal"))

            presenter.clearRecordedPages()
            dbProvider.switchTo(dbB)
            presenter.awaitPresentedContent(listOf("b filtered", "b normal"))
            assertFalse(
                presenter.events.value.any { page ->
                    page.map { it.text } == listOf("a filtered", "a normal")
                },
                "the bypassed generation must evict the previous database's rows on the switch",
            )

            collector.cancelAndJoin()
            cachingJob.cancelAndJoin()
        } finally {
            collector.cancel()
            cachingJob.cancel()
            dbB.close()
            dbProvider.switchTo(dbA)
        }
    }

    /**
     * Fixed-database provider for the settings-synchronization tests: one in-memory database serves every provider
     * surface, and the settings pipeline's decisions become observable. The [observeCurrentDb] wrapper hands each query
     * emission downstream through an unbuffered [transform], so when its emit returns the pair has already been
     * consumed by the repository's identity filter, boolean mapping and dedup: an emission the dedup drops is provably
     * dead (nothing downstream can ever run for it), while a forwarded one is enqueued into the pager swap the
     * collector counts. Draining the test dispatcher after each write makes the counts deterministic.
     */
    private class SettingsPipelineProvider(private val database: MeshtasticDatabase) : DatabaseProvider {
        /** Settings emissions the repository chain has consumed past the dedup stage. */
        val processedSettings = MutableStateFlow(0)

        override val currentDb: StateFlow<MeshtasticDatabase> = MutableStateFlow(database)

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            query(database).transform { value ->
                emit(value)
                processedSettings.value += 1
            }

        override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = block(database)

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? = block(database)
    }
}
