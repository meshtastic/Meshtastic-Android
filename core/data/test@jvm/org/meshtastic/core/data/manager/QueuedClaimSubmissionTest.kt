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

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.data.repository.PacketRepositoryImpl
import org.meshtastic.core.database.BusyTimeoutSQLiteDriver
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.service.InProcessMessageQueue
import org.meshtastic.core.service.QueuedPacketClaims
import org.meshtastic.core.service.SendQueuedMessage
import org.meshtastic.core.service.WorkOutcome
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.InMemoryStorageProvider
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.TransportIdentity
import org.meshtastic.sdk.testing.FakeRadioTransport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val GATE_TIMEOUT_SECONDS = 5L
private const val GATE_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalCoroutinesApi::class)
class QueuedClaimSubmissionTest {
    @Test
    fun inProcessQueueRefusesClaimSupersededAtGuardWithReusedPacketId() = runTest {
        assertSupersededClaimRefused(
            queuePath = QueuePath.IN_PROCESS,
            reusePacketId = true,
            holdAt = HoldPoint.AT_GUARD,
        )
    }

    @Test
    fun workerQueueRefusesClaimSupersededAtGuardWithNewPacketId() = runTest {
        assertSupersededClaimRefused(
            queuePath = QueuePath.WORKER,
            reusePacketId = false,
            holdAt = HoldPoint.AT_GUARD,
        )
    }

    @Test
    fun inProcessQueueRefusesClaimSupersededBeforeEntryWithNewPacketId() = runTest {
        assertSupersededClaimRefused(
            queuePath = QueuePath.IN_PROCESS,
            reusePacketId = false,
            holdAt = HoldPoint.BEFORE_ENTRY,
        )
    }

    @Test
    fun workerQueueRefusesClaimSupersededBeforeEntryWithReusedPacketId() = runTest {
        assertSupersededClaimRefused(
            queuePath = QueuePath.WORKER,
            reusePacketId = true,
            holdAt = HoldPoint.BEFORE_ENTRY,
        )
    }

