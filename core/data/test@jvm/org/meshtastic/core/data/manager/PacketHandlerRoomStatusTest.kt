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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.data.repository.PacketRepositoryImpl
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.ReactionEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.LocalSendError
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.OutgoingQueueStatusResult
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSendAttempt
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.QueueStatus
import org.meshtastic.proto.Routing
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import org.meshtastic.sdk.testing.toFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Queue receipts for a message sent from the UI must settle the row the UI stored, through the real DAO match. */
@OptIn(ExperimentalCoroutinesApi::class)
class PacketHandlerRoomStatusTest {
    @Test
    fun `an accepted UI message goes ENROUTE in Room and times out if no ACK follows`() = runTest {
        val fixture = fixture()
        val (id, packet) = fixture.saveUiMessage(packetId = 901)

        fixture.handler.sendData(packet)
        runCurrent()
        fixture.queueStatus(901, result = 0)
        runCurrent()
        assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(id)?.status)

        advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT)
        runCurrent()
        val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
        assertEquals(MessageStatus.ERROR, row?.data?.status)
        assertEquals(Routing.Error.TIMEOUT.value, row?.routingError)
        fixture.client.disconnect()
        fixture.db.close()
    }

    @Test
    fun `a rejection of a UI message marks its Room row failed`() = runTest {
        val fixture = fixture()
        val (id, packet) = fixture.saveUiMessage(packetId = 902)

        fixture.handler.sendData(packet)
        runCurrent()
        // ERRNO_UNKNOWN in firmware's MeshTypes.h.
        fixture.queueStatus(902, result = 32)
        runCurrent()

        val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
        assertEquals(MessageStatus.ERROR, row?.data?.status)
        // 32 is not a Routing.Error the firmware can mean unambiguously, so the row names a local rejection.
        assertEquals(LocalSendError.RADIO_REJECTED, row?.routingError)
        fixture.client.disconnect()
        fixture.db.close()
    }

    @Test
    fun `a rejection naming a routing error stores that error on the Room row`() = runTest {
        val fixture = fixture()
        val (id, packet) = fixture.saveUiMessage(packetId = 903)

        fixture.handler.sendData(packet)
        runCurrent()
        // Router::send refuses an oversized packet with TOO_LARGE, which reaches the phone as QueueStatus.res.
        fixture.queueStatus(903, result = Routing.Error.TOO_LARGE.value)
        runCurrent()

        val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
        assertEquals(MessageStatus.ERROR, row?.data?.status)
        assertEquals(Routing.Error.TOO_LARGE.value, row?.routingError)
        fixture.client.disconnect()
        fixture.db.close()
    }

    @Test
    fun `a stale queue rejection cannot clear a replacement claim that reused the row and packet id`() = runTest {
        val fixture = fixture()
        try {
            val (id, _) = fixture.saveUiMessage(packetId = 904)
            val queued = fixture.repository.getQueuedPackets().single { it.id == id }
            val first =
                assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
            fixture.handler.sendQueuedData(first)
            runCurrent()
            assertTrue(904 in fixture.transport.outboundPackets().map { it.id })

            val requeued =
                assertNotNull(fixture.repository.resendMessage(id.uuid, packetId = 904, source = fixture.db.source))
            val replacement =
                assertIs<QueuedClaim.Claimed>(
                    fixture.repository.claimQueuedPacket(requeued.id, requeued.ownerToken),
                )
            assertNotEquals(first.attemptToken, replacement.attemptToken)
            assertEquals(904, replacement.packet.id)

            // The SDK queue receipt for the original attempt rejects; the replacement attempt owns the reused row.
            fixture.queueStatus(904, result = 32)
            runCurrent()

            val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
            assertEquals(MessageStatus.ENROUTE, row?.data?.status)
            assertEquals(-1, row?.routingError)
            assertEquals(replacement.attemptToken, fixture.repository.getActiveAttemptToken(id))
            assertTrue(fixture.repository.isCurrentQueuedClaim(replacement))
            assertFalse(fixture.repository.isCurrentQueuedClaim(first))
        } finally {
            fixture.client.disconnect()
            fixture.db.close()
        }
    }

    @Test
    fun `a stale ENROUTE projection cannot expose a requeued row for a replacement send`() = runTest {
        val projectionObserved = CompletableDeferred<OutgoingQueueStatusResult>()
        val fixture = fixture { repository ->
            object : PacketRepository by repository {
                override suspend fun applyOutgoingQueueStatus(
                    packet: MeshPacket,
                    status: MessageStatus,
                    source: DatabaseSource,
                    routingError: Int?,
                    expectedAttempt: QueuedSendAttempt?,
                ): OutgoingQueueStatusResult {
                    val result =
                        repository.applyOutgoingQueueStatus(
                            packet,
                            status,
                            source,
                            routingError,
                            expectedAttempt,
                        )
                    if (packet.id == 906 && status == MessageStatus.ENROUTE) {
                        projectionObserved.complete(result)
                    }
                    return result
                }
            }
        }
        try {
            val blocker = requireNotNull(fixture.client.sendPaced(clientPacket(898)))
            assertTrue(blocker.awaitAdmission())
            val (id, _) = fixture.saveUiMessage(packetId = 906)
            val queued = fixture.repository.getQueuedPackets().single { it.id == id }
            val first =
                assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
            fixture.handler.sendQueuedData(first)
            runCurrent()
            assertFalse(906 in fixture.transport.outboundPackets().map { it.id })

            assertNotNull(fixture.repository.resendMessage(id.uuid, packetId = 906, source = fixture.db.source))
            assertEquals(
                MessageStatus.QUEUED,
                fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)?.data?.status,
            )
            assertNull(fixture.repository.getActiveAttemptToken(id))

            fixture.queueStatus(898, result = 0)
            runCurrent()
            val projection =
                withTimeoutOrNull(5_000) { projectionObserved.await() }
                    ?: error("the stale attempt never reached the repository status projection")
            assertEquals(OutgoingQueueStatusResult.StaleAttempt, projection)

            // The original claim's send resumes once the blocker admits, so its ENROUTE projection and the
            // disconnect-driven settlement below both run against the requeued row and must stay stale.
            fixture.client.disconnect()
            runCurrent()

            val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
            assertEquals(MessageStatus.QUEUED, row?.data?.status)
            assertEquals(906, row?.packetId)
            assertNull(fixture.repository.getActiveAttemptToken(id))
            assertFalse(fixture.repository.isCurrentQueuedClaim(first))
        } finally {
            fixture.client.disconnect()
            fixture.db.close()
        }
    }

    @Test
    fun `a gated switch after precheck cannot change a colliding message in the replacement database`() = runTest {
        val fixture = fixture()
        val dbA = fixture.db
        val dbB = getInMemoryDatabaseBuilder().setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            seedNodeInfo(dbB)
            val (id, _) = fixture.saveUiMessage(packetId = 906)
            val rowA = assertNotNull(dbA.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid))
            dbB.packetDao().insert(rowA)
            val projectionDone = CompletableDeferred<Unit>()
            fixture.provider.afterNextWithDb = projectionDone
            fixture.provider.beforeNextWithDb = { fixture.provider.switchTo(dbB) }
            assertTrue(fixture.handler.sendToRadio(clientPacket(906), dbA.source))
            withTimeoutOrNull(5_000) { projectionDone.await() }
                ?: error("the foreign projection did not complete against the replacement database")
            val keptB = assertNotNull(dbB.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid))
            assertEquals(MessageStatus.QUEUED, keptB.data.status)
            assertEquals(-1, keptB.routingError)
            assertEquals(906, keptB.packetId)
            val keptA = assertNotNull(dbA.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid))
            assertEquals(MessageStatus.QUEUED, keptA.data.status)
            val projectionCalls = fixture.provider.withDbCount
            advanceTimeBy(PacketHandlerImpl.PERSISTED_STATUS_RETRY_DELAY)
            runCurrent()
            assertEquals(projectionCalls, fixture.provider.withDbCount, "a foreign projection must not retry")

            fixture.provider.switchTo(dbA)
            fixture.queueStatus(906, result = 0)
            runCurrent()
            val controlId = fixture.saveUiMessage(packetId = 907).first
            val controlProjected = CompletableDeferred<Unit>()
            fixture.provider.afterNextWithDb = controlProjected
            assertTrue(fixture.handler.sendToRadio(clientPacket(907), dbA.source))
            withTimeoutOrNull(5_000) { controlProjected.await() }
                ?: error("the owning storage projection did not complete")
            val controlRow = assertNotNull(dbA.packetDao().getPacketByPersistedId(controlId.myNodeNum, controlId.uuid))
            assertEquals(MessageStatus.ENROUTE, controlRow.data.status)
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)?.data?.status,
            )
            // The paced sends never observe an ack; run their post-SEND_ACK_TIMEOUT deadline work now while both
            // databases are still open, so teardown closes quiescent storage instead of racing the timers.
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT + PacketHandlerImpl.REARM_GRACE)
            runCurrent()
        } finally {
            fixture.client.disconnect()
            fixture.db.close()
            dbB.close()
        }
    }

    @Test
    fun `a gated switch after precheck cannot change a colliding reaction in the replacement database`() = runTest {
        val fixture = fixture()
        val dbA = fixture.db
        val dbB = getInMemoryDatabaseBuilder().setQueryCoroutineContext(StandardTestDispatcher(testScheduler)).build()
        try {
            seedNodeInfo(dbB)
            val reactionRow =
                ReactionEntity(
                    myNodeNum = LOCAL_NODE,
                    replyId = 77,
                    userId = NodeAddress.numToDefaultId(LOCAL_NODE),
                    emoji = "👍",
                    timestamp = 1L,
                    packetId = 908,
                    status = MessageStatus.QUEUED,
                    routingError = 7,
                )
            fixture.db.packetDao().insert(reactionRow)
            dbB.packetDao().insert(reactionRow)
            val reaction =
                DataPacket(
                    to = NodeAddress.numToDefaultId(PEER),
                    bytes = null,
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    replyId = 77,
                    emoji = 1,
                )
                    .apply {
                        from = NodeAddress.numToDefaultId(LOCAL_NODE)
                        id = 908
                    }
            val projectionDone = CompletableDeferred<Unit>()
            fixture.provider.afterNextWithDb = projectionDone
            fixture.provider.beforeNextWithDb = { fixture.provider.switchTo(dbB) }
            fixture.handler.sendData(reaction, dbA.source)
            withTimeoutOrNull(5_000) { projectionDone.await() }
                ?: error("the foreign reaction projection did not complete")
            val keptB = assertNotNull(dbB.packetDao().getReactionByPacketId(908))
            assertEquals(MessageStatus.QUEUED, keptB.status)
            assertEquals(7, keptB.routingError)
            val keptA = assertNotNull(dbA.packetDao().getReactionByPacketId(908))
            assertEquals(MessageStatus.QUEUED, keptA.status)
            assertEquals(7, keptA.routingError)
            val projectionCalls = fixture.provider.withDbCount
            advanceTimeBy(PacketHandlerImpl.PERSISTED_STATUS_RETRY_DELAY)
            runCurrent()
            assertEquals(
                projectionCalls,
                fixture.provider.withDbCount,
                "a foreign reaction projection must not retry",
            )

            fixture.provider.switchTo(dbA)
            fixture.queueStatus(908, result = 0)
            runCurrent()
            fixture.db.packetDao().insert(reactionRow.copy(replyId = 78, packetId = 909))
            val control = reaction.copy(replyId = 78).apply { id = 909 }
            val controlProjected = CompletableDeferred<Unit>()
            fixture.provider.afterNextWithDb = controlProjected
            fixture.handler.sendData(control, dbA.source)
            withTimeoutOrNull(5_000) { controlProjected.await() }
                ?: error("the owning storage reaction projection did not complete")
            assertEquals(MessageStatus.ENROUTE, dbA.packetDao().getReactionByPacketId(909)?.status)
            assertEquals(MessageStatus.QUEUED, dbB.packetDao().getReactionByPacketId(908)?.status)
            // Same drain as the message variant: the deadline timers must fire while the storage is open.
            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT + PacketHandlerImpl.REARM_GRACE)
            runCurrent()
        } finally {
            fixture.client.disconnect()
            fixture.db.close()
            dbB.close()
        }
    }

    @Test
    fun `a stale dispatch failure cannot clear a replacement claim that reused the row and packet id`() = runTest {
        val fixture = fixture()
        try {
            val blocker = requireNotNull(fixture.client.sendPaced(clientPacket(899)))
            assertTrue(blocker.awaitAdmission())
            val (id, _) = fixture.saveUiMessage(packetId = 905)
            val queued = fixture.repository.getQueuedPackets().single { it.id == id }
            val first =
                assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(queued.id, queued.ownerToken))
            fixture.handler.sendQueuedData(first)
            runCurrent()
            assertTrue(899 in fixture.transport.outboundPackets().map { it.id })
            assertFalse(905 in fixture.transport.outboundPackets().map { it.id })

            val requeued =
                assertNotNull(fixture.repository.resendMessage(id.uuid, packetId = 905, source = fixture.db.source))
            val replacement =
                assertIs<QueuedClaim.Claimed>(
                    fixture.repository.claimQueuedPacket(requeued.id, requeued.ownerToken),
                )
            assertNotEquals(first.attemptToken, replacement.attemptToken)
            assertEquals(905, replacement.packet.id)

            fixture.radio.disconnect()
            fixture.client.disconnect()
            runCurrent()

            val row = fixture.db.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)
            assertEquals(MessageStatus.ENROUTE, row?.data?.status)
            assertEquals(-1, row?.routingError)
            assertEquals(replacement.attemptToken, fixture.repository.getActiveAttemptToken(id))
            assertTrue(fixture.repository.isCurrentQueuedClaim(replacement))
            assertFalse(fixture.repository.isCurrentQueuedClaim(first))
        } finally {
            fixture.client.disconnect()
            fixture.db.close()
        }
    }

    private fun clientPacket(id: Int): MeshPacket = MeshPacket.Builder()
        .also { wb ->
            wb.from = LOCAL_NODE
            wb.to = PEER
            wb.id = id
            wb.decoded = Data.Builder().also { data -> data.portnum = PortNum.TEXT_MESSAGE_APP }.build()
        }
        .build()

    private suspend fun seedNodeInfo(db: MeshtasticDatabase) {
        // Persisted-row reads are scoped to the selected radio's my_node row.
        db.nodeInfoDao()
            .setMyNodeInfo(
                MyNodeEntity(
                    myNodeNum = LOCAL_NODE,
                    model = null,
                    firmwareVersion = null,
                    minAppVersion = 0,
                    hasWifi = false,
                ),
            )
    }

    private suspend fun TestScope.fixture(
        wrapRepository: (PacketRepositoryImpl) -> PacketRepository = { it },
    ): Fixture {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val db = getInMemoryDatabaseBuilder().setQueryCoroutineContext(dispatcher).build()
        seedNodeInfo(db)
        val provider = SingleDatabaseProvider(db)
        val repository = PacketRepositoryImpl(provider, CoroutineDispatchers(dispatcher, dispatcher, dispatcher))
        val handlerRepository = wrapRepository(repository)
        val transport =
            FakeRadioTransport(TransportIdentity("fake:outgoing"), autoHandshake = true, nodeNum = LOCAL_NODE)
        val client =
            RadioClient.Builder()
                .transport(transport)
                .storage(InMemoryStorageProvider())
                .coroutineContext(backgroundScope.coroutineContext)
                .autoSyncTimeOnConnect(false)
                .build()
        client.connect()
        val radio =
            FakeRadioInterfaceService(backgroundScope).apply {
                setDeviceAddress("tselected")
                connect()
                this.client = client
            }
        val radioService =
            object : RadioInterfaceService by radio {
                override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? =
                    if (radio.isSessionActive(session)) client.sendPaced(packet) else null
            }
        val nodeManager = FakeNodeManager().apply { setMyNodeNum(LOCAL_NODE) }
        val handler =
            PacketHandlerImpl(
                lazy { handlerRepository },
                provider,
                radioService,
                FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) },
                nodeManager,
                backgroundScope.asServiceScope(),
            )
        return Fixture(handler, repository, db, transport, client, radio, provider)
    }

    private class Fixture(
        val handler: PacketHandlerImpl,
        val repository: PacketRepositoryImpl,
        val db: MeshtasticDatabase,
        val transport: FakeRadioTransport,
        val client: RadioClient,
        val radio: FakeRadioInterfaceService,
        val provider: SingleDatabaseProvider,
    ) {
        /** Stores a text the way SendMessageUseCase does: sender is our "!id", status QUEUED. */
        suspend fun saveUiMessage(packetId: Int): Pair<PersistedPacketId, DataPacket> {
            val peer = NodeAddress.numToDefaultId(PEER)
            val packet =
                DataPacket(peer, 0, "hello", null).apply {
                    from = NodeAddress.numToDefaultId(LOCAL_NODE)
                    id = packetId
                    status = MessageStatus.QUEUED
                }
            return repository.savePacket(LOCAL_NODE, "0$peer", packet, nowMillis) to packet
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
    }

    private class SingleDatabaseProvider(initial: MeshtasticDatabase) : DatabaseProvider {
        private val current = MutableStateFlow(initial)
        override val currentDb: StateFlow<MeshtasticDatabase> = current
        private val revision = MutableStateFlow(0L)
        override val currentDbRevision: StateFlow<Long> = revision

        /** Test hooks around the next [withDb] admission, to land a switch between precheck and write. */
        var beforeNextWithDb: (suspend () -> Unit)? = null
        var afterNextWithDb: CompletableDeferred<Unit>? = null
        var withDbCount: Int = 0
            private set

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            currentDb.flatMapLatest(query)

        override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = block(current.value)

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
            withDbCount += 1
            val before = beforeNextWithDb
            val after = afterNextWithDb
            beforeNextWithDb = null
            afterNextWithDb = null
            before?.invoke()
            val result = block(current.value)
            after?.complete(Unit)
            return result
        }

        fun switchTo(database: MeshtasticDatabase) {
            if (current.value === database) return
            current.value = database
            revision.value += 1
        }
    }

    private companion object {
        const val LOCAL_NODE = 123
        const val PEER = 456
    }
}