    private suspend fun TestScope.assertSupersededClaimRefused(
        queuePath: QueuePath,
        reusePacketId: Boolean,
        holdAt: HoldPoint,
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val dispatchers = CoroutineDispatchers(main = dispatcher, io = dispatcher, default = dispatcher)
        val databases = FakeDatabaseProvider()
        val repository = FakePacketRepository()
        val source = databases.currentDb.value.source
        repository.publishMessageSource(source)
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
        val sentPaced = mutableListOf<MeshPacket>()
        val radioService =
            object : RadioInterfaceService by radio {
                override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? {
                    sentPaced += packet
                    return if (radio.isSessionActive(session)) client.sendPaced(packet) else null
                }
            }
        val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
        val nodeManager = FakeNodeManager().apply { setMyNodeNum(LOCAL_NODE) }
        val holdReached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldRollbackObserved = CompletableDeferred<Unit>()
        val claimed = mutableListOf<QueuedClaim.Claimed>()
        val rollbacks = mutableListOf<Pair<QueuedClaim.Claimed, QueuedSettlementOutcome>>()
        var oldClaim: QueuedClaim.Claimed? = null
        var guardHeld = false
        val repositoryForHandler: PacketRepository =
            object : PacketRepository by repository {
                override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim =
                    repository.claimQueuedPacket(id, expectedOwner).also { claim ->
                        if (claim is QueuedClaim.Claimed) {
                            claimed += claim
                            if (oldClaim == null) oldClaim = claim
                        }
                    }

                override suspend fun claimQueuedPacketByPacketIdIfUnique(
                    packetId: Int,
                    expectedOwner: String?,
                ): QueuedClaim = repository.claimQueuedPacketByPacketIdIfUnique(packetId, expectedOwner).also { claim ->
                    if (claim is QueuedClaim.Claimed) {
                        claimed += claim
                        if (oldClaim == null) oldClaim = claim
                    }
                }

                override suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T? {
                    if (holdAt == HoldPoint.AT_GUARD && claim == oldClaim && !guardHeld) {
                        guardHeld = true
                        holdReached.complete(Unit)
                        release.await()
                    }
                    return repository.withCurrentQueuedClaim(claim, block)
                }

                override suspend fun rollbackEnroutePacket(
                    claim: QueuedClaim.Claimed,
                    refusedBeforeSend: Boolean,
                ): QueuedSettlementOutcome =
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend).also { outcome ->
                        rollbacks += claim to outcome
                        if (claim == oldClaim) oldRollbackObserved.complete(Unit)
                    }
            }
        val handler =
            PacketHandlerImpl(
                lazy { repositoryForHandler },
                databases,
                radioService,
                serviceRepository,
                nodeManager,
                backgroundScope.asServiceScope(),
            )
        val connection = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
        var entryHeld = false
        val radioController =
            object : RadioController by connection {
                override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
                    if (holdAt == HoldPoint.BEFORE_ENTRY && !entryHeld) {
                        entryHeld = true
                        holdReached.complete(Unit)
                        release.await()
                    }
                    handler.sendQueuedData(claim)
                }
            }
        val oldPacketId = OLD_PACKET_ID
        val replacementPacketId = if (reusePacketId) oldPacketId else REPLACEMENT_PACKET_ID
        val inProcessQueue =
            if (queuePath == QueuePath.IN_PROCESS) {
                InProcessMessageQueue(repositoryForHandler, radioController, dispatchers)
            } else {
                null
            }
        try {
            val saved =
                repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(oldPacketId, "old"),
                    receivedTime = 1L,
                )
            val oldWorkerOutcome =
                if (queuePath == QueuePath.WORKER) {
                    async(start = CoroutineStart.UNDISPATCHED) {
                        SendQueuedMessage(claimsOf(repositoryForHandler), radioController)
                            .run(
                                persistedUuid = saved.id.uuid,
                                myNodeNum = saved.id.myNodeNum,
                                legacyPacketId = 0,
                                ownerToken = saved.ownerToken,
                            )
                    }
                } else {
                    inProcessQueue!!.enqueue(saved.id, saved.ownerToken)
                    null
                }
            runCurrent()
            assertTrue(holdReached.isCompleted)
            assertTrue(sentPaced.isEmpty())
            val old = assertNotNull(oldClaim)

            val origin = assertNotNull(repository.resendMessage(saved.id.uuid, replacementPacketId, source))
            repository.replaceQueuedPacketContent(saved.id, queuedPacket(replacementPacketId, "replacement"))
            val replacementOutcome =
                if (queuePath == QueuePath.WORKER) {
                    SendQueuedMessage(claimsOf(repositoryForHandler), radioController)
                        .run(
                            persistedUuid = origin.id.uuid,
                            myNodeNum = origin.id.myNodeNum,
                            legacyPacketId = 0,
                            ownerToken = origin.ownerToken,
                        )
                } else {
                    inProcessQueue!!.enqueue(origin.id, origin.ownerToken)
                    null
                }
            runCurrent()
            if (replacementOutcome != null) {
                assertEquals(WorkOutcome.Success, replacementOutcome)
            }
            assertEquals(1, sentPaced.size)
            val sentReplacement = sentPaced.single()
            assertEquals(replacementPacketId, sentReplacement.id)
            assertEquals("replacement", sentReplacement.decoded?.payload?.utf8())
            assertEquals(LOCAL_NODE, sentReplacement.from)
            assertEquals(PEER, sentReplacement.to)

            release.complete(Unit)
            runCurrent()
            if (oldWorkerOutcome != null) {
                assertTrue(oldWorkerOutcome.isCompleted)
                assertEquals(WorkOutcome.Success, oldWorkerOutcome.await())
            }
            runCurrent()

            val replacementClaim = claimed.last()
            assertEquals(2, claimed.size)
            assertNotEquals(old.attemptToken, replacementClaim.attemptToken)
            assertEquals(saved.id, replacementClaim.id)
            assertEquals(replacementPacketId, replacementClaim.packet.id)
            assertEquals("replacement", replacementClaim.packet.text)
            assertTrue(oldRollbackObserved.isCompleted)
            assertEquals(listOf(old to QueuedSettlementOutcome.Rejected), rollbacks.toList())
            assertEquals(listOf(saved.id, saved.id), repository.claimQueuedPacketCalls)
            assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
            assertFalse(repository.isCurrentQueuedClaim(old))
            assertTrue(repository.isCurrentQueuedClaim(replacementClaim))
            assertEquals(listOf(replacementPacketId), sentPaced.map { it.id })
            assertEquals("replacement", sentPaced.single().decoded?.payload?.utf8())
        } finally {
            client.disconnect()
            databases.close()
        }
    }

    @Test
    fun `an ambiguous production queued send arms its timeout without rollback or retry`() = runTest {
        val fixture = RoomSubmissionFixture(backgroundScope, testScheduler)
        fixture.start()
        try {
            val saved =
                fixture.repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "ambiguous"),
                    receivedTime = 1L,
                )
            val connection = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
            val radioController =
                object : RadioController by connection {
                    override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
                        fixture.handler.sendQueuedData(claim)
                    }
                }
            val sender = SendQueuedMessage(claimsOf(fixture.repository), radioController)

            val outcome = sender.run(saved.id.uuid, saved.id.myNodeNum, 0, saved.ownerToken)

            assertEquals(WorkOutcome.Failure, outcome)
            assertEquals(listOf(OLD_PACKET_ID), fixture.sentPaced.map { it.id })
            assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(saved.id)?.status)
            assertNotNull(fixture.repository.getActiveAttemptToken(saved.id))

            advanceTimeBy(PacketHandlerImpl.SEND_ACK_TIMEOUT.inWholeMilliseconds - 1)
            runCurrent()
            assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(saved.id)?.status)
            advanceTimeBy(2)
            runCurrent()
            val settled =
                assertNotNull(fixture.db.packetDao().getPacketByPersistedId(saved.id.myNodeNum, saved.id.uuid))
            assertEquals(MessageStatus.ERROR, settled.data.status)
            assertEquals(Routing.Error.TIMEOUT.value, settled.routingError)
            assertNull(fixture.repository.getActiveAttemptToken(saved.id))
        } finally {
            fixture.close()
        }
    }

    @Test
    fun `a production queued send refused before submit rolls its exact claim back and retries`() = runTest {
        val fixture = RoomSubmissionFixture(backgroundScope, testScheduler)
        fixture.start()
        try {
            val saved =
                fixture.repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "refused"),
                    receivedTime = 1L,
                )
            val connection = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
            val claimed = CompletableDeferred<QueuedClaim.Claimed>()
            val release = CompletableDeferred<Unit>()
            val radioController =
                object : RadioController by connection {
                    override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
                        claimed.complete(claim)
                        release.await()
                        fixture.handler.sendQueuedData(claim)
                    }
                }
            val sender = SendQueuedMessage(claimsOf(fixture.repository), radioController)
            val send = async { sender.run(saved.id.uuid, saved.id.myNodeNum, 0, saved.ownerToken) }
            val claim =
                assertIs<QueuedClaim.Claimed>(
                    withTimeoutOrNull(5_000) { claimed.await() } ?: error("the queued send was never claimed"),
                )
            assertEquals(MessageStatus.ENROUTE, fixture.repository.getPacketByPersistedId(saved.id)?.status)

            fixture.radio.disconnect()
            release.complete(Unit)
            val outcome = withTimeoutOrNull(5_000) { send.await() } ?: error("the refused send did not settle")

            assertEquals(WorkOutcome.Retry, outcome)
            assertTrue(fixture.sentPaced.isEmpty())
            val row = assertNotNull(fixture.db.packetDao().getPacketByPersistedId(saved.id.myNodeNum, saved.id.uuid))
            assertEquals(MessageStatus.QUEUED, row.data.status)
            assertEquals(OLD_PACKET_ID, row.packetId)
            assertNull(fixture.repository.getActiveAttemptToken(saved.id))
            assertEquals(fixture.db.source, claim.source)
            assertTrue(fixture.repository.getQueuedPackets().any { it.id == saved.id })
        } finally {
            fixture.close()
        }
    }

    private fun claimsOf(repository: PacketRepository): QueuedPacketClaims = object : QueuedPacketClaims {
        override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim =
            repository.claimQueuedPacket(id, expectedOwner)

        override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?): QueuedClaim =
            repository.claimQueuedPacketByPacketIdIfUnique(packetId, expectedOwner)

        override suspend fun getQueuedPackets(): List<PersistedQueuedPacket> = repository.getQueuedPackets()

        override suspend fun rollbackEnroutePacket(
            claim: QueuedClaim.Claimed,
            refusedBeforeSend: Boolean,
        ): QueuedSettlementOutcome = repository.rollbackEnroutePacket(claim, refusedBeforeSend)

        override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome =
            repository.markQueuedPacketFailed(claim)
    }

    private fun queuedPacket(id: Int, text: String): DataPacket = DataPacket(
        to = NodeAddress.numToDefaultId(PEER),
        bytes = text.encodeToByteArray().toByteString(),
        dataType = PortNum.TEXT_MESSAGE_APP.value,
        id = id,
        status = MessageStatus.QUEUED,
    )

    private enum class QueuePath {
        WORKER,
        IN_PROCESS,
    }

    private enum class HoldPoint {
        BEFORE_ENTRY,
        AT_GUARD,
    }

    @Test
    fun requeueHoldingAdmissionLockBlocksTheOldClaimFromSubmitting() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val drivers = CoroutineDispatchers(io = Dispatchers.IO, main = dispatcher, default = Dispatchers.Default)
        val pausing =
            PausingSqlDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "BEGIN IMMEDIATE" in sql },
            )
        val databases = FakeDatabaseProvider()
        val initial = databases.currentDb.value
        val db = getInMemoryDatabaseBuilder().setDriver(pausing).build()
        databases.switchTo(db)
        initial.close()
        val repository = PacketRepositoryImpl(databases, drivers)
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
        val sentPaced = mutableListOf<MeshPacket>()
        val radioService =
            object : RadioInterfaceService by radio {
                override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? {
                    sentPaced += packet
                    return if (radio.isSessionActive(session)) client.sendPaced(packet) else null
                }
            }
        val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
        val nodeManager = FakeNodeManager().apply { setMyNodeNum(LOCAL_NODE) }
        val handler =
            PacketHandlerImpl(
                lazy { repository },
                databases,
                radioService,
                serviceRepository,
                nodeManager,
                backgroundScope.asServiceScope(),
            )
        try {
            val saved =
                repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "old"),
                    receivedTime = 1L,
                )
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            pausing.arm()
            val requeue =
                async(Dispatchers.IO) {
                    val origin = repository.resendMessage(saved.id.uuid, REPLACEMENT_PACKET_ID, db.source)
                    origin?.let { repository.claimQueuedPacket(saved.id, it.ownerToken) }
                }
            awaitGate(pausing.gateReached, "the requeue must reach its admission transaction")
            val oldSend =
                async(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        handler.sendQueuedData(claim)
                        null
                    } catch (e: Exception) {
                        e
                    }
                }
            assertFalse(oldSend.isCompleted, "the old claim must wait for the requeue's admission lock")
            assertTrue(sentPaced.isEmpty(), "the old claim must not submit while the requeue holds its row")
            pausing.releaseGate()
            val failure = assertIs<RadioRequestRejectedException>(oldSend.await())
            assertFalse(failure.permanent)
            val replacement = assertIs<QueuedClaim.Claimed>(requeue.await())
            assertNotEquals(claim.attemptToken, replacement.attemptToken)
            assertEquals(REPLACEMENT_PACKET_ID, replacement.packet.id)
            assertTrue(repository.isCurrentQueuedClaim(replacement))
            assertFalse(repository.isCurrentQueuedClaim(claim))
            assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
            assertTrue(sentPaced.isEmpty())
        } finally {
            pausing.releaseGate()
            client.disconnect()
            databases.close()
        }
    }

    @Test
    fun guardExcludesRequeueAndReclaimUntilSynchronousHandoffReturns() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val drivers = CoroutineDispatchers(main = dispatcher, io = dispatcher, default = dispatcher)
        val databases = FakeDatabaseProvider()
        val initial = databases.currentDb.value
        val db = getInMemoryDatabaseBuilder().setQueryCoroutineContext(dispatcher).build()
        databases.switchTo(db)
        initial.close()
        val repository = PacketRepositoryImpl(databases, drivers)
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
        val sendEntered = CompletableDeferred<Unit>()
        val releaseSend = CountDownLatch(1)
        val sentPaced = mutableListOf<MeshPacket>()
        val radioService =
            object : RadioInterfaceService by radio {
                override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? {
                    sentPaced += packet
                    sendEntered.complete(Unit)
                    check(releaseSend.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        "timed out waiting to release the paused send handoff"
                    }
                    return null
                }
            }
        val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
        val nodeManager = FakeNodeManager().apply { setMyNodeNum(LOCAL_NODE) }
        val handler =
            PacketHandlerImpl(
                lazy { repository },
                databases,
                radioService,
                serviceRepository,
                nodeManager,
                backgroundScope.asServiceScope(),
            )
        try {
            val saved =
                repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "old"),
                    receivedTime = 1L,
                )
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            val oldSend =
                async(Dispatchers.IO) {
                    try {
                        handler.sendQueuedData(claim)
                        null
                    } catch (e: Exception) {
                        e
                    }
                }
            awaitGate(sendEntered, "the synchronous handoff must reach sendPaced")
            assertEquals(listOf(OLD_PACKET_ID), sentPaced.map { it.id })
            val requeue =
                async(dispatcher, start = CoroutineStart.UNDISPATCHED) {
                    val origin = repository.resendMessage(saved.id.uuid, REPLACEMENT_PACKET_ID, db.source)
                    origin?.let { repository.claimQueuedPacket(saved.id, it.ownerToken) }
                }
            assertFalse(requeue.isCompleted, "requeue and reclaim must wait for the synchronous submit to return")
            assertTrue(repository.isCurrentQueuedClaim(claim))
            assertEquals(claim.attemptToken, repository.getActiveAttemptToken(saved.id))
            releaseSend.countDown()
            val failure = oldSend.await()
            assertIs<IllegalStateException>(failure)
            val replacement = assertIs<QueuedClaim.Claimed>(requeue.await())
            assertNotEquals(claim.attemptToken, replacement.attemptToken)
            assertEquals(REPLACEMENT_PACKET_ID, replacement.packet.id)
            assertFalse(repository.isCurrentQueuedClaim(claim))
            assertTrue(repository.isCurrentQueuedClaim(replacement))
            assertEquals(MessageStatus.ENROUTE, repository.getPacketByPersistedId(saved.id)?.status)
        } finally {
            releaseSend.countDown()
            client.disconnect()
            databases.close()
        }
    }

    @Test
    fun deletionWaitingBeforeFinalValidationPreventsSubmitAndRemovesRow() = runTest {
        val pausing =
            PausingSqlDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> sql.contains("DELETE FROM packet", ignoreCase = true) },
            )
        val fixture = RoomSubmissionFixture(backgroundScope, testScheduler, driver = pausing)
        fixture.start()
        try {
            val saved =
                fixture.repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "old"),
                    receivedTime = 1L,
                )
            val claim = assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(saved.id, saved.ownerToken))
            pausing.arm()
            val deletion =
                async(Dispatchers.IO) {
                    fixture.repository.deleteMessages(listOf(saved.id.uuid), fixture.db.source)
                }
            awaitGate(pausing.gateReached, "the deletion must reach its packet-delete statement")
            val send =
                async(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        fixture.handler.sendQueuedData(claim)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            assertFalse(
                send.isCompleted,
                "the queued send must wait for the deletion's pool lock",
            )
            assertTrue(fixture.sentPaced.isEmpty(), "a row being deleted must not be submitted")
            pausing.releaseGate()
            awaitWithin("the deletion to commit") { deletion.await() }
            val sendResult =
                withTimeoutOrNull(GATE_TIMEOUT_MS) { send.await() }
                    ?: error("the queued send did not settle after the deletion released the pool lock")
            val failure = assertIs<RadioRequestRejectedException>(sendResult.exceptionOrNull())
            assertFalse(failure.permanent)
            assertTrue(fixture.sentPaced.isEmpty(), "a deleted row must never reach sendPaced")
            assertNull(
                fixture.db.packetDao().getPacketByPersistedId(0, saved.id.uuid),
                "the deletion must durably remove the queued row",
            )
            assertFalse(fixture.repository.isCurrentQueuedClaim(claim))
            assertNull(fixture.repository.getActiveAttemptToken(saved.id))
            assertNull(fixture.repository.withCurrentQueuedClaim(claim) { "stale" })
            assertIs<QueuedClaim.Unavailable>(fixture.repository.claimQueuedPacket(saved.id, saved.ownerToken))
        } finally {
            pausing.releaseGate()
            fixture.close()
        }
    }

    @Test
    fun inProgressSubmitBlocksDeletionUntilHandoffReturnsThenDeletesRow() = runTest {
        val sendEntered = CompletableDeferred<Unit>()
        val releaseSend = CountDownLatch(1)
        val fixture =
            RoomSubmissionFixture(backgroundScope, testScheduler) { _, _ ->
                sendEntered.complete(Unit)
                check(releaseSend.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    "timed out waiting to release the paused send handoff"
                }
                null
            }
        fixture.start()
        try {
            val saved =
                fixture.repository.saveQueuedPacket(
                    myNodeNum = 0,
                    contactKey = CONTACT,
                    packet = queuedPacket(OLD_PACKET_ID, "old"),
                    receivedTime = 1L,
                )
            val claim = assertIs<QueuedClaim.Claimed>(fixture.repository.claimQueuedPacket(saved.id, saved.ownerToken))
            val send =
                async(Dispatchers.IO) {
                    try {
                        fixture.handler.sendQueuedData(claim)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            awaitGate(sendEntered, "the queued send must reach its synchronous handoff")
            assertEquals(listOf(OLD_PACKET_ID), fixture.sentPaced.map { it.id })
            val deletion =
                async(fixture.dispatcher, start = CoroutineStart.UNDISPATCHED) {
                    fixture.repository.deleteMessages(listOf(saved.id.uuid), fixture.db.source)
                }
            assertFalse(deletion.isCompleted, "the deletion must wait for the synchronous submit to return")
            assertNotNull(
                fixture.db.packetDao().getPacketByPersistedId(0, saved.id.uuid),
                "the row must survive while the submit owns the pool guard",
            )
            assertTrue(fixture.repository.isCurrentQueuedClaim(claim))
            releaseSend.countDown()
            val sendResult = awaitWithin("the submit handoff to return") { send.await() }
            assertIs<IllegalStateException>(sendResult.exceptionOrNull())
            val deletionDone =
                withTimeoutOrNull(GATE_TIMEOUT_MS) {
                    deletion.await()
                    true
                } ?: error("the deletion did not complete after the submit handoff returned")
            assertTrue(deletionDone)
            assertNull(
                fixture.db.packetDao().getPacketByPersistedId(0, saved.id.uuid),
                "the deletion must durably remove the row after the handoff returns",
            )
            assertFalse(fixture.repository.isCurrentQueuedClaim(claim))
            assertNull(fixture.repository.getActiveAttemptToken(saved.id))
            assertNull(fixture.repository.withCurrentQueuedClaim(claim) { "stale" })
            assertIs<QueuedClaim.Unavailable>(fixture.repository.claimQueuedPacket(saved.id, saved.ownerToken))
            assertEquals(listOf(OLD_PACKET_ID), fixture.sentPaced.map { it.id }, "a started submit is not recalled")
        } finally {
            releaseSend.countDown()
            fixture.close()
        }
    }

    private class PausingSqlDriver(private val delegate: SQLiteDriver, private val pauseOnSql: (String) -> Boolean) :
        SQLiteDriver {
        private val armed = AtomicBoolean(false)
        val gateReached = CompletableDeferred<Unit>()
        private val release = CountDownLatch(1)

        fun arm() {
            armed.set(true)
        }

        fun releaseGate() {
            release.countDown()
        }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        override fun step(): Boolean {
                            if (pauseOnSql(sql) && armed.compareAndSet(true, false)) {
                                gateReached.complete(Unit)
                                check(release.await(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                                    "timed out waiting to release the paused SQL gate"
                                }
                            }
                            return statement.step()
                        }
                    }
                }
            }
        }
    }

    private class RoomSubmissionFixture(
        scope: CoroutineScope,
        testScheduler: TestCoroutineScheduler,
        private val driver: SQLiteDriver? = null,
        private val onSendPaced: (RadioSessionContext, MeshPacket) -> PacedMessageHandle? = { _, _ -> null },
    ) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        private val drivers =
            if (driver == null) {
                CoroutineDispatchers(main = dispatcher, io = dispatcher, default = dispatcher)
            } else {
                CoroutineDispatchers(main = dispatcher, io = Dispatchers.IO, default = Dispatchers.Default)
            }
        private val databases = FakeDatabaseProvider()
        private val initial = databases.currentDb.value
        val db =
            getInMemoryDatabaseBuilder()
                .apply {
                    val currentDriver = driver
                    if (currentDriver == null) {
                        setQueryCoroutineContext(dispatcher)
                    } else {
                        setDriver(currentDriver)
                    }
                }
                .build()
        val sentPaced = mutableListOf<MeshPacket>()
        private val client: RadioClient
        val radio: FakeRadioInterfaceService
        val repository: PacketRepositoryImpl
        val handler: PacketHandlerImpl

        init {
            databases.switchTo(db)
            initial.close()
            repository = PacketRepositoryImpl(databases, drivers)
            val transport =
                FakeRadioTransport(TransportIdentity("fake:outgoing"), autoHandshake = true, nodeNum = LOCAL_NODE)
            client =
                RadioClient.Builder()
                    .transport(transport)
                    .storage(InMemoryStorageProvider())
                    .coroutineContext(scope.coroutineContext)
                    .autoSyncTimeOnConnect(false)
                    .sendAckTimeout(PacketHandlerImpl.SEND_ACK_TIMEOUT)
                    .build()
            radio =
                FakeRadioInterfaceService(scope).apply {
                    setDeviceAddress("tselected")
                    connect()
                    this.client = this@RoomSubmissionFixture.client
                }
            val radioService =
                object : RadioInterfaceService by radio {
                    override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? {
                        sentPaced += packet
                        return onSendPaced(session, packet)
                    }
                }
            val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
            val nodeManager = FakeNodeManager().apply { setMyNodeNum(LOCAL_NODE) }
            handler =
                PacketHandlerImpl(
                    lazy { repository },
                    databases,
                    radioService,
                    serviceRepository,
                    nodeManager,
                    scope.asServiceScope(),
                )
        }

        /** Connects the radio client: the SDK connect is suspending, so the owning test starts it in its body. */
        suspend fun start() {
            client.connect()
        }

        suspend fun close() {
            client.disconnect()
            databases.close()
        }
    }

    private suspend fun awaitGate(gate: CompletableDeferred<Unit>, message: String) {
        awaitWithin(message) { gate.await() }
    }

    private suspend fun <T : Any> awaitWithin(message: String, block: suspend () -> T): T =
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(GATE_TIMEOUT_MS) { block() }
        } ?: error("timed out waiting for $message")

    private companion object {
        const val LOCAL_NODE = 123
        const val PEER = 456
        const val OLD_PACKET_ID = 100
        const val REPLACEMENT_PACKET_ID = 200
        val CONTACT = "0" + NodeAddress.numToDefaultId(PEER)
    }
}
