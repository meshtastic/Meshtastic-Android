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

import androidx.paging.cachedIn
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import org.meshtastic.core.database.BusyTimeoutSQLiteDriver
import org.meshtastic.core.database.DatabaseOperationTimeoutException
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.MeshtasticDatabase.Companion.configureCommon
import org.meshtastic.core.database.MeshtasticDatabaseConstructor
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.Packet
import org.meshtastic.core.database.entity.ReactionEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.OutgoingQueueStatusResult
import org.meshtastic.core.repository.OutgoingReactionQueueStatusResult
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSendAttempt
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.service.InProcessMessageQueue
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.paging.PagingDataTestPresenter
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.CapturingLogWriter
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * Proofs for row-supplying-database tokens: every paged row carries the token of the database its generation mapped it
 * from, and a delete is admitted only when its token names the database the write actually reaches.
 */
class PacketRepositoryTest : CommonPacketRepositoryTest() {

    @Test
    fun `nonpaged reply parents carry their supplying database's token across replacement`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 10, text = "parent in A"), 1L)
            repository.savePacket(
                0,
                contact,
                textPacket(id = 20, text = "reply in A").copy(replyId = 10),
                2L,
            )
            assertEquals(
                dbA.source,
                repository
                    .getMessagesFrom(contact, getNode = ::testNode)
                    .first()
                    .single { it.packetId == 20 }
                    .originalMessage
                    ?.source,
                "a reply's parent carries the database that supplied the parent row",
            )

            // After the replacement database publishes, its own colliding parent decorates B's reply
            // with B's token: the preview never carries the superseded database's source.
            seedRow(db = dbB, contact = contact, uuid = 1L, text = "parent in B", packetId = 10)
            dbProvider.switchTo(dbB)
            repository.savePacket(
                0,
                contact,
                textPacket(id = 20, text = "reply in B").copy(replyId = 10),
                3L,
            )
            val decorated =
                repository.getMessagesFrom(contact, getNode = ::testNode).first().single { it.packetId == 20 }
            assertEquals("parent in B", decorated.originalMessage?.text)
            assertEquals(
                dbB.source,
                decorated.originalMessage?.source,
                "a replacement database decorates its own reply parent with its own token",
            )
        } finally {
            dbProvider.switchTo(dbA)
            dbB.close()
        }
    }

    @Test
    fun `paged rows carry the token of their supplying database across databases sharing a uuid`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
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
            try {
                repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
                awaitRowTokens(presenter) { it == listOf(dbA.source) }

                dbProvider.switchTo(dbB)
                repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)
                // Same uuid, different database: the generation mapping stamps B's own token on B's rows.
                awaitRowTokens(presenter) { it == listOf(dbB.source) }
                assertNotEquals(dbA.source, dbB.source, "row uuids are only unique within one database")
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `filtered and unfiltered paged rows carry the token of their supplying database`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        repository.savePacket(0, contact, textPacket(id = 1, text = "kept"), 1L, filtered = true)
        repository.savePacket(0, contact, textPacket(id = 2, text = "visible"), 2L)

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
            awaitRowTokens(presenter) { texts(presenter) == listOf("visible", "kept") }
            assertEquals(listOf(db.source, db.source), tokens(presenter), "the show-filtered path stamps its rows")
            collector.cancel()

            val filteredPresenter = PagingDataTestPresenter<Message>()
            val filteredCollector =
                launch(Dispatchers.Default) {
                    repository
                        .getMessagesFromPaged(contact, showFiltered = false, getNode = ::testNode)
                        .cachedIn(cachingScope)
                        .collectLatest { filteredPresenter.collectFrom(it) }
                }
            try {
                awaitRowTokens(filteredPresenter) { texts(filteredPresenter) == listOf("visible") }
                assertEquals(
                    listOf(db.source),
                    tokens(filteredPresenter),
                    "the settings-driven path stamps its rows with the same database's token",
                )
            } finally {
                filteredCollector.cancel()
            }
        } finally {
            cachingJob.cancel()
        }
    }

    @Test
    fun `a delete scoped to a stale token is refused and no rows are deleted`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            val staleToken = dbA.source

            dbProvider.switchTo(dbB)
            // A different radio's database can hold its own row under the same uuid.
            repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)

            repository.deleteMessages(listOf(1L), staleToken)

            assertEquals(listOf("device A"), messagesOf(dbA, contact), "the old rows must survive the handoff")
            assertEquals(listOf("device B"), messagesOf(dbB, contact), "a stale token must not delete anything")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a delete scoped to the supplying token deletes only that database's rows`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)

            repository.deleteMessages(listOf(1L), dbB.source)

            assertEquals(emptyList(), messagesOf(dbB, contact), "the supplying database deletes its row")
            assertEquals(listOf("device A"), messagesOf(dbA, contact), "the previous database keeps its rows")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a delete without a token is refused`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)

        repository.deleteMessages(listOf(1L), null)

        assertEquals(listOf("device B"), messagesOf(db, contact))
    }

    @Test
    fun `a delete is verified against the database the write is admitted to even after a silent switch`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val writeTargets = mutableListOf<MeshtasticDatabase>()
            val trackingProvider =
                object : DatabaseProvider by dbProvider {
                    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? =
                        dbProvider.withDb { database ->
                            writeTargets += database
                            block(database)
                        }
                }
            val trackingRepository =
                PacketRepositoryImpl(
                    trackingProvider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            try {
                val rowA = trackingRepository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
                val rowToken = dbA.source
                writeTargets.clear()

                // The write target moves without currentDb publishing it: the pager still presents A, but withDb
                // reaches B, so only the in-write token check can keep A's rows safe.
                dbProvider.switchReadTargetTo(dbB)
                val rowB = trackingRepository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)
                assertEquals(rowA.uuid, rowB.uuid, "both databases hold the same colliding uuid")
                assertEquals(listOf(dbB), writeTargets, "the colliding row is seeded through B's write admission")
                writeTargets.clear()

                trackingRepository.deleteMessages(listOf(rowB.uuid), rowToken)

                assertEquals(dbA, dbProvider.currentDb.value, "the published database is still A")
                assertEquals(listOf(dbB), writeTargets, "the stale delete still enters write admission on B")
                assertEquals(listOf("device A"), messagesOf(dbA, contact), "A's rows survive an unadmitted target")
                assertEquals(listOf("device B"), messagesOf(dbB, contact), "B's colliding row survives a stale token")
            } finally {
                dbProvider.switchReadTargetTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a read acknowledgment is verified against the database the write is admitted to even after a silent switch`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val rowA =
                    repository.savePacket(
                        0,
                        contact,
                        textPacket(id = 1, text = "device A"),
                        1L,
                        read = false,
                    )
                val staleToken = dbA.source
                dbProvider.switchReadTargetTo(dbB)
                val rowB =
                    repository.savePacket(
                        0,
                        contact,
                        textPacket(id = 1, text = "device B"),
                        2_000L,
                        read = false,
                    )
                assertFalse(dbA.packetDao().getPacketByUuid(rowA.uuid)?.read ?: false, "seed A's row unread")
                assertFalse(dbB.packetDao().getPacketByUuid(rowB.uuid)?.read ?: false, "seed B's row unread")

                assertFalse(
                    repository.markConversationRead(
                        contact,
                        messageUuid = rowB.uuid,
                        lastReadTimestamp = 3_000L,
                        source = staleToken,
                    ),
                    "a stale token must be ignored even when write admission reaches the replacement database",
                )
                assertFalse(
                    dbB.packetDao().getPacketByUuid(rowB.uuid)?.read ?: false,
                    "B's colliding row stays unread",
                )
                assertFalse(
                    dbA.packetDao().getPacketByUuid(rowA.uuid)?.read ?: false,
                    "A's unread row survives the refused acknowledgment",
                )
                assertNull(dbA.packetDao().getContactSettings(contact), "A's watermark is untouched")
                assertNull(dbB.packetDao().getContactSettings(contact), "B's watermark is untouched")
                assertEquals(listOf("device A"), messagesOf(dbA, contact), "A's rows survive an unadmitted target")
            } finally {
                dbProvider.switchReadTargetTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a translation write scoped to a stale token is refused and no colliding row is translated`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val rowA = repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
                val staleToken = dbA.source

                dbProvider.switchTo(dbB)
                val rowB = repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)
                assertEquals(rowA.uuid, rowB.uuid, "both databases hold the same colliding uuid")

                repository.setMessageTranslation(rowB.uuid, "stale translation", staleToken)

                assertEquals(
                    null,
                    dbB.packetDao().getPacketByUuid(rowB.uuid)?.translatedText,
                    "a stale token must not translate the replacement row that reused the uuid",
                )

                repository.setMessageTranslation(rowB.uuid, "admitted translation", dbB.source)
                assertEquals("admitted translation", dbB.packetDao().getPacketByUuid(rowB.uuid)?.translatedText)
                assertEquals(null, dbA.packetDao().getPacketByUuid(rowA.uuid)?.translatedText, "only B's row moved")
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a translation write without a token is refused`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        val row = repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)

        repository.setMessageTranslation(row.uuid, "translated", null)

        assertEquals(null, db.packetDao().getPacketByUuid(row.uuid)?.translatedText)
    }

    @Test
    fun `a show-translated toggle scoped to a stale token is refused`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val rowA = repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            val staleToken = dbA.source

            dbProvider.switchTo(dbB)
            val rowB = repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)

            repository.setShowTranslated(rowB.uuid, true, staleToken)

            assertFalse(
                dbB.packetDao().getPacketByUuid(rowB.uuid)?.showTranslated ?: false,
                "a stale token must not toggle the replacement row",
            )

            repository.setShowTranslated(rowB.uuid, true, dbB.source)
            assertTrue(dbB.packetDao().getPacketByUuid(rowB.uuid)?.showTranslated ?: false)
            assertFalse(dbA.packetDao().getPacketByUuid(rowA.uuid)?.showTranslated ?: false, "only B's row moved")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a resend scoped to a stale token requeues nothing and runs no side effect`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            val staleToken = dbA.source

            dbProvider.switchTo(dbB)
            val failed = textPacket(id = 1, text = "device B").copy(status = MessageStatus.ERROR)
            val rowB = repository.savePacket(0, contact, failed, 2_000L)
            val before = assertNotNull(dbB.packetDao().getPacketByUuid(rowB.uuid))

            assertNull(
                repository.resendMessage(rowB.uuid, packetId = 2, source = staleToken),
                "a stale token must not requeue the replacement row that reused the uuid",
            )
            assertEquals(before, dbB.packetDao().getPacketByUuid(rowB.uuid), "B's row keeps its failed status")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a resend without a token is refused`() = runTest(testDispatcher) {
        val failed = textPacket(id = 1, text = "original").copy(status = MessageStatus.ERROR)
        val original = repository.savePacket(0, "0^all", failed, 1_000L)
        val before = assertNotNull(dbProvider.currentDb.value.packetDao().getPacketByUuid(original.uuid))

        assertNull(repository.resendMessage(original.uuid, packetId = 2, source = null))

        assertEquals(before, dbProvider.currentDb.value.packetDao().getPacketByUuid(original.uuid))
    }

    @Test
    fun `a resend scoped to the supplying token requeues that database's row`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            dbProvider.switchTo(dbB)
            val failed = textPacket(id = 1, text = "device B").copy(status = MessageStatus.ERROR)
            val rowB = repository.savePacket(0, contact, failed, 2_000L)

            val origin = assertNotNull(repository.resendMessage(rowB.uuid, packetId = 2, source = dbB.source))

            assertEquals(rowB, origin.id)
            assertEquals(DatabaseOwner(dbB.storageIdentity).opaqueToken(), origin.ownerToken)
            val row = assertNotNull(dbB.packetDao().getPacketByUuid(rowB.uuid))
            assertEquals(MessageStatus.QUEUED, row.data.status)
            assertEquals("device B", row.data.text, "the requeue resends its own database's text")
            assertEquals(
                MessageStatus.RECEIVED,
                dbA.packetDao().getPacketByUuid(1L)?.data?.status,
                "the previous database's colliding row is untouched",
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `search rows carry the token of the database they were mapped from`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            // The FTS search joins on this node's own row, so each searched database must know its node number.
            seedMyNode(dbA)
            repository.savePacket(0, contact, textPacket(id = 1, text = "needle from A"), 1L)

            assertEquals(
                listOf(dbA.source),
                repository.searchMessages("needle", contact, ::testNode).first().map { it.source },
                "rows mapped from A carry A's token",
            )

            dbProvider.switchTo(dbB)
            seedMyNode(dbB)
            repository.savePacket(0, contact, textPacket(id = 1, text = "needle from B"), 2L)

            val rows = repository.searchMessages("needle", contact, ::testNode).first()
            assertEquals(
                listOf("needle from B"),
                rows.map { it.text },
                "the search re-queries the published database",
            )
            assertEquals(
                listOf(dbB.source),
                rows.map { it.source },
                "rows mapped from B carry B's token, so a captured result cannot navigate a colliding row",
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `the unread count is gated by the acknowledged database token`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "unread A one"), 1L, read = false)
            repository.savePacket(0, contact, textPacket(id = 2, text = "unread A two"), 2L, read = false)
            assertEquals(2, repository.getUnreadCount(contact, dbA.source), "A's token reads A's unread rows")
            assertNull(repository.getUnreadCount(contact, dbB.source), "B's token reads nothing while A is current")
            assertNull(repository.getUnreadCount(contact, null), "a null token reads nothing on A")
            assertEquals(2, dbA.packetDao().getUnreadCount(contact), "the gated reads leave A's rows unchanged")

            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 3, text = "unread B one"), 3L, read = false)
            repository.savePacket(0, contact, textPacket(id = 4, text = "unread B two"), 4L, read = false)
            repository.savePacket(0, contact, textPacket(id = 5, text = "unread B three"), 5L, read = false)

            assertNull(
                repository.getUnreadCount(contact, dbA.source),
                "A's superseded token reads nothing from the replacement database",
            )
            assertNull(repository.getUnreadCount(contact, null), "a null token reads nothing on B")
            assertEquals(3, repository.getUnreadCount(contact, dbB.source), "B's token reads B's unread rows")
            assertEquals(2, dbA.packetDao().getUnreadCount(contact), "A's unread rows are unchanged")
            assertEquals(3, dbB.packetDao().getUnreadCount(contact), "B's unread rows are unchanged")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a read acknowledgment scoped to a stale token is refused and marks nothing read`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            val staleToken = dbA.source

            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 2_000L, read = false)
            assertFalse(dbB.packetDao().getPacketByUuid(1L)?.read ?: false, "seed B's row unread")

            assertFalse(
                repository.markConversationRead(
                    contact,
                    messageUuid = 1L,
                    lastReadTimestamp = 3_000L,
                    source = staleToken,
                ),
                "a stale token admits nothing",
            )
            assertFalse(dbB.packetDao().getPacketByUuid(1L)?.read ?: false, "B's row stays unread")
            assertNull(dbB.packetDao().getContactSettings(contact), "B's watermark is untouched")

            assertTrue(
                repository.markConversationRead(
                    contact,
                    messageUuid = 1L,
                    lastReadTimestamp = 3_000L,
                    source = dbB.source,
                ),
            )
            assertTrue(dbB.packetDao().getPacketByUuid(1L)?.read ?: false, "the admitted token marks B's row read")
            assertEquals(
                3_000L,
                dbB.packetDao().getContactSettings(contact)?.lastReadMessageTimestamp,
                "the admitted token lands the watermark",
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `the first unread anchor names its supplying database across a switch`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        val rowA = repository.savePacket(0, contact, textPacket(id = 1, text = "unread in A"), 10L, read = false)
        dbProvider.switchTo(dbB)
        repository.savePacket(0, contact, textPacket(id = 2, text = "later unread in B"), 30L, read = false)
        val rowB =
            repository.savePacket(0, contact, textPacket(id = 3, text = "first unread in B"), 20L, read = false)
        dbProvider.switchTo(dbA)
        assertEquals(1, dbA.packetDao().getUnreadCount(contact), "A is preseeded with one unread row")
        assertEquals(2, dbB.packetDao().getUnreadCount(contact), "B is preseeded with two unread rows")
        assertNotEquals(rowA.uuid, rowB.uuid, "the preseeded databases have distinct first unread uuids")

        val emitted = kotlinx.coroutines.channels.Channel<Pair<DatabaseSource, Long?>>(capacity = 8)
        val collector =
            launch(Dispatchers.Default) {
                repository.getFirstUnreadMessageAnchor(contact).collect { anchor ->
                    emitted.send(anchor.source to anchor.uuid)
                }
            }
        val emittedAnchors = mutableListOf<Pair<DatabaseSource, Long?>>()
        try {
            emittedAnchors +=
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { emitted.receive() }
                }
            assertEquals(
                dbA.source to rowA.uuid,
                emittedAnchors.last(),
                "the first observation anchors A's first unread row with A's token",
            )

            dbProvider.switchTo(dbB)
            emittedAnchors +=
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { emitted.receive() }
                }
            assertEquals(
                dbB.source to rowB.uuid,
                emittedAnchors.last(),
                "B's already-seeded first unread row carries B's token",
            )

            val earlierB =
                repository.savePacket(
                    0,
                    contact,
                    textPacket(id = 4, text = "earlier unread in B"),
                    5L,
                    read = false,
                )
            emittedAnchors +=
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { emitted.receive() }
                }
            assertEquals(
                dbB.source to earlierB.uuid,
                emittedAnchors.last(),
                "an earlier B row updates the anchor under B's token",
            )
            assertEquals(
                listOf<Pair<DatabaseSource, Long?>>(
                    dbA.source to rowA.uuid,
                    dbB.source to rowB.uuid,
                    dbB.source to earlierB.uuid,
                ),
                emittedAnchors,
                "the anchor flow emits each supplying database's token with no stale tag after the handoff",
            )
            assertNotEquals(dbA.source, dbB.source)
        } finally {
            collector.cancel()
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a read acknowledgment without a token is refused`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L, read = false)

        assertFalse(
            repository.markConversationRead(contact, messageUuid = 1L, lastReadTimestamp = 2_000L, source = null),
        )

        assertFalse(db.packetDao().getPacketByUuid(1L)?.read ?: false)
        assertNull(db.packetDao().getContactSettings(contact))
    }

    @Test
    fun `a read acknowledgment skips both writes when the admitted watermark already covers the timestamp`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val db = dbProvider.currentDb.value
            repository.savePacket(0, contact, textPacket(id = 1, text = "device A"), 1L)
            repository.savePacket(0, contact, textPacket(id = 2, text = "older unread"), 500L, read = false)
            db.packetDao().updateLastReadMessage(contact, messageUuid = 1L, lastReadTimestamp = 2_000L)

            assertFalse(
                repository.markConversationRead(
                    contact,
                    messageUuid = 1L,
                    lastReadTimestamp = 1_000L,
                    source = db.source,
                ),
                "true is reserved for an advancing acknowledgment; the covered timestamp applies nothing",
            )
            assertFalse(
                db.packetDao().getPacketByUuid(2L)?.read ?: false,
                "an out-of-order acknowledgment must not mark older rows read",
            )
        }

    @Test
    fun `a local reaction insert scoped to a stale or missing token persists nothing on the replacement database`() =
        runTest(testDispatcher) {
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val staleToken = dbA.source
                dbProvider.switchTo(dbB)

                repository.insertLocalReaction(ourReaction(), myNodeNum = 0, source = staleToken)
                repository.insertLocalReaction(ourReaction(), myNodeNum = 0, source = null)
                assertTrue(
                    repository.findReactionsWithId(LOCAL_REACTION_PACKET_ID).isEmpty(),
                    "a stale or missing token inserts nothing on the replacement database",
                )

                repository.insertLocalReaction(ourReaction(), myNodeNum = 0, source = repository.activeSource())
                assertEquals(
                    1,
                    repository.findReactionsWithId(LOCAL_REACTION_PACKET_ID).size,
                    "the admitted token persists our own reaction",
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `activeSource is the token writes are admitted against and moves on a switch`() = runTest(testDispatcher) {
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            assertEquals(dbA.source, repository.activeSource())

            dbProvider.switchTo(dbB)
            assertEquals(dbB.source, repository.activeSource())
            assertNotEquals(dbA.source, repository.activeSource(), "a token captured before a switch is stale")
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `filtered rows carry the token of their supplying database across databases sharing a uuid`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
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
                repository.savePacket(0, contact, textPacket(id = 1, text = "filtered A"), 1L, filtered = true)
                awaitRowTokens(presenter) { it == listOf(dbA.source) }

                dbProvider.switchTo(dbB)
                repository.savePacket(0, contact, textPacket(id = 1, text = "device B"), 1L)
                // Same uuid under the show-filtered path: B's generation stamps B's own token, so A's filtered row
                // identity cannot name B's row.
                awaitRowTokens(presenter) { it == listOf(dbB.source) }
                assertEquals(listOf("device B"), texts(presenter))
            } finally {
                collector.cancel()
                cachingJob.cancel()
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `nonpaged message rows carry their supplying database's token`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.savePacket(0, contact, textPacket(id = 1, text = "from A"), 1L)
            assertEquals(
                listOf(dbA.source),
                repository.getMessagesFrom(contact, getNode = ::testNode).first().map { it.source },
                "rows stamp the database that supplied them, not the acting one",
            )

            dbProvider.switchTo(dbB)
            repository.savePacket(0, contact, textPacket(id = 1, text = "from B"), 2_000L)
            assertEquals(
                listOf(dbB.source),
                repository.getMessagesFrom(contact, getNode = ::testNode).first().map { it.source },
                "a later generation stamps its own database",
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `queued claims and rollbacks stay in their owning storage across a database switch`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val rowA = repository.savePacket(0, contact, queuedPacket(id = 1, text = "queued in A"), 1L)
                val claimed = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA))
                assertEquals(dbA.source, claimed.source)
                assertEquals(dbA.storageIdentity, claimed.owner.storageIdentity)
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    repository.rollbackEnroutePacket(claimed, refusedBeforeSend = true),
                    "the owning generation rolls its row back",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )

                dbProvider.switchTo(dbB)
                seedRow(
                    db = dbB,
                    contact = contact,
                    uuid = rowA.uuid,
                    text = "enroute in B",
                    status = MessageStatus.ENROUTE,
                    packetId = 1,
                    receivedTime = 2_000L,
                )
                assertIs<QueuedClaim.Unavailable>(
                    repository.claimQueuedPacket(rowA),
                    "a stale generation's claim consumes nothing in B",
                )
                assertIs<QueuedClaim.Unavailable>(
                    repository.claimQueuedPacketByPacketIdIfUnique(1),
                    "a stale generation's legacy claim consumes nothing in B",
                )
                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claimed, refusedBeforeSend = true),
                    "a stale generation's rollback clears nothing in B",
                )
                assertEquals(
                    2_000L,
                    dbB.packetDao().getPacketByPersistedId(0, rowA.uuid)?.received_time,
                    "B's row is untouched",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                    "B's row keeps its ENROUTE status",
                )

                dbProvider.switchTo(dbA)
                val reclaimed = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA))
                assertEquals(dbA.source, reclaimed.source)
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    repository.rollbackEnroutePacket(reclaimed, refusedBeforeSend = true),
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a delayed save registration from A cannot overwrite the current B owner`() = runTest(testDispatcher) {
        val contact = "0^all"
        val driver = PausingPacketInsertDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver()))
        val dbA = getInMemoryDatabaseBuilder().setDriver(driver).build()
        val dbB = getInMemoryDatabaseBuilder().build()
        val setupDb = dbProvider.currentDb.value
        dbProvider.switchTo(dbA)
        setupDb.close()
        val delayedRepository =
            PacketRepositoryImpl(
                dbProvider,
                CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
            )
        try {
            driver.arm()
            val saveA = async { delayedRepository.savePacket(0, contact, queuedPacket(1, "queued in A"), 1L) }
            val rowA =
                try {
                    assertTrue(
                        driver.insertReached.await(5, java.util.concurrent.TimeUnit.SECONDS),
                        "A's save must pause inside its packet insert before owner registration",
                    )
                    assertFalse(saveA.isCompleted, "A's save callback is still blocked before registration")
                    dbProvider.switchTo(dbB)
                    val rowB = delayedRepository.savePacket(0, contact, queuedPacket(1, "queued in B"), 2L)
                    val claimB = assertIs<QueuedClaim.Claimed>(delayedRepository.claimQueuedPacket(rowB))
                    assertEquals(dbB.source, claimB.source)
                    assertEquals("queued in B", claimB.packet.text, "B's registration owns the colliding id")
                    assertFalse(saveA.isCompleted, "A's registration has not resumed while B is current")

                    driver.releaseGate()
                    val savedA = saveA.await()
                    assertEquals(rowB, savedA, "both databases hold a colliding row identity")
                    assertEquals(
                        MessageStatus.ENROUTE,
                        dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status,
                        "B's claimed row survives A's late save completion",
                    )
                    assertIs<QueuedClaim.AlreadyHandled>(
                        delayedRepository.claimQueuedPacket(rowB),
                        "B's claim stays bound to B after A's stale registration is dropped",
                    )
                    savedA
                } finally {
                    driver.releaseGate()
                    if (!saveA.isCompleted) {
                        withContext(Dispatchers.Default) { withTimeout(5_000L) { saveA.join() } }
                    }
                }
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                "A's inserted row stays queued while B's owner was current",
            )
            dbProvider.switchTo(dbA)
            assertIs<QueuedClaim.PendingRegistration>(
                delayedRepository.claimQueuedPacket(rowA),
                "A's dropped registration left its row pending instead of claiming B's owner",
            )
            assertEquals(listOf(rowA), delayedRepository.getQueuedPackets().map { it.id })
            val claimA = assertIs<QueuedClaim.Claimed>(delayedRepository.claimQueuedPacket(rowA))
            assertEquals(dbA.source, claimA.source)
            assertEquals("queued in A", claimA.packet.text)
        } finally {
            driver.releaseGate()
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a late initial queued registration preserves an enumerated active claim`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueLateInitialSave-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver = TransactionCommitGateDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver()))
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var save: Deferred<PersistedQueuedPacket?>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val queuedRepository =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                )
            val source = oldDb.source
            val clear = DraftClear("queued in old pool")
            driver.arm()
            save =
                async(Dispatchers.IO) {
                    queuedRepository.saveQueuedPacketAdmitted(
                        myNodeNum = 0,
                        contactKey = contact,
                        packet = queuedPacket(1, "queued in old pool"),
                        receivedTime = 1L,
                        source = source,
                        clearDraftMatching = clear,
                    )
                }
            assertTrue(
                driver.commitReached.await(5, TimeUnit.SECONDS),
                "the admitted save must commit before pausing ahead of ownership registration",
            )
            assertFalse(save.isCompleted, "the save callback is paused after commit before registration")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val enumerated =
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { queuedRepository.getQueuedPackets() }
                }
            val queued = assertNotNull(enumerated.singleOrNull(), "enumeration reads the committed queued row")
            val claim =
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.claimQueuedPacket(queued.id, queued.ownerToken)
                        }
                    },
                )
            assertEquals(replacementDb.source, claim.source)
            assertEquals(
                MessageStatus.ENROUTE,
                replacementDb.packetDao().getPacketByPersistedId(0, queued.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(oldDb)
            driver.releaseGate()
            val saved =
                assertNotNull(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) { save.await() }
                    },
                )
            assertEquals(queued.id, saved.id)
            assertTrue(clear.saveCommitted, "the committed admitted save records its positive result")
            assertNull(driver.failure.get(), "the commit gate must be released without timing out")

            dbProvider.switchTo(replacementDb)
            assertEquals(
                claim.attemptToken,
                queuedRepository.getActiveAttemptToken(queued.id),
                "the enumerated claim survives the late initial registration",
            )
            assertTrue(queuedRepository.isCurrentQueuedClaim(claim))
            assertEquals(1, queuedRepository.withCurrentQueuedClaim(claim) { 1 })
            assertEquals(
                MessageStatus.ENROUTE,
                replacementDb.packetDao().getPacketByPersistedId(0, queued.id.uuid)?.data?.status,
                "the claimed durable row stays ENROUTE",
            )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                queuedRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                "the preserved claim still rolls its row back",
            )
            assertEquals(
                MessageStatus.QUEUED,
                replacementDb.packetDao().getPacketByPersistedId(0, queued.id.uuid)?.data?.status,
            )
            assertEquals(
                listOf(queued.id),
                queuedRepository.getQueuedPackets().map { it.id },
                "one durable queued row remains with no duplicate",
            )
            assertEquals(1, replacementDb.packetDao().findPacketsWithId(1).size, "one durable row remains")
            val reclaimed =
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.claimQueuedPacket(queued.id, queued.ownerToken)
                        }
                    },
                )
            assertEquals(replacementDb.source, reclaimed.source)
            assertEquals(
                MessageStatus.ENROUTE,
                replacementDb.packetDao().getPacketByPersistedId(0, queued.id.uuid)?.data?.status,
            )
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { save?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a committed claim accepts a status retirement that removes its registration before acceptance`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueClaimRetiredBeforeAccept-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            val driver = TransactionCommitGateDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver()))
            var oldHandle: MeshtasticDatabase? = null
            var replacementHandle: MeshtasticDatabase? = null
            var claimUpdate: Deferred<QueuedClaim>? = null
            try {
                val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
                dbProvider.switchTo(oldDb)
                val queuedRepository =
                    PacketRepositoryImpl(
                        dbProvider,
                        CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                    )
                val saved = queuedRepository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in old pool"), 1L)
                driver.arm()
                claimUpdate = async(Dispatchers.IO) { queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken) }
                assertTrue(
                    driver.commitReached.await(5, TimeUnit.SECONDS),
                    "the claim must commit its DAO transition before pausing ahead of acceptance",
                )
                assertFalse(claimUpdate.isCompleted, "the claim is paused after its DAO commit before acceptance")

                val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
                assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
                dbProvider.switchTo(replacementDb)
                assertTrue(
                    queuedRepository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "the queued binding holds the recovery wait while the claim is paused",
                )
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) {
                        queuedRepository.updateMessageStatus(saved.id, MessageStatus.ENROUTE)
                    }
                }
                assertFalse(
                    queuedRepository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "the status write retirement removed the queued registration before acceptance",
                )

                driver.releaseGate()
                val accepted =
                    assertIs<QueuedClaim.Claimed>(
                        withContext(Dispatchers.Default) { withTimeout(5_000L) { claimUpdate.await() } },
                    )
                assertNull(driver.failure.get(), "the commit gate must be released without timing out")
                assertEquals(saved.id, accepted.id)
                assertEquals(
                    MessageStatus.ENROUTE,
                    replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals(
                    accepted.attemptToken,
                    queuedRepository.getActiveAttemptToken(saved.id),
                    "the accepted claim is the row's active attempt",
                )
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    queuedRepository.rollbackEnroutePacket(accepted, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
            } finally {
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { claimUpdate?.join() } }
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                oldHandle?.close()
                replacementHandle?.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `an unregistered legacy claim waits for registration before claiming its queued sibling`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val db = dbProvider.currentDb.value
            val queuedSibling =
                seedRow(
                    db,
                    contact,
                    uuid = 2L,
                    text = "queued sibling",
                    status = MessageStatus.QUEUED,
                    packetId = 1,
                    receivedTime = 2L,
                )
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued owner"), 1L)
            assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            assertEquals(MessageStatus.ENROUTE, db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status)
            // The owner claim retires its binding and leaves the unregistered sibling's mesh ownership in place.
            repository.deleteMessages(listOf(saved.id.uuid), db.source)
            assertEquals(1, db.packetDao().findPacketsWithId(1).size, "the queued sibling is the unique packet id")

            assertIs<QueuedClaim.PendingRegistration>(
                repository.claimQueuedPacketByPacketIdIfUnique(1),
                "a stale mesh-only owner cannot claim an unregistered row",
            )
            assertNull(repository.getActiveAttemptToken(queuedSibling))
            assertEquals(
                MessageStatus.QUEUED,
                db.packetDao().getPacketByPersistedId(0, queuedSibling.uuid)?.data?.status,
                "the unregistered claim must not leave the row ENROUTE",
            )

            val queued = repository.getQueuedPackets().single()
            assertEquals(queuedSibling, queued.id)
            val legacyClaim =
                assertIs<QueuedClaim.Claimed>(
                    repository.claimQueuedPacketByPacketIdIfUnique(1, queued.ownerToken),
                )
            assertEquals(queuedSibling, legacyClaim.id)
            assertEquals(
                MessageStatus.ENROUTE,
                db.packetDao().getPacketByPersistedId(0, queuedSibling.uuid)?.data?.status,
            )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(legacyClaim, refusedBeforeSend = true),
            )
            assertEquals(listOf(queuedSibling), repository.getQueuedPackets().map { it.id })
            assertEquals(1, db.packetDao().findPacketsWithId(1).size, "no duplicate row is created")
            assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacketByPacketIdIfUnique(1, queued.ownerToken))
        }

    @Test
    fun `a stale registered claim is rejected before claiming the requeued row`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueStaleRegisteredClaim-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val claimDispatcher = MarkedDispatcher(Dispatchers.IO, OldClaimMarker.Key)
        val driver =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "BEGIN IMMEDIATE" in sql },
                shouldPause = { claimDispatcher.isMarked },
            )
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var oldClaim: Deferred<QueuedClaim>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver, claimDispatcher).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val queuedRepository =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                )
            val saved = queuedRepository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in old pool"), 1L)
            val initialClaim =
                assertIs<QueuedClaim.Claimed>(queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken))
            assertEquals(
                QueuedSettlementOutcome.Applied,
                queuedRepository.rollbackEnroutePacket(initialClaim, refusedBeforeSend = true),
            )
            driver.arm()
            oldClaim =
                async(Dispatchers.IO + OldClaimMarker()) {
                    queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken)
                }
            assertTrue(
                driver.reached.await(5, TimeUnit.SECONDS),
                "the old claim captures its registration before its DAO transaction starts",
            )
            assertFalse(oldClaim.isCompleted, "the old claim is paused before its BEGIN IMMEDIATE transaction")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val resend =
                assertNotNull(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.resendMessage(
                                saved.id.uuid,
                                packetId = 2,
                                source = replacementDb.source,
                            )
                        }
                    },
                    "the replacement pool requeues the unclaimed row",
                )
            assertEquals(saved.id, resend.id)
            assertEquals(
                2,
                replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.packetId,
                "the resend registered a fresh packet id",
            )

            dbProvider.switchTo(oldDb)
            driver.releaseGate()
            val outcome = withContext(Dispatchers.Default) { withTimeout(5_000L) { oldClaim.await() } }
            assertEquals(QueuedClaim.Unavailable, outcome, "the stale registration is rejected at claim admission")

            dbProvider.switchTo(replacementDb)
            val queued = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.QUEUED, queued.data.status, "the stale claim must not commit ENROUTE")
            assertEquals(2, queued.packetId, "the fresh resend packet id survives")
            assertNull(
                queuedRepository.getActiveAttemptToken(saved.id),
                "the stale claim installed no active attempt",
            )
            val replacement =
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.claimQueuedPacket(saved.id, resend.ownerToken)
                        }
                    },
                )
            assertEquals(replacementDb.source, replacement.source)
            assertEquals(2, replacement.packet.id)
            assertEquals(
                QueuedSettlementOutcome.Applied,
                queuedRepository.rollbackEnroutePacket(replacement, refusedBeforeSend = true),
            )
            assertEquals(listOf(saved.id), queuedRepository.getQueuedPackets().map { it.id })
            assertEquals(1, replacementDb.packetDao().findPacketsWithId(2).size, "no duplicate row is created")
            assertIs<QueuedClaim.Claimed>(queuedRepository.claimQueuedPacket(saved.id, resend.ownerToken))
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { oldClaim?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a stale pending recovery claim is rejected before claiming the requeued row`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueStalePendingClaim-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "BEGIN IMMEDIATE" in sql },
            )
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var otherHandle: MeshtasticDatabase? = null
        var oldPendingClaim: Deferred<QueuedClaim>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val queuedRepository =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                )
            val saved = queuedRepository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in old pool"), 1L)
            val claim =
                assertIs<QueuedClaim.Claimed>(queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken))
            val otherDb = getInMemoryDatabaseBuilder().build().also { otherHandle = it }
            dbProvider.switchTo(otherDb)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                queuedRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                "the refusal waits for its owning storage",
            )
            dbProvider.switchTo(oldDb)

            driver.arm()
            oldPendingClaim =
                async(Dispatchers.IO) { queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken) }
            assertTrue(
                driver.reached.await(5, TimeUnit.SECONDS),
                "the old pending claim captures its registration before its DAO transaction starts",
            )
            assertFalse(oldPendingClaim.isCompleted, "the old pending claim is paused before BEGIN IMMEDIATE")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val recovered =
                withContext(Dispatchers.Default) {
                    withTimeout(5_000L) { queuedRepository.getQueuedPackets() }
                }
            assertEquals(listOf(saved.id), recovered.map { it.id }, "the replacement pool recovers the queued row")
            val recoveredToken = recovered.single().ownerToken
            assertEquals(
                MessageStatus.QUEUED,
                replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(oldDb)
            driver.releaseGate()
            val outcome = withContext(Dispatchers.Default) { withTimeout(5_000L) { oldPendingClaim.await() } }
            assertEquals(QueuedClaim.Deferred, outcome, "the stale pending claim defers without committing ENROUTE")

            dbProvider.switchTo(replacementDb)
            val row = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.QUEUED, row.data.status, "the stale pending claim must not commit ENROUTE")
            assertEquals(1, row.packetId)
            assertNull(queuedRepository.getActiveAttemptToken(saved.id))
            val replacement =
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.claimQueuedPacket(saved.id, recoveredToken)
                        }
                    },
                )
            assertEquals(replacementDb.source, replacement.source)
            assertEquals(
                QueuedSettlementOutcome.Applied,
                queuedRepository.rollbackEnroutePacket(replacement, refusedBeforeSend = true),
            )
            assertEquals(listOf(saved.id), queuedRepository.getQueuedPackets().map { it.id })
            assertEquals(1, replacementDb.packetDao().findPacketsWithId(1).size, "no duplicate row is created")
            assertIs<QueuedClaim.Claimed>(queuedRepository.claimQueuedPacket(saved.id, recoveredToken))
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { oldPendingClaim?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            otherHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a stale queued enumeration from A cannot overwrite the current B owner`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val rowA = repository.savePacket(0, contact, queuedPacket(1, "queued in A"), 1L)
            dbProvider.switchTo(dbB)
            val rowB = repository.savePacket(0, contact, queuedPacket(1, "queued in B"), 2L)
            assertEquals(rowB, rowA, "both databases hold a colliding row identity")

            // A read admitted to A finishes while B is still the published current database.
            dbProvider.switchReadTargetTo(dbA)
            assertEquals(listOf(rowA), repository.getQueuedPackets().map { it.id })
            dbProvider.switchReadTargetTo(dbB)

            val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowB))
            assertEquals(dbB.source, claimB.source)
            assertEquals("queued in B", claimB.packet.text, "B's registration survived A's superseded read")
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a process restart claims a restored queued row only after enumeration registers it`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val db = dbProvider.currentDb.value
            val row = repository.savePacket(0, contact, queuedPacket(7, "restored"), 1L)
            val directRow = seedRow(db, contact, uuid = row.uuid + 1, text = "legacy restored", packetId = 8)
            val restarted =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )

            assertIs<QueuedClaim.PendingRegistration>(restarted.claimQueuedPacket(row))
            assertIs<QueuedClaim.PendingRegistration>(restarted.claimQueuedPacketByPacketIdIfUnique(8))
            assertEquals(MessageStatus.QUEUED, db.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status)
            assertEquals(
                setOf(row, directRow),
                restarted.getQueuedPackets().map { it.id }.toSet(),
                "reconnect enumeration discovers the restored queued rows",
            )

            val claim = assertIs<QueuedClaim.Claimed>(restarted.claimQueuedPacket(row))
            assertEquals(db.source, claim.source)
            assertEquals("restored", claim.packet.text)
            assertEquals(MessageStatus.ENROUTE, db.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status)
            assertIs<QueuedClaim.AlreadyHandled>(restarted.claimQueuedPacket(row))
            val legacyClaim = assertIs<QueuedClaim.Claimed>(restarted.claimQueuedPacketByPacketIdIfUnique(8))
            assertEquals(directRow, legacyClaim.id)
        }

    @Test
    fun `missing foreign and idempotent claim outcomes never consume another database's row`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(PersistedPacketId(0, 999L)))
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacketByPacketIdIfUnique(999))

                val rowA = repository.savePacket(0, contact, queuedPacket(1, "queued in A"), 1L)
                dbProvider.switchTo(dbB)
                val rowB = seedRow(dbB, contact, uuid = rowA.uuid, text = "queued in B", packetId = 1)

                assertIs<QueuedClaim.Unavailable>(
                    repository.claimQueuedPacket(rowB),
                    "A's owner binding rejects B's colliding row",
                )
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacketByPacketIdIfUnique(1))
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status,
                    "the foreign row is not consumed",
                )

                dbProvider.switchTo(dbA)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA))
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(rowA))
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )

                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = false),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )
                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )

                val secondClaim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA))
                repository.updateMessageStatus(rowA, MessageStatus.DELIVERED)
                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(secondClaim, refusedBeforeSend = true),
                )
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(rowA))
                assertEquals(
                    MessageStatus.DELIVERED,
                    dbA.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status,
                    "B's colliding row stayed untouched",
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `concurrent recovery cannot roll back a reclaimed send attempt`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val row = repository.savePacket(0, contact, queuedPacket(1, "unsent"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
            dbProvider.switchTo(dbB)
            seedRow(dbB, contact, uuid = row.uuid, text = "sent in B", status = MessageStatus.ENROUTE, packetId = 1)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            )
            dbProvider.switchTo(dbA)

            val entered = Channel<Unit>(capacity = 2)
            val releaseAdmission = CompletableDeferred<Unit>()
            dbProvider.beforeWithDb = {
                entered.send(Unit)
                releaseAdmission.await()
            }
            val first = async(Dispatchers.Default) { repository.claimQueuedPacket(row) }
            val second = async(Dispatchers.Default) { repository.claimQueuedPacket(row) }
            repeat(2) { entered.receive() }
            releaseAdmission.complete(Unit)
            val outcomes = listOf(first.await(), second.await())

            assertEquals(1, outcomes.count { it is QueuedClaim.Claimed }, "only one caller claims the send")
            assertEquals(
                1,
                outcomes.count { it is QueuedClaim.AlreadyHandled },
                "the second recovery re-reads obligations after the first claim and does not roll it back",
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
            )
            assertTrue(repository.getQueuedPackets().isEmpty())
            val reclaimed = outcomes.filterIsInstance<QueuedClaim.Claimed>().single()
            assertNotEquals(claim.attemptToken, reclaimed.attemptToken)
            assertFalse(repository.isCurrentQueuedClaim(claim))
            assertTrue(repository.isCurrentQueuedClaim(reclaimed))
            assertEquals(reclaimed.attemptToken, repository.getActiveAttemptToken(row))
        } finally {
            dbProvider.beforeWithDb = {}
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `an owner bound claim refuses a colliding row in another storage`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val rowA = repository.savePacket(0, contact, queuedPacket(1, "queued in A"), 1L)
            val ownerA = org.meshtastic.core.repository.DatabaseOwner(dbA.storageIdentity).opaqueToken()
            assertNotEquals(dbA.storageIdentity, ownerA, "work carries an opaque token, never the raw storage name")
            val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowA, ownerA))
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
            )

            dbProvider.switchTo(dbB)
            val rowB = seedRow(dbB, contact, uuid = rowA.uuid, text = "queued in B", packetId = 1)
            assertIs<QueuedClaim.Unavailable>(
                repository.claimQueuedPacket(rowB, ownerA),
                "A's bound job cannot claim B's colliding row",
            )
            assertEquals(MessageStatus.QUEUED, dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status)

            assertEquals(listOf(rowB), repository.getQueuedPackets().map { it.id })
            val ownerB = org.meshtastic.core.repository.DatabaseOwner(dbB.storageIdentity).opaqueToken()
            assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rowB, ownerB))
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a definite refusal requeues once on reopen before timeout enumeration and leaves B untouched`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueRecovery-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            var handleA: MeshtasticDatabase? = openFileBackedDatabase(dir / "a.db")
            var reopenedA: MeshtasticDatabase? = null
            var handleB: MeshtasticDatabase? = null
            try {
                val dbA = assertNotNull(handleA)
                val pathA = (dir / "a.db").toString()
                dbProvider.switchTo(dbA)
                val row = repository.savePacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                assertEquals(pathA, dbA.storageIdentity)
                val sourceA = dbA.source
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
                assertEquals(sourceA, claim.source)
                assertEquals(dbA.storageIdentity, claim.owner.storageIdentity)

                val dbB = openFileBackedDatabase(dir / "b.db").also { handleB = it }
                dbProvider.switchTo(dbB)
                val colliding =
                    seedRow(
                        db = dbB,
                        contact = contact,
                        uuid = row.uuid,
                        text = "sent in B",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                        receivedTime = 2_000L,
                    )
                assertEquals(row, colliding)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "the refused row waits for its own storage",
                )

                // A stale handle over the same backing is not current and must neither apply nor consume the recovery.
                dbProvider.switchReadTargetTo(dbA)
                assertEquals(
                    listOf(row),
                    repository.getEnroutePackets().map { it.id },
                    "the stale handle still reads A's unrecovered ENROUTE row",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "the stale handle did not apply A's recovery while B is current",
                )
                dbProvider.switchReadTargetTo(dbB)

                assertEquals(
                    listOf(colliding),
                    repository.getEnroutePackets().map { it.id },
                    "B's current storage still enumerates its own ENROUTE row",
                )
                assertTrue(repository.getQueuedPackets().isEmpty(), "B has no queued row")
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "B's colliding row is never requeued or consumed",
                )
                assertEquals("sent in B", dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.text)
                assertEquals(2_000L, dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.received_time)

                dbA.close()
                handleA = null
                val replacement = openFileBackedDatabase(dir / "a.db").also { reopenedA = it }
                assertNotEquals(sourceA, replacement.source, "a reopen mints a new handle token")
                assertEquals(
                    pathA,
                    replacement.storageIdentity,
                    "the backing storage keeps one identity across reopens",
                )
                dbProvider.switchTo(replacement)

                assertTrue(
                    repository.getEnroutePackets().isEmpty(),
                    "recovery runs before timeout enumeration, so the unsent row is not an ENROUTE candidate",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacement.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "the refused row was requeued on its own backing storage",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "B's colliding row stayed untouched across A's recovery",
                )
                assertEquals("sent in B", dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.text)

                assertEquals(listOf(row), repository.getQueuedPackets().map { it.id })
                assertEquals(listOf(row), repository.getQueuedPackets().map { it.id })
                val reclaimed = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
                assertEquals(replacement.source, reclaimed.source)
                assertEquals(row, reclaimed.id)
                assertTrue(
                    repository.getQueuedPackets().isEmpty(),
                    "a recovered row is requeued once, never after its next claim",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "B's colliding row is still untouched",
                )
            } finally {
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                reopenedA?.close()
                handleA?.close()
                handleB?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a direct timeout recovers a refused row before it can be marked ERROR`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val row = repository.savePacket(0, contact, queuedPacket(1, "unsent"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
            dbProvider.switchTo(dbB)
            seedRow(
                dbB,
                contact,
                uuid = row.uuid,
                text = "sent in B",
                status = MessageStatus.ENROUTE,
                packetId = 1,
                receivedTime = 2_000L,
            )
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            )

            dbProvider.switchTo(dbA)
            assertFalse(
                repository.timeOutEnroutePacket(row, packetId = 1, routingError = 7, armedSource = dbA.source),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                "a timeout leaves the pending pre-send recovery for its owning path",
            )
            assertTrue(repository.getEnroutePackets().isEmpty())
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                "the refused row is requeued instead of timing out as if sent",
            )
            assertEquals(listOf(row), repository.getQueuedPackets().map { it.id })
            assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                "B's colliding row is untouched",
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `an ambiguous send result is never recorded for requeue across a switch`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val row = repository.savePacket(0, contact, queuedPacket(1, "maybe sent"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row))
            dbProvider.switchTo(dbB)
            assertEquals(
                QueuedSettlementOutcome.Rejected,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = false),
            )
            dbProvider.switchTo(dbA)
            assertTrue(repository.getQueuedPackets().isEmpty(), "an ambiguous send is never requeued")
            assertIs<QueuedClaim.AlreadyHandled>(
                repository.claimQueuedPacket(row),
                "the ambiguous row stays claimed for ACK/timeout settlement",
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `stale enumeration and save bind to their originating storage across a uuid collision`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in A"), 1L)
                dbProvider.switchTo(dbB)
                val savedB = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in B"), 2_000L)
                assertEquals(savedB.id, savedA.id, "both storages hold the same persisted row identity")
                assertNotEquals(savedA.ownerToken, savedB.ownerToken)

                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
                assertEquals("queued in B", dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.text)

                dbProvider.switchReadTargetTo(dbA)
                val enumeratedA = repository.getQueuedPackets().single()
                assertEquals(savedA, enumeratedA)
                dbProvider.switchReadTargetTo(dbB)
                assertIs<QueuedClaim.Unavailable>(
                    repository.claimQueuedPacket(enumeratedA.id, enumeratedA.ownerToken),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )

                dbProvider.switchTo(dbA)
                val registeredA = repository.getQueuedPackets().single()
                assertEquals(savedA, registeredA)
                val claimA =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(registeredA.id, registeredA.ownerToken))
                assertEquals(dbA.source, claimA.source)
                assertEquals("queued in A", claimA.packet.text)
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
                assertEquals("queued in B", dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.text)
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a resend retains its queued owner and row when another database becomes active`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val failed = textPacket(id = 1, text = "failed in A").copy(status = MessageStatus.ERROR)
            val rowA = repository.savePacket(0, contact, failed, 1_000L)
            val origin = assertNotNull(repository.resendMessage(rowA.uuid, packetId = 2, source = dbA.source))

            assertEquals(rowA, origin.id)
            assertEquals(DatabaseOwner(dbA.storageIdentity).opaqueToken(), origin.ownerToken)
            dbProvider.switchTo(dbB)
            val savedB = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in B"), 2_000L)
            assertEquals(rowA, savedB.id)
            assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
            )
            val retainedA = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, rowA.uuid))
            assertEquals(MessageStatus.QUEUED, retainedA.data.status)
            assertEquals(2, retainedA.packetId)
            assertEquals("failed in A", retainedA.data.text)

            dbProvider.switchTo(dbA)
            val recreated =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            val queuedA = recreated.getQueuedPackets().single()
            assertEquals(origin, queuedA)
            assertIs<QueuedClaim.Claimed>(recreated.claimQueuedPacket(queuedA.id, queuedA.ownerToken))
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, rowA.uuid)?.data?.status,
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a resend returns null and requeues nothing when the active database switches before commit`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val provider = SwitchAfterAdmissionProvider(dbProvider, dbB)
            val switchingRepository =
                PacketRepositoryImpl(
                    provider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            try {
                val failedA = textPacket(id = 1, text = "failed in A").copy(status = MessageStatus.ERROR)
                val rowA = switchingRepository.savePacket(0, contact, failedA, 1_000L)
                val beforeA = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, rowA.uuid))
                val failedB = textPacket(id = 2, text = "failed in B").copy(status = MessageStatus.ERROR)
                seedRow(dbB, contact, uuid = rowA.uuid, text = failedB.text.orEmpty(), packetId = 2)
                val beforeB = assertNotNull(dbB.packetDao().getPacketByPersistedId(0, rowA.uuid))
                provider.switchBeforeBlock = true

                assertNull(switchingRepository.resendMessage(rowA.uuid, packetId = 3, source = dbA.source))

                assertEquals(beforeA, dbA.packetDao().getPacketByPersistedId(0, rowA.uuid))
                assertEquals(beforeB, dbB.packetDao().getPacketByPersistedId(0, rowA.uuid))
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `settlement admission returning null retains recovery until the owning storage reopens`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueNullAdmission-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            var handleA: MeshtasticDatabase? = openFileBackedDatabase(dir / "a.db")
            var reopenedA: MeshtasticDatabase? = null
            var handleB: MeshtasticDatabase? = null
            try {
                val dbA = assertNotNull(handleA)
                val provider = AdmissionToggleProvider(dbProvider)
                val nullAdmissionRepository =
                    PacketRepositoryImpl(
                        provider,
                        CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                    )
                dbProvider.switchTo(dbA)
                val rowOne =
                    nullAdmissionRepository.saveQueuedPacket(
                        0,
                        contact,
                        queuedPacket(1, "unsent one in A"),
                        1L,
                    )
                val rowTwo =
                    nullAdmissionRepository.saveQueuedPacket(
                        0,
                        contact,
                        queuedPacket(2, "unsent two in A"),
                        2L,
                    )
                val claimOne =
                    assertIs<QueuedClaim.Claimed>(
                        nullAdmissionRepository.claimQueuedPacket(rowOne.id, rowOne.ownerToken),
                    )
                val claimTwo =
                    assertIs<QueuedClaim.Claimed>(
                        nullAdmissionRepository.claimQueuedPacket(rowTwo.id, rowTwo.ownerToken),
                    )

                val dbB = openFileBackedDatabase(dir / "b.db").also { handleB = it }
                dbProvider.switchTo(dbB)
                seedRow(
                    dbB,
                    contact,
                    uuid = rowOne.id.uuid,
                    text = "sent in B one",
                    status = MessageStatus.ENROUTE,
                    packetId = 1,
                    receivedTime = 3_000L,
                )
                seedRow(
                    dbB,
                    contact,
                    uuid = rowTwo.id.uuid,
                    text = "sent in B two",
                    status = MessageStatus.ENROUTE,
                    packetId = 2,
                    receivedTime = 4_000L,
                )
                provider.admissionUnavailable = true

                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    nullAdmissionRepository.rollbackEnroutePacket(claimOne, refusedBeforeSend = true),
                )
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    nullAdmissionRepository.rollbackEnroutePacket(claimOne, refusedBeforeSend = true),
                )
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    nullAdmissionRepository.rollbackEnroutePacket(claimTwo, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, rowOne.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid)?.data?.status,
                )

                // Supersede the second claim with a newer attempt before the owning storage returns.
                dbA.packetDao().requeueMessage(rowTwo.id.uuid, 9)
                dbA.packetDao().claimQueuedPacket(0, rowTwo.id.uuid)
                assertNotNull(dbA.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid))

                dbA.close()
                handleA = null
                val replacement = openFileBackedDatabase(dir / "a.db").also { reopenedA = it }
                assertEquals(dbA.storageIdentity, replacement.storageIdentity)
                dbProvider.switchTo(replacement)
                provider.admissionUnavailable = false

                assertEquals(
                    listOf(rowOne.id),
                    nullAdmissionRepository.getQueuedPackets().map { it.id },
                    "the refused row is recovered once on its own reopened storage",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacement.packetDao().getPacketByPersistedId(0, rowOne.id.uuid)?.data?.status,
                    "the queued row is claimable, not sent by recovery",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    replacement.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid)?.data?.status,
                )
                assertEquals(
                    9,
                    replacement.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid)?.packetId,
                    "a pending requeue never clobbers a newer attempt",
                )
                assertEquals(
                    listOf(rowOne.id),
                    nullAdmissionRepository.getQueuedPackets().map { it.id },
                    "repeated recovery is idempotent and leaves the superseded attempt untouched",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, rowOne.id.uuid)?.data?.status,
                    "the colliding row in B is untouched",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid)?.data?.status,
                )
                assertEquals("sent in B one", dbB.packetDao().getPacketByPersistedId(0, rowOne.id.uuid)?.data?.text)
                assertEquals("sent in B two", dbB.packetDao().getPacketByPersistedId(0, rowTwo.id.uuid)?.data?.text)
            } finally {
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                reopenedA?.close()
                handleA?.close()
                handleB?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a permanent refusal with unavailable write admission fails only its row when the owner returns`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val provider = AdmissionToggleProvider(dbProvider)
            val nullAdmissionRepository =
                PacketRepositoryImpl(
                    provider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            try {
                val saved =
                    nullAdmissionRepository.saveQueuedPacket(
                        0,
                        contact,
                        queuedPacket(1, "permanently refused in A"),
                        1L,
                    )
                val claim =
                    assertIs<QueuedClaim.Claimed>(
                        nullAdmissionRepository.claimQueuedPacket(saved.id, saved.ownerToken),
                    )
                dbProvider.switchTo(dbB)
                seedRow(
                    dbB,
                    contact,
                    uuid = saved.id.uuid,
                    text = "colliding in B",
                    status = MessageStatus.ENROUTE,
                    packetId = 1,
                    receivedTime = 2_000L,
                )
                provider.admissionUnavailable = true

                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    nullAdmissionRepository.markQueuedPacketFailed(claim),
                )
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    nullAdmissionRepository.markQueuedPacketFailed(claim),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )

                dbProvider.switchTo(dbA)
                provider.admissionUnavailable = false
                assertTrue(nullAdmissionRepository.getEnroutePackets().isEmpty())
                assertEquals(
                    MessageStatus.ERROR,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                    "the permanent refusal is applied once on its owning storage",
                )
                assertTrue(nullAdmissionRepository.getEnroutePackets().isEmpty(), "recovery is idempotent")
                assertIs<QueuedClaim.AlreadyHandled>(nullAdmissionRepository.claimQueuedPacket(saved.id))
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                    "B keeps its colliding row",
                )
                assertEquals("colliding in B", dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.text)
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a resend with unavailable write admission returns null and leaves the row untouched`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val provider = AdmissionToggleProvider(dbProvider)
            val nullAdmissionRepository =
                PacketRepositoryImpl(
                    provider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            try {
                val failed = textPacket(id = 1, text = "original in A").copy(status = MessageStatus.ERROR)
                val row = nullAdmissionRepository.savePacket(0, contact, failed, 1_000L)
                val before = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, row.uuid))

                provider.admissionUnavailable = true
                assertNull(nullAdmissionRepository.resendMessage(row.uuid, packetId = 2, source = dbA.source))

                assertEquals(before, dbA.packetDao().getPacketByPersistedId(0, row.uuid))
                provider.admissionUnavailable = false
                val queued =
                    assertNotNull(nullAdmissionRepository.resendMessage(row.uuid, packetId = 2, source = dbA.source))
                assertEquals(row, queued.id)
                assertEquals(MessageStatus.QUEUED, dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status)
            } finally {
                closeAll(dbProvider, dbA)
            }
        }

    @Test
    fun `a recreated storage incarnation refuses stale owner work and rebinds through enumeration`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueIncarnation-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            var oldHandle: MeshtasticDatabase? = openFileBackedDatabase(file)
            var newHandle: MeshtasticDatabase? = null
            try {
                val oldDb = assertNotNull(oldHandle)
                oldDb.storageIdentity = "$file#incarnation-one"
                dbProvider.switchTo(oldDb)
                val oldSaved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "old storage"), 1L)
                oldDb.close()
                oldHandle = null
                listOf("", "-wal", "-shm", "-journal").forEach { suffix ->
                    FileSystem.SYSTEM.delete(file.parent!! / (file.name + suffix), mustExist = false)
                }

                val replacement = openFileBackedDatabase(file).also { newHandle = it }
                replacement.storageIdentity = "$file#incarnation-two"
                assertNotEquals(oldSaved.ownerToken, DatabaseOwner(replacement.storageIdentity).opaqueToken())
                dbProvider.switchTo(replacement)
                seedRow(
                    replacement,
                    contact,
                    uuid = oldSaved.id.uuid,
                    text = "replacement row",
                    status = MessageStatus.QUEUED,
                    packetId = 1,
                    receivedTime = 2_000L,
                )

                assertIs<QueuedClaim.Unavailable>(
                    repository.claimQueuedPacket(oldSaved.id, oldSaved.ownerToken),
                    "work bound to the deleted storage never claims the recreated row",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacement.packetDao().getPacketByPersistedId(0, oldSaved.id.uuid)?.data?.status,
                )

                val rebound = repository.getQueuedPackets().single()
                assertEquals(oldSaved.id, rebound.id)
                assertNotEquals(oldSaved.ownerToken, rebound.ownerToken)
                val claimed =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(rebound.id, rebound.ownerToken))
                assertEquals(replacement.source, claimed.source)
                assertEquals("replacement row", claimed.packet.text)
            } finally {
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                newHandle?.close()
                oldHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a permanent refusal settles on its owning storage after reopen while another storage keeps its row`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueFailureRecovery-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            var handleA: MeshtasticDatabase? = openFileBackedDatabase(dir / "a.db")
            var reopenedA: MeshtasticDatabase? = null
            var handleB: MeshtasticDatabase? = null
            try {
                val dbA = assertNotNull(handleA)
                dbProvider.switchTo(dbA)
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                val dbB = openFileBackedDatabase(dir / "b.db").also { handleB = it }
                dbProvider.switchTo(dbB)
                val colliding =
                    seedRow(
                        db = dbB,
                        contact = contact,
                        uuid = saved.id.uuid,
                        text = "colliding in B",
                        status = MessageStatus.ENROUTE,
                        packetId = 5,
                        receivedTime = 2_000L,
                    )
                assertEquals(saved.id, colliding)

                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.markQueuedPacketFailed(claim),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )

                dbA.close()
                handleA = null
                val replacement = openFileBackedDatabase(dir / "a.db").also { reopenedA = it }
                dbProvider.switchTo(replacement)

                assertTrue(repository.getEnroutePackets().isEmpty())
                val settled = assertNotNull(replacement.packetDao().getPacketByPersistedId(0, saved.id.uuid))
                assertEquals(MessageStatus.ERROR, settled.data.status)
                assertEquals(1, settled.packetId)
                assertEquals(1L, settled.received_time)
                assertEquals("unsent in A", settled.data.text)
                assertEquals(saved.id.uuid, settled.uuid)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals("colliding in B", dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.text)
                assertEquals(2_000L, dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.received_time)

                assertTrue(repository.getEnroutePackets().isEmpty(), "repeated recovery is idempotent")
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id))
                assertEquals(
                    MessageStatus.ERROR,
                    replacement.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
            } finally {
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                reopenedA?.close()
                handleA?.close()
                handleB?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a pending failure leaves a newer attempt intact when its storage returns`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            dbProvider.switchTo(dbB)
            assertEquals(QueuedSettlementOutcome.Deferred, repository.markQueuedPacketFailed(claim))
            dbProvider.switchTo(dbA)
            dbProvider.beforeWithDb = {
                dbA.packetDao().requeueMessage(saved.id.uuid, 2)
                dbA.packetDao().claimQueuedPacket(saved.id.myNodeNum, saved.id.uuid)
                dbProvider.beforeWithDb = {}
            }

            assertEquals(listOf(saved.id), repository.getEnroutePackets().map { it.id })

            val row = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(2, row.packetId)
            assertEquals(MessageStatus.ENROUTE, row.data.status)
            dbProvider.beforeWithDb = {}
            assertEquals(listOf(saved.id), repository.getEnroutePackets().map { it.id })
            assertEquals(2, dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.packetId)
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )
        } finally {
            dbProvider.beforeWithDb = {}
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a mid recovery switch does not leave a stale rollback over a later claim`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        val provider = SwitchAfterAdmissionProvider(dbProvider, dbB)
        val switchingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        try {
            val savedA = switchingRepository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
            val claimA =
                assertIs<QueuedClaim.Claimed>(switchingRepository.claimQueuedPacket(savedA.id, savedA.ownerToken))
            dbProvider.switchTo(dbB)
            seedRow(
                db = dbB,
                contact = contact,
                uuid = savedA.id.uuid,
                text = "queued in B",
                packetId = 1,
                receivedTime = 2_000L,
            )
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                switchingRepository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
            )
            dbProvider.switchTo(dbA)
            provider.switchBeforeBlock = true

            val first = switchingRepository.claimQueuedPacket(savedA.id, savedA.ownerToken)
            val second = switchingRepository.claimQueuedPacket(savedA.id, savedA.ownerToken)

            assertEquals(listOf(QueuedClaim.Deferred, QueuedClaim.Deferred), listOf(first, second))
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            provider.switchBeforeBlock = false
            dbProvider.switchTo(dbA)
            val queuedA = switchingRepository.getQueuedPackets().single()
            assertEquals(savedA.id, queuedA.id)
            assertEquals(savedA.ownerToken, queuedA.ownerToken)
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            val reclaimed =
                assertIs<QueuedClaim.Claimed>(
                    switchingRepository.claimQueuedPacket(savedA.id, savedA.ownerToken),
                )
            assertEquals(dbA.source, reclaimed.source)
            assertTrue(switchingRepository.getQueuedPackets().isEmpty())
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
        } finally {
            provider.switchBeforeBlock = false
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `the supplying token is stable between same-database publications and moves on a switch`() =
        runTest(testDispatcher) {
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                assertEquals(
                    dbA.source,
                    repository.currentMessageSource.first(),
                    "a same-database reload re-carries the same token",
                )

                dbProvider.switchTo(dbB)
                assertEquals(
                    dbB.source,
                    repository.currentMessageSource.first(),
                    "a database switch must move the published token",
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `tokens never collide across repository instances`() = runTest(testDispatcher) {
        val firstProvider = FakeDatabaseProvider()
        val secondProvider = FakeDatabaseProvider()
        val dispatchers = CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher)
        val first = PacketRepositoryImpl(firstProvider, dispatchers)
        val second = PacketRepositoryImpl(secondProvider, dispatchers)
        try {
            // A restarted app mints fresh tokens for its databases, so nothing a previous process published can be
            // re-adopted by the new one.
            assertNotEquals(first.currentMessageSource.first(), second.currentMessageSource.first())
        } finally {
            firstProvider.close()
            secondProvider.close()
        }
    }

    @Test
    fun `getMessagesFrom omits reply parents once the read target has moved off their database`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val parent = textPacket(id = 10, text = "parent in A")
                val reply = parent.copy(id = 20, bytes = "reply in A".encodeToByteArray().toByteString(), replyId = 10)
                repository.savePacket(0, contact, parent, 1L)
                repository.savePacket(0, contact, reply, 2L)
                assertEquals(
                    "parent in A",
                    repository
                        .getMessagesFrom(contact, getNode = ::testNode)
                        .first()
                        .single { it.packetId == 20 }
                        .originalMessage
                        ?.text,
                    "an admitted generation decorates its own parent",
                )

                // B holds a colliding parent id. Once the read target silently moves to B, the retained generation's
                // batched reply-parent read is retired: it attaches neither its own superseded parents nor B's
                // replacement row.
                seedRow(db = dbB, contact = contact, uuid = 1L, text = "parent in B", packetId = 10)
                dbProvider.switchReadTargetTo(dbB)
                val message =
                    repository.getMessagesFrom(contact, getNode = ::testNode).first().single { it.packetId == 20 }
                assertNull(message.originalMessage)
            } finally {
                dbProvider.switchReadTargetTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a failing ownership sibling read rolls back a queued claim`() = runTest(testDispatcher) {
        val contact = "0^all"
        val driver = FailingSiblingReadDriver(BundledSQLiteDriver())
        val database =
            Room.inMemoryDatabaseBuilder<MeshtasticDatabase>(
                factory = { MeshtasticDatabaseConstructor.initialize() },
            )
                .configureCommon()
                .setDriver(driver)
                .build()
        val initial = dbProvider.currentDb.value
        dbProvider.switchTo(database)
        try {
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent"), 1L)
            driver.failSiblingRead = true

            assertFailsWith<IllegalStateException> {
                repository.claimQueuedPacket(saved.id, saved.ownerToken)
            }
            assertEquals(
                MessageStatus.QUEUED,
                database.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                "the ownership read failure must roll back the queued-to-enroute transition",
            )

            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            assertEquals(saved.id, claim.id)
            assertEquals(
                MessageStatus.ENROUTE,
                database.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )
            assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
        } finally {
            driver.failSiblingRead = false
            dbProvider.switchTo(initial)
            database.close()
        }
    }

    @Test
    fun `a hung old pool read does not block replacement claims enumeration and status`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueuePoolScopeRead-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql ->
                    "SELECT * FROM packet" in sql && "ORDER BY received_time ASC" in sql
                },
            )
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var oldRead: Deferred<List<PersistedQueuedPacket>>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val rowOne = repository.savePacket(0, contact, queuedPacket(1, "queued one"), 1L)
            val outgoing =
                DataPacket(
                    from = "^local",
                    to = "!22222222",
                    bytes = "queued two".encodeToByteArray().toByteString(),
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    id = 2,
                    status = MessageStatus.QUEUED,
                )
            val rowTwo = repository.savePacket(0, "0!22222222", outgoing, 2L)

            driver.arm()
            oldRead = async(Dispatchers.IO) { repository.getQueuedPackets() }
            assertTrue(driver.reached.await(5, TimeUnit.SECONDS), "the old pool must reach its paused read")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(
                oldDb.storageIdentity,
                replacementDb.storageIdentity,
                "a replacement pool shares the backing file's storage identity",
            )
            assertNotEquals(oldDb.source, replacementDb.source, "a replacement pool has its own handle token")
            dbProvider.switchTo(replacementDb)

            val replacementRows =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { repository.getQueuedPackets() }
                }
            assertEquals(
                setOf(rowOne, rowTwo),
                replacementRows?.map { it.id }?.toSet(),
                "replacement enumeration must not wait on the old pool",
            )
            val rowOneToken = replacementRows?.first { it.id == rowOne }?.ownerToken
            val claim =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { repository.claimQueuedPacket(rowOne, rowOneToken) }
                }
            val claimed = assertIs<QueuedClaim.Claimed>(claim, "replacement claims must not wait on the old pool")
            assertEquals(replacementDb.source, claimed.source)
            val statusUpdate =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) {
                        repository.applyOutgoingQueueStatus(
                            MeshPacket.Builder()
                                .also { wb ->
                                    wb.from = 0x11111111
                                    wb.to = 0x22222222
                                    wb.id = 2
                                    wb.decoded =
                                        Data.Builder().also { wb -> wb.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                                }
                                .build(),
                            MessageStatus.DELIVERED,
                            source = replacementDb.source,
                        )
                    }
                }
            val resolved = assertIs<OutgoingQueueStatusResult.Resolved>(statusUpdate)
            assertEquals(
                rowTwo,
                resolved.packet.id,
                "replacement queue status writes must not wait on the old pool",
            )

            driver.releaseGate()
            val oldRows = oldRead.await()
            assertTrue(oldRows.isEmpty(), "the late old read sees only the replacement pool's settled rows")
            assertEquals(
                MessageStatus.ENROUTE,
                replacementDb.packetDao().getPacketByPersistedId(0, rowOne.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.DELIVERED,
                replacementDb.packetDao().getPacketByPersistedId(0, rowTwo.uuid)?.data?.status,
            )
            assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(rowOne, rowOneToken))
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { oldRead?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a late old recovery cannot revert a replacement pool claim on the same file`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueLateRecovery-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "BEGIN IMMEDIATE" in sql },
            )
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var otherHandle: MeshtasticDatabase? = null
        var oldEnumeration: Deferred<List<PersistedQueuedPacket>>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val row = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in A"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row.id, row.ownerToken))

            val otherDb = getInMemoryDatabaseBuilder().build().also { otherHandle = it }
            dbProvider.switchTo(otherDb)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                "the refusal waits for its owning storage",
            )
            dbProvider.switchTo(oldDb)

            driver.arm()
            oldEnumeration = async(Dispatchers.IO) { repository.getQueuedPackets() }
            assertTrue(
                driver.reached.await(5, TimeUnit.SECONDS),
                "the old pool must reach its recovery transaction",
            )

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)

            val replacementRows =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { repository.getQueuedPackets() }
                }
            assertEquals(
                listOf(row.id),
                replacementRows?.map { it.id },
                "replacement enumeration applies the pending recovery without waiting on the old pool",
            )
            val token = replacementRows?.single()?.ownerToken
            val newClaim =
                withContext(Dispatchers.Default) {
                    withTimeoutOrNull(5_000) { repository.claimQueuedPacket(row.id, token) }
                }
            val claimed = assertIs<QueuedClaim.Claimed>(newClaim)
            assertEquals(replacementDb.source, claimed.source)
            assertEquals(claim.owner, claimed.owner, "same-storage reopen preserves the attempt owner")

            driver.releaseGate()
            oldEnumeration.await()
            val settled = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, row.id.uuid))
            assertEquals(
                MessageStatus.ENROUTE,
                settled.data.status,
                "the late old recovery must not requeue the replacement pool's claim",
            )
            assertEquals(1, settled.packetId)
            assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(row.id, token))
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { oldEnumeration?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            otherHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a late old pool claim cannot displace a replacement claim on the same storage`() = runTest(testDispatcher) {
        assertLateOldPoolClaimPreservesNewerAttempt(scope = this, claimReplacementBeforeRelease = true)
    }

    @Test
    fun `a late old pool claim cannot overwrite a fresh resend attempt`() = runTest(testDispatcher) {
        assertLateOldPoolClaimPreservesNewerAttempt(scope = this, claimReplacementBeforeRelease = false)
    }

    @Test
    fun `a newer failure survives an older requeue recovery during enumeration`() = runTest(testDispatcher) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueNewerFailure-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "UPDATE" in sql && "packet" in sql },
            )
        var oldHandle: MeshtasticDatabase? = null
        var otherHandle: MeshtasticDatabase? = null
        var enumeration: Deferred<List<PersistedQueuedPacket>>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            val otherDb = getInMemoryDatabaseBuilder().build().also { otherHandle = it }
            dbProvider.switchTo(otherDb)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            )
            dbProvider.switchTo(oldDb)

            driver.arm()
            enumeration = async(Dispatchers.IO) { repository.getQueuedPackets() }
            assertTrue(driver.reached.await(5, TimeUnit.SECONDS), "the old pool must reach its requeue recovery")

            dbProvider.switchTo(otherDb)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.markQueuedPacketFailed(claim),
                "the newer failure is recorded while the older requeue recovery is in flight",
            )
            dbProvider.switchTo(oldDb)
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeout(5_000L) { enumeration.await() } }

            assertTrue(
                repository.getQueuedPackets().isEmpty(),
                "the newer failure survives enumeration and prevents dispatch",
            )
            assertEquals(
                MessageStatus.ERROR,
                oldDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )
            assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            assertTrue(repository.getEnroutePackets().isEmpty())
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { enumeration?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            otherHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    @Test
    fun `a failed resend cleanup read rolls back the requeue atomically`() = runTest(testDispatcher) {
        val contact = "0^all"
        val driver = FailingSiblingReadDriver(BundledSQLiteDriver())
        val database =
            Room.inMemoryDatabaseBuilder<MeshtasticDatabase>(
                factory = { MeshtasticDatabaseConstructor.initialize() },
            )
                .configureCommon()
                .setDriver(driver)
                .build()
        val initial = dbProvider.currentDb.value
        dbProvider.switchTo(database)
        try {
            val failed = textPacket(id = 1, text = "original in A").copy(status = MessageStatus.ERROR)
            val row = repository.savePacket(0, contact, failed, 1_000L)
            val before = assertNotNull(database.packetDao().getPacketByPersistedId(0, row.uuid))
            driver.failSiblingRead = true
            assertFailsWith<IllegalStateException> {
                repository.resendMessage(row.uuid, packetId = 2, source = database.source)
            }
            assertEquals(
                before,
                database.packetDao().getPacketByPersistedId(0, row.uuid),
                "the requeue must roll back with its failed ownership cleanup",
            )

            val origin = assertNotNull(repository.resendMessage(row.uuid, packetId = 2, source = database.source))
            assertEquals(row, origin.id)
            assertTrue(origin.ownerToken.isNotEmpty())
            val after = assertNotNull(database.packetDao().getPacketByPersistedId(0, row.uuid))
            assertEquals(2, after.packetId)
            assertEquals(MessageStatus.QUEUED, after.data.status)
        } finally {
            driver.failSiblingRead = false
            dbProvider.switchTo(initial)
            database.close()
        }
    }

    @Test
    fun `a refused send records its requeue obligation when write admission throws`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val provider = AdmissionThrowingProvider(dbProvider)
        val throwingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        val saved = throwingRepository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
        val claim = assertIs<QueuedClaim.Claimed>(throwingRepository.claimQueuedPacket(saved.id, saved.ownerToken))

        provider.failure = IllegalStateException("pool quarantined")
        assertEquals(
            QueuedSettlementOutcome.Deferred,
            throwingRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            "unavailable admission defers the requeue obligation",
        )
        assertEquals(
            MessageStatus.ENROUTE,
            dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )

        provider.failure = null
        assertEquals(listOf(saved.id), throwingRepository.getQueuedPackets().map { it.id })
        assertEquals(
            MessageStatus.QUEUED,
            dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )
    }

    @Test
    fun `a permanent refusal records its failure obligation when write admission throws`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val provider = AdmissionThrowingProvider(dbProvider)
        val throwingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        val saved = throwingRepository.saveQueuedPacket(0, contact, queuedPacket(1, "refused in A"), 1L)
        val claim = assertIs<QueuedClaim.Claimed>(throwingRepository.claimQueuedPacket(saved.id, saved.ownerToken))

        provider.failure = IllegalStateException("pool quarantined")
        assertEquals(QueuedSettlementOutcome.Deferred, throwingRepository.markQueuedPacketFailed(claim))

        provider.failure = null
        assertTrue(throwingRepository.getEnroutePackets().isEmpty())
        assertEquals(
            MessageStatus.ERROR,
            dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )
    }

    @Test
    fun `a failed settlement warning omits the local node number and exception text`() = runTest(testDispatcher) {
        val contact = "0^all"
        val localNode = 987_654
        dbProvider.currentDb.value
            .nodeInfoDao()
            .setMyNodeInfo(
                MyNodeEntity(
                    myNodeNum = localNode,
                    model = null,
                    firmwareVersion = null,
                    minAppVersion = 1,
                    hasWifi = false,
                ),
            )
        val provider = AdmissionThrowingProvider(dbProvider)
        val throwingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        val saved = throwingRepository.saveQueuedPacket(localNode, contact, queuedPacket(1, "unsent in A"), 1L)
        val claim = assertIs<QueuedClaim.Claimed>(throwingRepository.claimQueuedPacket(saved.id, saved.ownerToken))
        val logs = CapturingLogWriter.install()
        try {
            provider.failure = IllegalStateException("sensitive settlement detail for $localNode")
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                throwingRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            )
            val warning = logs.messages().single { "Queued send rollback for row ${saved.id.uuid} " in it }
            assertTrue("IllegalStateException" in warning, "the warning keeps the exception type")
            assertFalse("$localNode" in warning, "the warning must not expose the local node number")
            assertFalse("sensitive settlement detail" in warning, "the warning must not expose exception text")
            assertFalse("on node" in warning)
        } finally {
            CapturingLogWriter.uninstall()
            provider.failure = null
        }
    }

    @Test
    fun `a resend propagates write admission failure without changing the row`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val provider = AdmissionThrowingProvider(dbProvider)
        val throwingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        val failed = textPacket(id = 1, text = "original in A").copy(status = MessageStatus.ERROR)
        val row = throwingRepository.savePacket(0, contact, failed, 1_000L)
        val before = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, row.uuid))

        provider.failure = IllegalStateException("pool quarantined")
        assertFailsWith<IllegalStateException> {
            throwingRepository.resendMessage(row.uuid, packetId = 2, source = dbA.source)
        }

        assertEquals(before, dbA.packetDao().getPacketByPersistedId(0, row.uuid))
        provider.failure = null
        assertTrue(
            throwingRepository.getQueuedPackets().isEmpty(),
            "a failed pre-commit resend leaves no queued row",
        )
    }

    @Test
    fun `a recovery committed before replacement registration stays pending for the replacement pool`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueRecoveryOwnership-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            val driver =
                GatedSqliteDriver(
                    BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                    pauseOnSql = { sql -> "UPDATE" in sql && "packet" in sql },
                )
            var oldHandle: MeshtasticDatabase? = null
            var replacementHandle: MeshtasticDatabase? = null
            var otherHandle: MeshtasticDatabase? = null
            var oldEnumeration: Deferred<List<PersistedQueuedPacket>>? = null
            try {
                val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
                dbProvider.switchTo(oldDb)
                val row = repository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in A"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(row.id, row.ownerToken))
                val otherDb = getInMemoryDatabaseBuilder().build().also { otherHandle = it }
                dbProvider.switchTo(otherDb)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                )
                val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
                assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
                dbProvider.switchTo(oldDb)

                driver.arm()
                oldEnumeration = async(Dispatchers.IO) { repository.getQueuedPackets() }
                assertTrue(
                    driver.reached.await(5, TimeUnit.SECONDS),
                    "the old pool must reach its recovery row update",
                )

                dbProvider.switchTo(replacementDb)
                driver.releaseGate()
                oldEnumeration.await()

                val claimed =
                    assertIs<QueuedClaim.Claimed>(
                        withContext(Dispatchers.Default) {
                            withTimeoutOrNull(5_000) {
                                repository.claimQueuedPacket(row.id, row.ownerToken)
                            }
                        },
                        "replacement direct claim replays the pending recovery and owns the row",
                    )
                assertEquals(replacementDb.source, claimed.source)
                val stored = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, row.id.uuid))
                assertEquals(MessageStatus.ENROUTE, stored.data.status)
                assertEquals(1, stored.packetId)
            } finally {
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { oldEnumeration?.join() } }
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                oldHandle?.close()
                replacementHandle?.close()
                otherHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `an abandoned started rollback records its recovery obligation for the replacement pool`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueAbandonedRollback-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            val driver =
                GatedSqliteDriver(
                    BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                    pauseOnSql = { sql -> "BEGIN IMMEDIATE" in sql },
                )
            val provider = AbandoningProvider(dbProvider, driver)
            val abandoningRepository =
                PacketRepositoryImpl(
                    provider,
                    CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
                )
            var oldHandle: MeshtasticDatabase? = null
            var replacementHandle: MeshtasticDatabase? = null
            try {
                val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
                dbProvider.switchTo(oldDb)
                val saved = abandoningRepository.saveQueuedPacket(0, contact, queuedPacket(1, "refused in A"), 1L)
                val claim =
                    assertIs<QueuedClaim.Claimed>(
                        abandoningRepository.claimQueuedPacket(saved.id, saved.ownerToken),
                    )

                val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
                assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
                driver.arm()
                provider.abandonNextWrite = true
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    abandoningRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                    "an abandoned started rollback retains its obligation",
                )

                dbProvider.switchTo(replacementDb)
                val recovered =
                    withContext(Dispatchers.Default) {
                        withTimeoutOrNull(5_000) { abandoningRepository.getQueuedPackets() }
                    }
                assertEquals(
                    listOf(saved.id),
                    recovered?.map { it.id },
                    "the replacement pool settles the obligation of an abandoned started rollback",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )

                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeout(5_000) { provider.awaitAbandoned() } }
                val token = recovered?.single()?.ownerToken
                val claimed =
                    assertIs<QueuedClaim.Claimed>(
                        withContext(Dispatchers.Default) {
                            withTimeoutOrNull(5_000) {
                                abandoningRepository.claimQueuedPacket(saved.id, token)
                            }
                        },
                        "the late old completion cannot strip the recovered ownership",
                    )
                assertEquals(replacementDb.source, claimed.source)
            } finally {
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { provider.awaitAbandoned() } }
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                oldHandle?.close()
                replacementHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `wrapped callback cancellation propagates after recording the recovery obligation`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val provider = AdmissionThrowingProvider(dbProvider)
        val throwingRepository =
            PacketRepositoryImpl(
                provider,
                CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
            )
        val saved = throwingRepository.saveQueuedPacket(0, contact, queuedPacket(1, "cancelled in A"), 1L)
        val claim = assertIs<QueuedClaim.Claimed>(throwingRepository.claimQueuedPacket(saved.id, saved.ownerToken))

        provider.failure =
            IllegalStateException("withDb work was cancelled before completing", CancellationException("wrapped"))
        assertFailsWith<CancellationException> {
            throwingRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true)
        }
        assertEquals(
            MessageStatus.ENROUTE,
            dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )

        provider.failure = null
        assertEquals(listOf(saved.id), throwingRepository.getQueuedPackets().map { it.id })
        assertEquals(
            MessageStatus.QUEUED,
            dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )
    }

    @Test
    fun `a cancellation wrapped in the settlement write propagates and defers its failure once`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val driver = FailingSiblingReadDriver(BundledSQLiteDriver())
            val database =
                Room.inMemoryDatabaseBuilder<MeshtasticDatabase>(
                    factory = { MeshtasticDatabaseConstructor.initialize() },
                )
                    .configureCommon()
                    .setDriver(driver)
                    .build()
            val initial = dbProvider.currentDb.value
            dbProvider.switchTo(database)
            try {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "failing in flight"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))

                // The injected failure fires inside the pool-locked settlement write, where a wrapped cancellation
                // must propagate for recording instead of being swallowed as an ordinary write failure.
                driver.siblingFailure =
                    IllegalStateException("failure write was cancelled", CancellationException("wrapped"))
                driver.failSiblingRead = true
                assertFailsWith<CancellationException> {
                    repository.markQueuedPacketFailed(claim)
                }
                assertEquals(
                    MessageStatus.ENROUTE,
                    database.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                    "the cancelled failure write must roll back the enroute-to-error transition",
                )
                assertTrue(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "the deferred failure is recorded once as the cancellation propagates",
                )

                driver.failSiblingRead = false
                assertTrue(repository.getEnroutePackets().isEmpty(), "enumeration applies the deferred failure once")
                assertEquals(
                    MessageStatus.ERROR,
                    database.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            } finally {
                dbProvider.switchTo(initial)
                database.close()
            }
        }

    @Test
    fun `enroute enumeration applying a deferred requeue leaves the row retryable for its waiter`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                assertFalse(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "an active ambiguous claim is not retryable queued work",
                )
                dbProvider.switchTo(dbB)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                )
                dbProvider.switchTo(dbA)
                assertTrue(repository.getEnroutePackets().isEmpty(), "enumeration applies the deferred requeue first")
                assertEquals(
                    MessageStatus.QUEUED,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertTrue(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "recovery already requeued the row, so the waiter must re-enter the claim path",
                )
                assertFalse(
                    repository.awaitQueuedSendRecovery(saved.id, "foreign-owner"),
                    "another storage cannot take the recovered row",
                )
                val reclaimed = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                assertEquals(dbA.source, reclaimed.source)
                assertEquals("unsent in A", reclaimed.packet.text)
                assertEquals(reclaimed.attemptToken, repository.getActiveAttemptToken(saved.id))
                assertFalse(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "an active replacement claim is not retryable work for the old waiter",
                )
                repository.updateMessageStatus(saved.id, MessageStatus.DELIVERED)
                assertEquals(
                    MessageStatus.DELIVERED,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertFalse(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "a completed row settles without another retry",
                )
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                assertFalse(
                    repository.awaitQueuedSendRecovery(PersistedPacketId(0, saved.id.uuid + 100), saved.ownerToken),
                    "empty work does not retry",
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a deferred failure applied by enroute enumeration does not resume the recovery waiter`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                dbProvider.switchTo(dbB)
                assertEquals(QueuedSettlementOutcome.Deferred, repository.markQueuedPacketFailed(claim))
                dbProvider.switchTo(dbA)
                assertTrue(repository.getEnroutePackets().isEmpty(), "enumeration applies the deferred failure")
                assertEquals(
                    MessageStatus.ERROR,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertFalse(
                    repository.awaitQueuedSendRecovery(saved.id, saved.ownerToken),
                    "a failed settlement never resumes the sender",
                )
                assertIs<QueuedClaim.AlreadyHandled>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `an in-process sender reclaims a row requeued by enroute enumeration before its wait`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val deferredRecorded = CompletableDeferred<Unit>()
            val provider =
                object : DatabaseProvider by dbProvider {
                    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
                        val wasRefusalDatabase = dbProvider.currentDb.value === dbB
                        val result = dbProvider.withDb(block)
                        if (wasRefusalDatabase) deferredRecorded.complete(Unit)
                        return result
                    }
                }
            val integrationDispatchers =
                CoroutineDispatchers(
                    main = UnconfinedTestDispatcher(testScheduler),
                    io = UnconfinedTestDispatcher(testScheduler),
                    default = UnconfinedTestDispatcher(testScheduler),
                )
            val integrationRepository = PacketRepositoryImpl(provider, integrationDispatchers)
            val queued = queuedPacket(1, "unsent in A")
            val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
            var deferOnce = true
            radio.onSendMessage = {
                if (deferOnce) {
                    deferOnce = false
                    dbProvider.switchTo(dbB)
                    throw RadioRequestRejectedException("Data packet")
                }
            }
            val repositoryForQueue =
                object : PacketRepository by integrationRepository {
                    override suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean {
                        dbProvider.switchTo(dbA)
                        integrationRepository.getEnroutePackets()
                        return integrationRepository.awaitQueuedSendRecovery(id, ownerToken)
                    }
                }
            val queue = InProcessMessageQueue(repositoryForQueue, radio, integrationDispatchers)
            try {
                val saved = integrationRepository.saveQueuedPacket(0, contact, queued, 1L)
                queue.enqueue(saved.id, saved.ownerToken)
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { deferredRecorded.await() }
                    withTimeout(5_000) {
                        while (radio.sentAdmittedSources.isEmpty()) delay(10)
                    }
                }

                assertEquals(1, radio.sentPackets.size)
                assertEquals(listOf(1), radio.sentPackets.map { it.id })
                assertEquals(listOf("unsent in A"), radio.sentPackets.map { it.text.orEmpty() })
                assertEquals(listOf<DatabaseSource?>(dbA.source), radio.sentAdmittedSources)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a deferred pre-send refusal recovers on its owning Room storage and schedules only that row`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val deferredRecorded = CompletableDeferred<Unit>()
            val provider =
                object : DatabaseProvider by dbProvider {
                    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
                        val wasRefusalDatabase = dbProvider.currentDb.value === dbB
                        val result = dbProvider.withDb(block)
                        if (wasRefusalDatabase) deferredRecorded.complete(Unit)
                        return result
                    }
                }
            val integrationRepository =
                PacketRepositoryImpl(
                    provider,
                    CoroutineDispatchers(
                        main = UnconfinedTestDispatcher(testScheduler),
                        io = UnconfinedTestDispatcher(testScheduler),
                        default = UnconfinedTestDispatcher(testScheduler),
                    ),
                )
            try {
                val saved = integrationRepository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val colliding = seedRow(dbB, contact, uuid = saved.id.uuid, text = "queued in B", packetId = 1)
                val radio = FakeRadioController().apply { setConnectionState(ConnectionState.Connected) }
                var deferOnce = true
                radio.onSendMessage = {
                    if (deferOnce) {
                        deferOnce = false
                        dbProvider.switchTo(dbB)
                        throw RadioRequestRejectedException("Data packet")
                    }
                }
                val queue =
                    InProcessMessageQueue(
                        packetRepository = integrationRepository,
                        radioController = radio,
                        dispatchers =
                        CoroutineDispatchers(
                            main = UnconfinedTestDispatcher(testScheduler),
                            io = UnconfinedTestDispatcher(testScheduler),
                            default = UnconfinedTestDispatcher(testScheduler),
                        ),
                    )

                queue.enqueue(saved.id, saved.ownerToken)
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { deferredRecorded.await() }
                }

                assertEquals(emptyList(), radio.sentPackets)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                    "the definite refusal waits for A instead of touching B",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, colliding.uuid)?.data?.status,
                )

                dbProvider.switchTo(dbA)
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) {
                        while (radio.sentAdmittedSources.isEmpty()) delay(10)
                    }
                }

                assertEquals(listOf(1), radio.sentPackets.map { it.id })
                assertEquals(listOf<DatabaseSource?>(dbA.source), radio.sentAdmittedSources)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, colliding.uuid)?.data?.status,
                    "B's colliding row stays queued",
                )
                assertEquals("queued in B", dbB.packetDao().getPacketByPersistedId(0, colliding.uuid)?.data?.text)
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `stale settlements from an earlier claim cannot affect a replacement claim that reuses the packet ID`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "retry same id"), 1L)
                val first = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                dbProvider.switchTo(dbB)
                seedRow(
                    dbB,
                    contact,
                    uuid = saved.id.uuid,
                    text = "sent in B",
                    status = MessageStatus.ENROUTE,
                    packetId = 1,
                )
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(first, refusedBeforeSend = true),
                )

                dbProvider.switchTo(dbA)
                val second = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                assertNotEquals(first.attemptToken, second.attemptToken)
                assertEquals(1, second.packet.id, "A2 reuses the same mesh packet ID")

                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(first, refusedBeforeSend = true),
                )
                assertEquals(QueuedSettlementOutcome.Rejected, repository.markQueuedPacketFailed(first))
                assertFalse(
                    repository.timeOutEnroutePacket(
                        saved.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbA.source,
                        expectedAttemptToken = first.attemptToken,
                    ),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                    "A2's claim survives every stale completion",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )

                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    repository.rollbackEnroutePacket(second, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a colliding claim in another storage does not hide the earlier owner's refusal`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
            val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))

            dbProvider.switchTo(dbB)
            seedRow(dbB, contact, uuid = savedA.id.uuid, text = "queued in B", packetId = 1)
            val queuedB = repository.getQueuedPackets().single()
            assertEquals(savedA.id, queuedB.id)
            val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, queuedB.ownerToken))
            assertNotEquals(claimA.owner, claimB.owner)

            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(dbA)
            assertEquals(listOf(savedA.id), repository.getQueuedPackets().map { it.id })
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(listOf(savedA.id), repository.getQueuedPackets().map { it.id })
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            assertFalse(
                repository.timeOutEnroutePacket(
                    savedA.id,
                    packetId = 1,
                    routingError = 7,
                    armedSource = dbA.source,
                    expectedAttemptToken = claimA.attemptToken,
                ),
            )
            assertFalse(
                repository.timeOutEnroutePacket(
                    savedA.id,
                    packetId = 1,
                    routingError = 7,
                    armedSource = dbA.source,
                ),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(dbB)
            val enrouteB = repository.getEnroutePackets().single()
            assertEquals(savedA.id, enrouteB.id)
            assertEquals(claimB.attemptToken, enrouteB.attemptToken)
            assertEquals(
                QueuedSettlementOutcome.Rejected,
                repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
            )
            assertEquals(QueuedSettlementOutcome.Rejected, repository.markQueuedPacketFailed(claimA))
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(claimB, refusedBeforeSend = true),
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a later colliding claim does not prune another owner's pending refusal`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
            val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))

            dbProvider.switchTo(dbB)
            seedRow(dbB, contact, uuid = savedA.id.uuid, text = "queued in B", packetId = 1)
            assertEquals(
                QueuedSettlementOutcome.Deferred,
                repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            val queuedB = repository.getQueuedPackets().single()
            val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, queuedB.ownerToken))
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            assertFalse(
                repository.timeOutEnroutePacket(
                    savedA.id,
                    packetId = 1,
                    routingError = 7,
                    armedSource = dbB.source,
                    expectedAttemptToken = claimA.attemptToken,
                ),
            )
            assertFalse(
                repository.timeOutEnroutePacket(
                    savedA.id,
                    packetId = 1,
                    routingError = 7,
                    armedSource = dbB.source,
                ),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(dbA)
            assertEquals(listOf(savedA.id), repository.getQueuedPackets().map { it.id })
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )

            dbProvider.switchTo(dbB)
            val enrouteB = repository.getEnroutePackets().single()
            assertEquals(claimB.attemptToken, enrouteB.attemptToken)
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(claimB, refusedBeforeSend = true),
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbB.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
            )
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a claimless enroute row in another storage times out while the earlier storage holds a live claim`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))

                dbProvider.switchTo(dbB)
                val rowB =
                    seedRow(
                        dbB,
                        contact,
                        uuid = savedA.id.uuid,
                        text = "legacy enroute in B",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                        receivedTime = 2_000L,
                    )
                assertEquals(savedA.id, rowB)
                assertEquals(0L, repository.getEnroutePackets().single().attemptToken)

                assertTrue(
                    repository.timeOutEnroutePacket(
                        rowB,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbB.source,
                        expectedAttemptToken = 0L,
                    ),
                    "A's live claim must not suppress B's tokenless timeout",
                )
                assertEquals(
                    MessageStatus.ERROR,
                    dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status,
                )
                assertEquals(7, dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.routingError)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
                dbProvider.switchTo(dbA)
                assertEquals(claimA.attemptToken, repository.getActiveAttemptToken(savedA.id))
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a replacement claim in B rejects null and foreign attempt tokens and accepts only its own`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))

                dbProvider.switchTo(dbB)
                val savedB = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed in B"), 2_000L)
                assertEquals(savedA.id, savedB.id)
                val firstB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedB.id, savedB.ownerToken))
                dbB.packetDao().requeueMessage(savedB.id.uuid, 1)
                val queuedB = repository.getQueuedPackets().single()
                assertEquals(savedB.id, queuedB.id)
                val secondB =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(queuedB.id, queuedB.ownerToken))
                assertNotEquals(firstB.attemptToken, secondB.attemptToken)

                assertFalse(
                    repository.timeOutEnroutePacket(
                        savedB.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbB.source,
                    ),
                )
                assertFalse(
                    repository.timeOutEnroutePacket(
                        savedB.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbB.source,
                        expectedAttemptToken = firstB.attemptToken,
                    ),
                )
                assertFalse(
                    repository.timeOutEnroutePacket(
                        savedB.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbB.source,
                        expectedAttemptToken = claimA.attemptToken,
                    ),
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid)?.data?.status,
                )
                assertTrue(
                    repository.timeOutEnroutePacket(
                        savedB.id,
                        packetId = 1,
                        routingError = 9,
                        armedSource = dbB.source,
                        expectedAttemptToken = secondB.attemptToken,
                    ),
                )
                assertEquals(
                    MessageStatus.ERROR,
                    dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid)?.data?.status,
                )
                assertEquals(9, dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid)?.routingError)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a null timeout token cannot act as a wildcard against an active replacement claim`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))

            assertFalse(
                repository.timeOutEnroutePacket(saved.id, packetId = 1, routingError = 7, armedSource = dbA.source),
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                "a missing token cannot settle an active claim",
            )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
            )
        }

    @Test
    fun `a timeout armed on one storage cannot settle another storage's colliding enroute row`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val admitted = mutableListOf<MeshtasticDatabase>()
            val switchingRepository = switchingAdmissionRepository(dbB, admitted)
            try {
                val row =
                    seedRow(
                        dbA,
                        contact,
                        uuid = 1L,
                        text = "enroute in A",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    )
                assertEquals(
                    row,
                    seedRow(
                        dbB,
                        contact,
                        uuid = row.uuid,
                        text = "enroute in B",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    ),
                    "both storages hold the same colliding row identity",
                )
                assertNotEquals(
                    dbA.source.sameStorageKey,
                    dbB.source.sameStorageKey,
                    "B is a fresh storage incarnation",
                )

                assertFalse(
                    switchingRepository.timeOutEnroutePacket(
                        row,
                        packetId = 1,
                        routingError = 7,
                        armedSource = dbA.source,
                    ),
                    "a timeout armed on A's storage must not settle through B's admission",
                )
                assertEquals(listOf(dbB), admitted, "the refused timeout was admitted on B, where the guard fired")
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "B's colliding row keeps its routing status",
                )
                assertEquals(
                    -1,
                    dbB.packetDao().getPacketByPersistedId(0, row.uuid)?.routingError,
                    "B's colliding row keeps its routing error",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "the armed row itself stays enroute",
                )
            } finally {
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a timeout armed on one storage still settles a same-storage reopen's colliding row`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val reopened = getInMemoryDatabaseBuilder().build()
            try {
                // A legitimate reopen of the same backing storage mints a fresh token but keeps the storage key.
                reopened.storageIdentity = dbA.storageIdentity
                val armedSource = dbA.source
                assertNotEquals(armedSource, reopened.source, "a reopen mints its own token")
                assertEquals(armedSource.sameStorageKey, reopened.source.sameStorageKey, "the reopen keeps the key")

                val row =
                    seedRow(
                        dbA,
                        contact,
                        uuid = 1L,
                        text = "enroute in A",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    )
                assertEquals(
                    row,
                    seedRow(
                        reopened,
                        contact,
                        uuid = row.uuid,
                        text = "enroute on reopen",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    ),
                )

                dbProvider.switchTo(reopened)
                assertTrue(
                    repository.timeOutEnroutePacket(row, packetId = 1, routingError = 9, armedSource = armedSource),
                    "the same-storage reopen admits the armed timeout",
                )
                val settled = reopened.packetDao().getPacketByPersistedId(0, row.uuid)
                assertEquals(
                    MessageStatus.ERROR,
                    settled?.data?.status,
                    "the write lands on the admitted reopen's colliding row",
                )
                assertEquals(9, settled?.routingError)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, row.uuid)?.data?.status,
                    "the armed storage's own row is untouched",
                )
            } finally {
                dbProvider.switchTo(dbA)
                reopened.close()
            }
        }

    @Test
    fun `a reaction timeout armed on one storage cannot settle another storage's colliding enroute row`() =
        runTest(testDispatcher) {
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val admitted = mutableListOf<MeshtasticDatabase>()
            val switchingRepository = switchingAdmissionRepository(dbB, admitted)
            try {
                val id = seedEnrouteReaction(dbA)
                assertEquals(
                    id,
                    seedEnrouteReaction(dbB),
                    "both storages hold the same colliding reaction row",
                )
                assertNotEquals(
                    dbA.source.sameStorageKey,
                    dbB.source.sameStorageKey,
                    "B is a fresh storage incarnation",
                )

                assertFalse(
                    switchingRepository.timeOutEnrouteReaction(
                        id,
                        packetId = LOCAL_REACTION_PACKET_ID,
                        routingError = 7,
                        armedSource = dbA.source,
                    ),
                    "a timeout armed on A's storage must not settle through B's admission",
                )
                assertEquals(listOf(dbB), admitted, "the refused timeout was admitted on B, where the guard fired")
                val rowB = dbB.packetDao().findReactionsWithId(LOCAL_REACTION_PACKET_ID).single()
                assertEquals(MessageStatus.ENROUTE, rowB.status, "B's colliding reaction keeps its routing status")
                assertEquals(0, rowB.routingError, "B's colliding reaction keeps its routing error")
                val rowA = dbA.packetDao().findReactionsWithId(LOCAL_REACTION_PACKET_ID).single()
                assertEquals(MessageStatus.ENROUTE, rowA.status, "the armed reaction itself stays enroute")
            } finally {
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a reaction timeout armed on one storage still settles a same-storage reopen's colliding row`() =
        runTest(testDispatcher) {
            val dbA = dbProvider.currentDb.value
            val reopened = getInMemoryDatabaseBuilder().build()
            try {
                reopened.storageIdentity = dbA.storageIdentity
                val armedSource = dbA.source
                assertNotEquals(armedSource, reopened.source, "a reopen mints its own token")
                assertEquals(armedSource.sameStorageKey, reopened.source.sameStorageKey, "the reopen keeps the key")

                val id = seedEnrouteReaction(dbA)
                assertEquals(id, seedEnrouteReaction(reopened))

                dbProvider.switchTo(reopened)
                assertTrue(
                    repository.timeOutEnrouteReaction(
                        id,
                        packetId = LOCAL_REACTION_PACKET_ID,
                        routingError = 9,
                        armedSource = armedSource,
                    ),
                    "the same-storage reopen admits the armed reaction timeout",
                )
                val settled = reopened.packetDao().findReactionsWithId(LOCAL_REACTION_PACKET_ID).single()
                assertEquals(
                    MessageStatus.ERROR,
                    settled.status,
                    "the write lands on the admitted reopen's colliding row",
                )
                assertEquals(9, settled.routingError)
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().findReactionsWithId(LOCAL_REACTION_PACKET_ID).single().status,
                    "the armed storage's own reaction row is untouched",
                )
            } finally {
                dbProvider.switchTo(dbA)
                reopened.close()
            }
        }

    @Test
    fun `replacing the in-memory database retires its queued recovery while a retained switch keeps it live`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            var replacement: MeshtasticDatabase? = null
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                dbProvider.switchTo(dbB)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )
                dbProvider.switchTo(dbA)
                dbProvider.switchToNewDatabase()
                val dbC = dbProvider.currentDb.value.also { replacement = it }

                // Bounded in real time on a live dispatcher, like this file's other cross-context awaits: the
                // retirement decision is in-memory state that settles on the first observation, while a virtual
                // withTimeout would race the virtual clock's idle jump against the await's own start.
                val recovered =
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) { repository.awaitQueuedSendRecovery(savedA.id, savedA.ownerToken) }
                    }
                assertFalse(recovered, "replacing the database retires its deferred obligation")
                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))

                val savedC = repository.saveQueuedPacket(0, contact, queuedPacket(2, "queued in C"), 2L)
                val claimC = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedC.id, savedC.ownerToken))
                dbProvider.switchTo(dbB)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimC, refusedBeforeSend = true),
                )
                dbProvider.switchTo(dbC)
                assertEquals(listOf(savedC.id), repository.getQueuedPackets().map { it.id })
                assertEquals(
                    MessageStatus.QUEUED,
                    dbC.packetDao().getPacketByPersistedId(0, savedC.id.uuid)?.data?.status,
                )
                val reclaimed =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedC.id, savedC.ownerToken))
                assertEquals(dbC.source, reclaimed.source)
            } finally {
                val current = dbProvider.currentDb.value
                val restore = replacement ?: if (current === dbA || current === dbB) dbA else current
                if (current !== restore) dbProvider.switchTo(restore)
                dbB.close()
            }
        }

    @Test
    fun `retiring a storage releases its deferred sender and prunes its claim and recovery`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                dbProvider.switchTo(dbB)
                val rowB = seedRow(dbB, contact, uuid = savedA.id.uuid, text = "queued in B", packetId = 1)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )

                val waiter = async { repository.awaitQueuedSendRecovery(savedA.id, savedA.ownerToken) }
                assertFalse(waiter.isCompleted, "a transient switch must leave the sender waiting")

                dbProvider.retireStorage(dbA.storageIdentity)

                assertFalse(waiter.await(), "retiring the storage settles the obligation without applying it")
                assertFalse(
                    repository.awaitQueuedSendRecovery(savedA.id, savedA.ownerToken),
                    "a waiter started after retirement settles immediately",
                )
                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )
                assertEquals(QueuedSettlementOutcome.Rejected, repository.markQueuedPacketFailed(claimA))
                assertNull(repository.getActiveAttemptToken(savedA.id))
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, rowB.uuid)?.data?.status,
                )

                val queuedB = repository.getQueuedPackets().single()
                assertEquals(rowB, queuedB.id)
                val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(queuedB.id, queuedB.ownerToken))
                assertEquals(dbB.source, claimB.source)
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `retiring a storage prunes its queued row and packet id bindings`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(2, "queued in A"), 1L)
            dbProvider.switchTo(dbB)
            dbProvider.retireStorage(dbA.storageIdentity)
            seedRow(dbB, contact, uuid = savedA.id.uuid, text = "replacement queued", packetId = 2)
            val ownerB = DatabaseOwner(dbB.storageIdentity).opaqueToken()

            assertIs<QueuedClaim.PendingRegistration>(
                repository.claimQueuedPacket(savedA.id, ownerB),
                "the retired storage's row binding must not refuse the replacement row",
            )
            assertIs<QueuedClaim.PendingRegistration>(
                repository.claimQueuedPacketByPacketIdIfUnique(2, ownerB),
                "the retired storage's packet-id binding must not refuse the replacement row",
            )
            val queued = repository.getQueuedPackets().single()
            assertEquals(savedA.id, queued.id)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(queued.id, queued.ownerToken))
            assertEquals(dbB.source, claim.source)
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `retiring one storage leaves another owner's active claim and recovery independent`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                dbProvider.switchTo(dbB)
                val savedB = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed in B"), 2_000L)
                assertEquals(savedA.id, savedB.id)
                val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedB.id, savedB.ownerToken))

                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )
                dbProvider.retireStorage(dbA.storageIdentity)

                assertFalse(repository.awaitQueuedSendRecovery(savedA.id, savedA.ownerToken))
                assertEquals(claimB.attemptToken, repository.getActiveAttemptToken(savedA.id))
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                assertEquals(
                    MessageStatus.ENROUTE,
                    dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid)?.data?.status,
                )
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    repository.rollbackEnroutePacket(claimB, refusedBeforeSend = true),
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid)?.data?.status,
                )
                val reclaimedB =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedB.id, savedB.ownerToken))
                assertEquals(dbB.source, reclaimedB.source)
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `a retired storage's late settlement cannot clear a recreated storage's replacement claim`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val recreated = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "old storage"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                dbProvider.switchTo(dbB)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )

                dbProvider.retireStorage(dbA.storageIdentity)
                recreated.storageIdentity = "${dbA.storageIdentity}#recreated"
                dbProvider.switchTo(recreated)
                seedRow(
                    recreated,
                    contact,
                    uuid = savedA.id.uuid,
                    text = "replacement in recreated storage",
                    packetId = 1,
                    receivedTime = 2_000L,
                )
                val queued = repository.getQueuedPackets().single()
                assertEquals(savedA.id, queued.id)
                val replacement =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(queued.id, queued.ownerToken))
                assertNotEquals(claimA.owner, replacement.owner)

                assertEquals(
                    QueuedSettlementOutcome.Rejected,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )
                assertEquals(QueuedSettlementOutcome.Rejected, repository.markQueuedPacketFailed(claimA))
                assertFalse(
                    repository.timeOutEnroutePacket(
                        savedA.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = recreated.source,
                        expectedAttemptToken = claimA.attemptToken,
                    ),
                )
                assertFalse(
                    repository.timeOutEnroutePacket(
                        savedA.id,
                        packetId = 1,
                        routingError = 7,
                        armedSource = recreated.source,
                    ),
                )
                assertEquals(replacement.attemptToken, repository.getActiveAttemptToken(savedA.id))
                assertEquals(
                    MessageStatus.ENROUTE,
                    recreated.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )

                assertTrue(
                    repository.timeOutEnroutePacket(
                        savedA.id,
                        packetId = 1,
                        routingError = 9,
                        armedSource = recreated.source,
                        expectedAttemptToken = replacement.attemptToken,
                    ),
                )
                assertEquals(
                    MessageStatus.ERROR,
                    recreated.packetDao().getPacketByPersistedId(0, savedA.id.uuid)?.data?.status,
                )
            } finally {
                closeAll(dbProvider, dbA, dbB, recreated)
            }
        }

    @Test
    fun `a waiter started after storage retirement settles without a prior ownership access`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val savedA = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
                dbProvider.switchTo(dbB)
                assertEquals(
                    QueuedSettlementOutcome.Deferred,
                    repository.rollbackEnroutePacket(claimA, refusedBeforeSend = true),
                )

                dbProvider.retireStorage(dbA.storageIdentity)
                assertFalse(repository.awaitQueuedSendRecovery(savedA.id, savedA.ownerToken))
                assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
            } finally {
                closeAll(dbProvider, dbA, dbB)
            }
        }

    @Test
    fun `withCurrentQueuedClaim rejects an old pool claim and admits its same-storage replacement`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueClaimGuard-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            var oldHandle: MeshtasticDatabase? = openFileBackedDatabase(file)
            var newHandle: MeshtasticDatabase? = null
            try {
                val oldDb = assertNotNull(oldHandle)
                dbProvider.switchTo(oldDb)
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "unsent in A"), 1L)
                val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                assertEquals(1, repository.withCurrentQueuedClaim(claimA) { 1 })

                oldDb.close()
                oldHandle = null
                val replacementDb = openFileBackedDatabase(file).also { newHandle = it }
                assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
                assertNotEquals(oldDb.source, replacementDb.source, "a reopen mints its own handle token")
                dbProvider.switchTo(replacementDb)
                assertNull(
                    repository.withCurrentQueuedClaim(claimA) { 1 },
                    "a claim from the superseded pool handle is not current after the same-storage reopen",
                )

                val origin = assertNotNull(repository.resendMessage(saved.id.uuid, 1, replacementDb.source))
                val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(origin.id, origin.ownerToken))
                assertEquals(replacementDb.source, claimB.source)
                assertEquals(claimA.owner, claimB.owner)
                assertNotEquals(claimA.attemptToken, claimB.attemptToken)
                assertNull(repository.withCurrentQueuedClaim(claimA) { 1 })
                assertEquals(1, repository.withCurrentQueuedClaim(claimB) { 1 })
            } finally {
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                newHandle?.close()
                oldHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a late registration cannot revive a retired storage identity`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        dbProvider.retireStorage(db.storageIdentity)

        val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "after retirement"), 1L)
        assertEquals(
            MessageStatus.QUEUED,
            db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )
        assertEquals(listOf(saved), repository.getQueuedPackets())
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
        assertIs<QueuedClaim.Unavailable>(repository.claimQueuedPacketByPacketIdIfUnique(1, saved.ownerToken))
        assertEquals(
            MessageStatus.QUEUED,
            db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            "a retired identity cannot authorize a claim",
        )

        val enroute =
            seedRow(
                db,
                contact,
                uuid = 2L,
                text = "enroute after retirement",
                status = MessageStatus.ENROUTE,
                packetId = 2,
            )
        assertFalse(
            repository.timeOutEnroutePacket(enroute, packetId = 2, routingError = 7, armedSource = db.source),
        )
        assertEquals(
            MessageStatus.ENROUTE,
            db.packetDao().getPacketByPersistedId(0, enroute.uuid)?.data?.status,
            "a retired identity cannot write a timeout",
        )
    }

    /** Our own queued reaction as the send path persists it. */
    private fun ourReaction() = Reaction(
        replyId = 42,
        user = User.Builder().also { wb -> wb.id = "!local0001" }.build(),
        emoji = "👍",
        timestamp = 1L,
        snr = 0f,
        rssi = null,
        hopsAway = 0,
        packetId = LOCAL_REACTION_PACKET_ID,
        status = MessageStatus.QUEUED,
    )

    private fun queuedPacket(id: Int, text: String) =
        textPacket(id = id, text = text).copy(status = MessageStatus.QUEUED)

    /** Inserts a row directly, without the repository recording a queued-send owner for it. */
    private suspend fun seedRow(
        db: MeshtasticDatabase,
        contact: String,
        uuid: Long,
        text: String,
        status: MessageStatus = MessageStatus.QUEUED,
        packetId: Int = 1,
        receivedTime: Long = 1L,
    ): PersistedPacketId {
        db.packetDao()
            .insertAndGetId(
                Packet(
                    uuid = uuid,
                    myNodeNum = 0,
                    port_num = PortNum.TEXT_MESSAGE_APP.value,
                    contact_key = contact,
                    received_time = receivedTime,
                    read = false,
                    data = textPacket(id = packetId, text = text).copy(status = status),
                    packetId = packetId,
                    messageText = text,
                ),
            )
        return PersistedPacketId(myNodeNum = 0, uuid = uuid)
    }

    /**
     * Overrides write admission to publish [target] just before the provider admits the callback, so a timeout armed on
     * another storage is admitted on [target]'s own colliding row, as after a device switch the timer never saw.
     */
    private fun switchingAdmissionRepository(
        target: MeshtasticDatabase,
        admitted: MutableList<MeshtasticDatabase>,
    ): PacketRepositoryImpl = PacketRepositoryImpl(
        object : DatabaseProvider by dbProvider {
            override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
                dbProvider.switchTo(target)
                return dbProvider.withDb { database ->
                    admitted += database
                    block(database)
                }
            }
        },
        CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
    )

    /** Inserts a still-enroute reaction row directly, without a claim, and returns its stable persisted identity. */
    private suspend fun seedEnrouteReaction(
        db: MeshtasticDatabase,
        packetId: Int = LOCAL_REACTION_PACKET_ID,
    ): PersistedReactionId {
        val reaction = ourReaction().copy(packetId = packetId, status = MessageStatus.ENROUTE)
        db.packetDao()
            .insert(
                ReactionEntity(
                    myNodeNum = 0,
                    replyId = reaction.replyId,
                    userId = reaction.user.id,
                    emoji = reaction.emoji,
                    timestamp = reaction.timestamp,
                    snr = reaction.snr,
                    rssi = reaction.rssi,
                    hopsAway = reaction.hopsAway,
                    packetId = reaction.packetId,
                    status = reaction.status,
                ),
            )
        return PersistedReactionId(
            myNodeNum = 0,
            replyId = reaction.replyId,
            userId = reaction.user.id,
            emoji = reaction.emoji,
        )
    }

    /** Opens a real file-backed Room pool, stamped like production [DatabaseManager] does for its backing file. */
    private fun openFileBackedDatabase(
        file: Path,
        driver: SQLiteDriver = BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
        queryCoroutineContext: CoroutineContext? = null,
    ): MeshtasticDatabase {
        FileSystem.SYSTEM.createDirectories(file.parent!!)
        val builder =
            Room.databaseBuilder<MeshtasticDatabase>(
                name = file.toString(),
                factory = { MeshtasticDatabaseConstructor.initialize() },
            )
                .configureCommon()
                .setDriver(driver)
        val configured =
            if (queryCoroutineContext != null) {
                builder.setQueryCoroutineContext(queryCoroutineContext)
            } else {
                builder
            }
        return configured.build().also { it.storageIdentity = file.toString() }
    }

    /** Marks the old-pool claim so the gate pauses only its transaction, not Room's invalidation-tracker refreshes. */
    private class OldClaimMarker : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<OldClaimMarker>
    }

    /** Exposes whether the running task carries [markerKey], so a SQLite gate can target one coroutine's statements. */
    private class MarkedDispatcher(
        private val delegate: CoroutineDispatcher,
        private val markerKey: CoroutineContext.Key<OldClaimMarker>,
    ) : CoroutineDispatcher() {
        private val markedThread = ThreadLocal<Boolean>()

        val isMarked: Boolean
            get() = markedThread.get() == true

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val markedTask = context[markerKey] != null
            delegate.dispatch(context) {
                val previous = markedThread.get()
                if (markedTask) markedThread.set(true)
                try {
                    block.run()
                } finally {
                    markedThread.set(previous)
                }
            }
        }

        override fun isDispatchNeeded(context: CoroutineContext): Boolean = delegate.isDispatchNeeded(context)
    }

    private interface StatusBarrierGate : SQLiteDriver {
        val reached: CountDownLatch

        fun arm()

        fun releaseGate()
    }

    /** Pauses the first matching statement on a prepared connection before it runs. */
    private class GatedSqliteDriver(
        private val delegate: SQLiteDriver,
        private val pauseOnSql: (String) -> Boolean,
        private val shouldPause: () -> Boolean = { true },
    ) : StatusBarrierGate {
        private val armed = AtomicBoolean(false)
        override val reached = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun arm() {
            armed.set(true)
        }

        override fun releaseGate() {
            release.countDown()
        }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        // Room caches prepared statements per connection, so a repeat of a cached statement never
                        // reaches prepare again; pausing at execution keeps the gate honest across cache hits.
                        override fun step(): Boolean {
                            if (shouldPause() && pauseOnSql(sql) && armed.compareAndSet(true, false)) {
                                reached.countDown()
                                release.await()
                            }
                            return statement.step()
                        }
                    }
                }
            }
        }
    }

    /** Pauses the first sibling-row read that follows a packet update, after the status write has landed. */
    private class UpdateThenSiblingReadDriver(private val delegate: SQLiteDriver) : StatusBarrierGate {
        private val armed = AtomicBoolean(false)
        private val updateExecuted = AtomicBoolean(false)
        private val paused = AtomicBoolean(false)
        override val reached = CountDownLatch(1)
        private val release = CountDownLatch(1)

        override fun arm() {
            updateExecuted.set(false)
            paused.set(false)
            armed.set(true)
        }

        override fun releaseGate() {
            release.countDown()
        }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        override fun step(): Boolean {
                            if (
                                armed.get() &&
                                updateExecuted.get() &&
                                isPacketIdRead(sql) &&
                                paused.compareAndSet(false, true)
                            ) {
                                reached.countDown()
                                release.await()
                            }
                            val hasRow = statement.step()
                            if (armed.get() && isPacketUpdate(sql)) updateExecuted.set(true)
                            return hasRow
                        }
                    }
                }
            }
        }

        private fun isPacketUpdate(sql: String): Boolean {
            val trimmed = sql.trimStart()
            return trimmed.startsWith("UPDATE", ignoreCase = true) &&
                trimmed.contains("packet") &&
                !trimmed.contains("contact_settings")
        }

        private fun isPacketIdRead(sql: String): Boolean {
            val trimmed = sql.trimStart()
            return trimmed.startsWith("SELECT", ignoreCase = true) && trimmed.contains("packet_id = ?")
        }
    }

    /** Fails one queued-sibling read at the driver boundary so the claim transaction's rollback is observable. */
    private class FailingSiblingReadDriver(private val delegate: SQLiteDriver) : SQLiteDriver {
        var failSiblingRead = false

        /** Replaces the plain failure with one carrying a cancellation cause, like a cancelled callback would. */
        var siblingFailure: Exception? = null

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        // Room caches prepared statements per connection: failing at execution keeps the injection
                        // honest across cache hits, like the sibling-read pause drivers above.
                        override fun step(): Boolean {
                            if (failSiblingRead && "FROM packet" in sql && "packet_id = ?" in sql) {
                                failSiblingRead = false
                                throw siblingFailure ?: error("injected queued-sibling read failure")
                            }
                            return statement.step()
                        }
                    }
                }
            }
        }
    }

    /** Withholds write admission on demand while leaving reads and switches available. */
    private class AdmissionToggleProvider(private val delegate: DatabaseProvider) : DatabaseProvider by delegate {
        var admissionUnavailable = false

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? =
            if (admissionUnavailable) null else delegate.withDb(block)
    }

    /** Models a wedged-pool quarantine where admission throws before the callback can run. */
    private class AdmissionThrowingProvider(private val delegate: DatabaseProvider) : DatabaseProvider by delegate {
        var failure: Exception? = null

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? =
            failure?.let { throw it } ?: delegate.withDb(block)
    }

    /** Models DatabaseManager abandoning a started callback after its bounded wait expires. */
    private class AbandoningProvider(private val delegate: DatabaseProvider, private val driver: GatedSqliteDriver) :
        DatabaseProvider by delegate {
        var abandonNextWrite = false
        private var abandoned: Job? = null

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
            if (!abandonNextWrite) return delegate.withDb(block)
            abandonNextWrite = false
            val database = delegate.currentDb.value
            abandoned = CoroutineScope(Dispatchers.IO).launch { block(database) }
            check(driver.reached.await(10, TimeUnit.SECONDS)) { "abandoned write must reach its database work" }
            throw DatabaseOperationTimeoutException("started callback abandoned")
        }

        suspend fun awaitAbandoned() {
            abandoned?.join()
        }
    }

    /**
     * Switches the published database after [withDb] admitted its handle and before the repository block runs, covering
     * a publication change that lands between admission and the recovery/claim boundary.
     */
    private class SwitchAfterAdmissionProvider(
        private val delegate: FakeDatabaseProvider,
        private val target: MeshtasticDatabase,
    ) : DatabaseProvider by delegate {
        var switchBeforeBlock = false

        override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? = delegate.withDb { database ->
            if (switchBeforeBlock) {
                switchBeforeBlock = false
                delegate.switchTo(target)
            }
            block(database)
        }
    }

    /**
     * Pauses the first packet-row insert after SQLite executes it and before the insert returns, holding the save
     * callback ahead of owner registration while another database stays usable.
     */
    private class PausingPacketInsertDriver(private val delegate: SQLiteDriver) : SQLiteDriver {
        private val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        private val release = java.util.concurrent.CountDownLatch(1)
        val insertReached: java.util.concurrent.CountDownLatch = java.util.concurrent.CountDownLatch(1)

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
                            val hasRow = statement.step()
                            if (isPacketInsert(sql) && armed.compareAndSet(true, false)) {
                                insertReached.countDown()
                                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                                    "timed out waiting to release the paused packet insert"
                                }
                            }
                            return hasRow
                        }
                    }
                }
            }
        }

        private fun isPacketInsert(sql: String): Boolean {
            val trimmed = sql.trimStart()
            return trimmed.startsWith("INSERT", ignoreCase = true) &&
                trimmed.contains("packet") &&
                !trimmed.contains("packet_fts") &&
                !trimmed.contains("contact_settings")
        }
    }

    /**
     * Pauses once after the commit statement of the transaction that executes an armed packet write on its connection,
     * so a test can interleave work after the DAO commit while the repository callback has not yet registered ownership
     * or accepted the claim. Room 3 ends transactions with `END TRANSACTION`; gating only the connection that executed
     * the armed write keeps another connection's transaction from consuming the pause. Gating after `step()` rather
     * than `close()` covers Room's statement cache, whose cached statements are reset instead of closed.
     */
    private class TransactionCommitGateDriver(private val delegate: SQLiteDriver) : SQLiteDriver {
        private val armed = AtomicBoolean(false)
        private val armedConnection = AtomicReference<SQLiteConnection?>()
        private val paused = AtomicBoolean(false)
        private val release = CountDownLatch(1)
        val commitReached = CountDownLatch(1)
        val failure = AtomicReference<String?>()

        fun arm() {
            armedConnection.set(null)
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
                    val commit = isCommit(sql)
                    val packetWrite = isPacketWrite(sql)
                    return object : SQLiteStatement by statement {
                        override fun step(): Boolean {
                            val hasRow = statement.step()
                            if (packetWrite && armed.get()) armedConnection.compareAndSet(null, connection)
                            if (
                                commit &&
                                armed.get() &&
                                armedConnection.get() === connection &&
                                paused.compareAndSet(false, true)
                            ) {
                                commitReached.countDown()
                                val released =
                                    try {
                                        release.await(10, TimeUnit.SECONDS)
                                    } catch (interrupted: InterruptedException) {
                                        Thread.currentThread().interrupt()
                                        false
                                    }
                                if (!released) {
                                    failure.compareAndSet(
                                        null,
                                        "the paused database commit was not released in time",
                                    )
                                }
                            }
                            return hasRow
                        }
                    }
                }
            }
        }

        private fun isCommit(sql: String): Boolean {
            val normalized = sql.trim().trimEnd(';').trim().uppercase()
            return normalized == "END TRANSACTION" || normalized == "COMMIT" || normalized == "COMMIT TRANSACTION"
        }

        private fun isPacketWrite(sql: String): Boolean {
            val trimmed = sql.trimStart()
            return (
                trimmed.startsWith("INSERT", ignoreCase = true) ||
                    trimmed.startsWith("UPDATE", ignoreCase = true) ||
                    trimmed.startsWith("DELETE", ignoreCase = true)
                ) &&
                trimmed.contains("packet") &&
                !trimmed.contains("packet_fts") &&
                !trimmed.contains("contact_settings")
        }
    }

    /** Writes this node's own row, which the FTS search queries join against. */
    private suspend fun seedMyNode(db: MeshtasticDatabase) {
        db.nodeInfoDao()
            .setMyNodeInfo(
                MyNodeEntity(
                    myNodeNum = 0,
                    model = null,
                    firmwareVersion = null,
                    minAppVersion = 1,
                    hasWifi = false,
                ),
            )
    }

    /** Collects the paged flow and waits until the presented rows' tokens satisfy [predicate]. */
    private suspend fun awaitRowTokens(
        presenter: PagingDataTestPresenter<Message>,
        predicate: (List<DatabaseSource?>) -> Boolean,
    ) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000L) { presenter.snapshots.first { predicate(tokens(presenter)) } }
        }
    }

    private fun texts(presenter: PagingDataTestPresenter<Message>): List<String> =
        presenter.snapshots.value.map { it.text }

    private fun tokens(presenter: PagingDataTestPresenter<Message>): List<DatabaseSource?> =
        presenter.snapshots.value.map { it.source }

    /**
     * Closes every database exactly once, whatever the switch order was: the provider hands its current database back
     * to [initialDb] before anything is closed.
     */
    private fun closeAll(
        provider: FakeDatabaseProvider,
        initialDb: MeshtasticDatabase,
        vararg others: MeshtasticDatabase,
    ) {
        val current = provider.currentDb.value
        if (current !== initialDb && current in others) provider.switchTo(initialDb)
        others.forEach { it.close() }
        provider.close()
    }

    private suspend fun messagesOf(db: MeshtasticDatabase, contact: String): List<String> =
        db.packetDao().getMessagesFrom(contact, includeFiltered = true).first().map { it.toMessage(::testNode).text }

    private companion object {
        private const val LOCAL_REACTION_PACKET_ID = 9001
    }

    private fun textPacket(id: Int, text: String) = DataPacket(
        from = "!aaaa0001",
        to = "^all",
        bytes = text.encodeToByteArray().toByteString(),
        dataType = PortNum.TEXT_MESSAGE_APP.value,
        id = id,
        status = MessageStatus.RECEIVED,
    )

    @Test
    fun `a draft write is verified against the database the flush was captured under even after a silent switch`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val tokenA = dbA.source
                repository.setDraft(contact, "typed in A", tokenA)
                assertEquals("typed in A", dbA.packetDao().getDraft(contact))

                // The flush's read target moves to B after the token was captured: only the in-write token check can
                // keep B's stored draft free of A's unsent text.
                dbProvider.switchReadTargetTo(dbB)
                repository.setDraft(contact, "typed in A", tokenA)
                assertNull(dbB.packetDao().getDraft(contact), "B stores nothing from the superseded flush")
                assertEquals("typed in A", dbA.packetDao().getDraft(contact), "A keeps its own draft")

                val tokenB = repository.activeSource()
                repository.setDraft(contact, "typed in B", tokenB)
                assertEquals("typed in B", dbB.packetDao().getDraft(contact))
            } finally {
                dbProvider.switchReadTargetTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `deleteContacts keeps drafts while removing packets and queued ownership in the active database`() =
        runTest(testDispatcher) {
            val deleted = "0!deleted"
            val kept = "0!kept"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                repository.setDraft(deleted, "deleted draft in A", dbA.source)
                repository.setDraft(kept, "kept draft in A", dbA.source)
                repository.savePacket(0, deleted, textPacket(id = 1, text = "deleted in A"), 1L)
                val keptQueuedA = repository.saveQueuedPacket(0, kept, queuedPacket(2, "kept in A"), 2L)
                val keptClaimA =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(keptQueuedA.id, keptQueuedA.ownerToken))

                dbProvider.switchTo(dbB)
                repository.setDraft(deleted, "deleted draft in B", dbB.source)
                repository.setDraft(kept, "kept draft in B", dbB.source)
                repository.savePacket(0, deleted, textPacket(id = 3, text = "deleted in B"), 3L)
                val deletedQueuedB = repository.saveQueuedPacket(0, deleted, queuedPacket(4, "deleted in B"), 4L)
                val deletedClaimB =
                    assertIs<QueuedClaim.Claimed>(
                        repository.claimQueuedPacket(deletedQueuedB.id, deletedQueuedB.ownerToken),
                    )

                repository.deleteContacts(listOf(deleted))

                assertEquals(
                    "deleted draft in B",
                    dbB.packetDao().getDraft(deleted),
                    "deleting a conversation's packets leaves its contact settings and draft intact",
                )
                assertEquals("kept draft in B", dbB.packetDao().getDraft(kept))
                assertEquals(0, dbB.packetDao().getMessageCount(deleted))
                assertNull(
                    repository.getActiveAttemptToken(deletedClaimB.id),
                    "active send ownership in the active database is forgotten",
                )
                assertEquals("deleted draft in A", dbA.packetDao().getDraft(deleted))
                assertEquals("kept draft in A", dbA.packetDao().getDraft(kept))
                assertEquals(1, dbA.packetDao().getMessageCount(deleted))
                dbProvider.switchTo(dbA)
                assertEquals("deleted draft in A", repository.getDraft(deleted, dbA.source))
                assertEquals(
                    keptClaimA.attemptToken,
                    repository.getActiveAttemptToken(keptQueuedA.id),
                    "another database's active claim is not pruned",
                )
            } finally {
                if (dbProvider.currentDb.value !== dbA) dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `clearPacketDB removes drafts only from the active database`() = runTest(testDispatcher) {
        val contact = "0!draft"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            repository.setDraft(contact, "draft in A", dbA.source)
            repository.savePacket(0, contact, textPacket(id = 1, text = "kept in A"), 1L)

            dbProvider.switchTo(dbB)
            repository.setDraft(contact, "draft in B", dbB.source)
            repository.savePacket(0, contact, textPacket(id = 2, text = "cleared in B"), 2L)
            repository.clearPacketDB()

            assertNull(dbB.packetDao().getDraft(contact), "the active database's settings row is cleared")
            assertEquals(0, dbB.packetDao().getMessageCount(contact))
            assertEquals("draft in A", dbA.packetDao().getDraft(contact), "the other database's draft survives")
            assertEquals(1, dbA.packetDao().getMessageCount(contact))
            dbProvider.switchTo(dbA)
            assertEquals("draft in A", repository.getDraft(contact, dbA.source))
            assertEquals(1, repository.getMessageCount(contact))
        } finally {
            if (dbProvider.currentDb.value !== dbA) dbProvider.switchTo(dbA)
            dbB.close()
        }
    }

    @Test
    fun `a replacement pool claim survives a clearPacketDB paused before its ownership cleanup`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueClearPacketDBReplacement-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            val driver = TransactionCommitGateDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver()))
            var oldHandle: MeshtasticDatabase? = null
            var replacementHandle: MeshtasticDatabase? = null
            var clear: Deferred<Unit>? = null
            try {
                val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
                dbProvider.switchTo(oldDb)
                val queuedRepository =
                    PacketRepositoryImpl(
                        dbProvider,
                        CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                    )
                val oldSaved = queuedRepository.saveQueuedPacket(0, contact, queuedPacket(1, "cleared in old pool"), 1L)
                val oldClaim =
                    assertIs<QueuedClaim.Claimed>(
                        queuedRepository.claimQueuedPacket(oldSaved.id, oldSaved.ownerToken),
                    )
                driver.arm()
                clear = async(Dispatchers.IO) { queuedRepository.clearPacketDB() }
                assertTrue(
                    driver.commitReached.await(5, TimeUnit.SECONDS),
                    "the clear must commit its packet delete before pausing ahead of ownership cleanup",
                )
                assertFalse(clear.isCompleted, "the clear is paused after its delete commit before cleanup")

                val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
                assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
                dbProvider.switchTo(replacementDb)
                val saved =
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.saveQueuedPacket(
                                0,
                                contact,
                                queuedPacket(2, "saved in replacement"),
                                2L,
                            )
                        }
                    }
                val claim =
                    assertIs<QueuedClaim.Claimed>(
                        withContext(Dispatchers.Default) {
                            withTimeout(5_000L) { queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken) }
                        },
                    )
                assertEquals(replacementDb.source, claim.source)
                assertNotEquals(
                    oldClaim.id,
                    claim.id,
                    "the replacement's row is distinct from the row the older clear deleted",
                )
                assertEquals(
                    MessageStatus.ENROUTE,
                    replacementDb.packetDao().getPacketByPersistedId(0, claim.id.uuid)?.data?.status,
                )

                dbProvider.switchTo(oldDb)
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeout(5_000L) { clear.await() } }
                assertNull(driver.failure.get(), "the commit gate must be released without timing out")

                dbProvider.switchTo(replacementDb)
                assertNull(
                    queuedRepository.getActiveAttemptToken(oldSaved.id),
                    "the claim on the row the clear deleted is forgotten",
                )
                assertEquals(
                    claim.attemptToken,
                    queuedRepository.getActiveAttemptToken(claim.id),
                    "the replacement pool's later claim on the same storage survives the older clear",
                )
                assertTrue(queuedRepository.isCurrentQueuedClaim(claim))
                assertEquals(1, queuedRepository.withCurrentQueuedClaim(claim) { 1 })
                assertEquals(
                    MessageStatus.ENROUTE,
                    replacementDb.packetDao().getPacketByPersistedId(0, claim.id.uuid)?.data?.status,
                    "the live claim's row stays ENROUTE",
                )
                assertEquals(
                    QueuedSettlementOutcome.Applied,
                    queuedRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true),
                    "the surviving claim can still roll its row back",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    replacementDb.packetDao().getPacketByPersistedId(0, claim.id.uuid)?.data?.status,
                )
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) { queuedRepository.claimQueuedPacket(claim.id, saved.ownerToken) }
                    },
                )
            } finally {
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { clear?.join() } }
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                oldHandle?.close()
                replacementHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `deleteContacts with an empty contact list changes nothing`() = runTest(testDispatcher) {
        val contact = "0!kept"
        val db = dbProvider.currentDb.value
        repository.setDraft(contact, "kept draft", db.source)
        repository.savePacket(0, contact, textPacket(id = 1, text = "kept"), 1L)

        repository.deleteContacts(emptyList())

        assertEquals("kept draft", db.packetDao().getDraft(contact))
        assertEquals(1, db.packetDao().getMessageCount(contact))
    }

    @Test
    fun `queued deletions wait for the claim guard before removing rows and retiring ownership`() =
        runTest(testDispatcher) {
            val db = dbProvider.currentDb.value

            suspend fun assertDeletionWaits(
                label: String,
                contact: String,
                packetId: Int,
                delete: suspend (PersistedQueuedPacket, Packet) -> Unit,
            ) {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(packetId, "delete $label"), 1L)
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
                val row = assertNotNull(db.packetDao().getPacketByPersistedId(0, saved.id.uuid))
                val guardEntered = CompletableDeferred<Unit>()
                val releaseGuard = CountDownLatch(1)
                val guard =
                    async(Dispatchers.IO) {
                        repository.withCurrentQueuedClaim(claim) {
                            guardEntered.complete(Unit)
                            check(releaseGuard.await(5, TimeUnit.SECONDS)) {
                                "$label: claim guard release timed out"
                            }
                            "held"
                        }
                    }
                try {
                    withContext(Dispatchers.Default) { withTimeout(5_000L) { guardEntered.await() } }
                    val deletion = async(testDispatcher, start = CoroutineStart.UNDISPATCHED) { delete(saved, row) }
                    assertFalse(deletion.isCompleted, "$label: deletion must wait for the claim guard")
                    assertNotNull(
                        db.packetDao().getPacketByPersistedId(0, saved.id.uuid),
                        "$label: the row must remain until the guard releases",
                    )
                    assertEquals(
                        claim.attemptToken,
                        repository.getActiveAttemptToken(saved.id),
                        "$label: the claim must stay live until the guard releases",
                    )
                    releaseGuard.countDown()
                    assertEquals(
                        "held",
                        withContext(Dispatchers.Default) { withTimeout(5_000L) { guard.await() } },
                    )
                    withContext(Dispatchers.Default) { withTimeout(5_000L) { deletion.await() } }
                    assertNull(
                        db.packetDao().getPacketByPersistedId(0, saved.id.uuid),
                        "$label: the row must be durably removed",
                    )
                    assertNull(
                        repository.getActiveAttemptToken(saved.id),
                        "$label: the active claim must be retired",
                    )
                    assertFalse(
                        repository.isCurrentQueuedClaim(claim),
                        "$label: the stale claim must be rejected",
                    )
                    assertNull(
                        repository.withCurrentQueuedClaim(claim) { "stale" },
                        "$label: the guard must reject the retired claim",
                    )
                } finally {
                    releaseGuard.countDown()
                    guard.cancel()
                }
            }

            assertDeletionWaits("single", "0!single", 101) { _, row -> repository.delete(row) }
            assertDeletionWaits("multiple", "0!multiple", 102) { saved, _ ->
                repository.deleteMessages(listOf(saved.id.uuid), db.source)
            }
            assertDeletionWaits("contacts", "0!contacts", 103) { _, _ ->
                repository.deleteContacts(listOf("0!contacts"))
            }
            assertDeletionWaits("all", "0!all", 104) { _, _ -> repository.clearPacketDB() }
        }

    @Test
    fun `queued deletion in another storage proceeds while a claim guard is held`() = runTest(testDispatcher) {
        val contactA = "0!poolA"
        val contactB = "0!poolB"
        val dbA = dbProvider.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        try {
            val savedA = repository.saveQueuedPacket(0, contactA, queuedPacket(201, "pool A"), 1L)
            val claimA = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedA.id, savedA.ownerToken))
            dbProvider.switchTo(dbB)
            val savedB = repository.saveQueuedPacket(0, contactB, queuedPacket(202, "pool B"), 1L)
            val claimB = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(savedB.id, savedB.ownerToken))
            val guardEntered = CompletableDeferred<Unit>()
            val releaseGuard = CountDownLatch(1)
            val guard =
                async(Dispatchers.IO) {
                    repository.withCurrentQueuedClaim(claimB) {
                        guardEntered.complete(Unit)
                        check(releaseGuard.await(5, TimeUnit.SECONDS)) { "pool B guard release timed out" }
                        "held"
                    }
                }
            try {
                withContext(Dispatchers.Default) { withTimeout(5_000L) { guardEntered.await() } }
                dbProvider.switchReadTargetTo(dbA)
                val deletion =
                    async(testDispatcher, start = CoroutineStart.UNDISPATCHED) {
                        repository.deleteContacts(listOf(contactA))
                    }
                val deleted =
                    withContext(Dispatchers.Default) {
                        withTimeoutOrNull(5_000L) {
                            deletion.await()
                            true
                        }
                    }
                assertTrue(
                    deleted == true,
                    "deletion in another storage must not wait for this storage's claim guard",
                )
                assertNull(
                    dbA.packetDao().getPacketByPersistedId(0, savedA.id.uuid),
                    "the other storage's row is removed",
                )
                assertTrue(
                    repository.isCurrentQueuedClaim(claimB),
                    "another storage's deletion must not retire the guarded claim",
                )
                assertEquals(claimB.attemptToken, repository.getActiveAttemptToken(savedB.id))
                assertNotNull(dbB.packetDao().getPacketByPersistedId(0, savedB.id.uuid))
                releaseGuard.countDown()
                assertEquals(
                    "held",
                    withContext(Dispatchers.Default) { withTimeout(5_000L) { guard.await() } },
                )
                dbProvider.switchTo(dbA)
                assertFalse(
                    repository.isCurrentQueuedClaim(claimA),
                    "the deleted storage's claim must be retired",
                )
                assertNull(repository.getActiveAttemptToken(savedA.id))
            } finally {
                releaseGuard.countDown()
                guard.cancel()
                dbProvider.switchReadTargetTo(dbProvider.currentDb.value)
            }
        } finally {
            closeAll(dbProvider, dbA, dbB)
        }
    }

    @Test
    fun `a replacement claim that reuses the packet ID rejects null and stale tokens`() = runTest(testDispatcher) {
        val contact = "0^all"
        val db = dbProvider.currentDb.value
        val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "claimed"), 1L)
        val first = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
        val requeued = assertNotNull(repository.resendMessage(saved.id.uuid, packetId = 1, source = db.source))
        val second = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(requeued.id, requeued.ownerToken))
        assertNotEquals(first.attemptToken, second.attemptToken)
        assertEquals(1, second.packet.id, "the replacement reuses the mesh packet ID")

        assertFalse(
            repository.timeOutEnroutePacket(saved.id, packetId = 1, routingError = 7, armedSource = db.source),
        )
        assertFalse(
            repository.timeOutEnroutePacket(
                saved.id,
                packetId = 1,
                routingError = 7,
                armedSource = db.source,
                expectedAttemptToken = first.attemptToken,
            ),
        )
        assertEquals(
            QueuedSettlementOutcome.Rejected,
            repository.rollbackEnroutePacket(first, refusedBeforeSend = true),
        )
        assertEquals(QueuedSettlementOutcome.Rejected, repository.markQueuedPacketFailed(first))
        assertEquals(
            MessageStatus.ENROUTE,
            db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )

        assertTrue(
            repository.timeOutEnroutePacket(
                saved.id,
                packetId = 1,
                routingError = 7,
                armedSource = db.source,
                expectedAttemptToken = second.attemptToken,
            ),
        )
        assertEquals(
            MessageStatus.ERROR,
            db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
        )
    }

    @Test
    fun `a stale projection cannot mutate or clear a replacement claim reusing the row and packet id`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val db = dbProvider.currentDb.value
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "original"), 1L)
            val first = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            val outgoing =
                MeshPacket.Builder()
                    .also { wb ->
                        wb.from = 0xaaaa0001.toInt()
                        wb.to = 0xffffffff.toInt()
                        wb.id = 1
                        wb.decoded =
                            Data.Builder().also { decoded -> decoded.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                    }
                    .build()
            val stale = QueuedSendAttempt(first.id, first.packet.id, first.attemptToken)

            // A current claim still projects normally through the same guarded path.
            assertEquals(
                MessageStatus.ENROUTE,
                repository
                    .applyOutgoingQueueStatus(
                        outgoing,
                        MessageStatus.ENROUTE,
                        source = db.source,
                        expectedAttempt = stale,
                    )
                    .let { assertIs<OutgoingQueueStatusResult.Resolved>(it).packet.packet.status },
            )

            val requeued = assertNotNull(repository.resendMessage(saved.id.uuid, packetId = 1, source = db.source))
            assertEquals(MessageStatus.QUEUED, db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status)
            assertEquals(
                OutgoingQueueStatusResult.StaleAttempt,
                repository.applyOutgoingQueueStatus(
                    outgoing,
                    MessageStatus.ENROUTE,
                    source = db.source,
                    expectedAttempt = stale,
                ),
            )
            assertEquals(
                OutgoingQueueStatusResult.StaleAttempt,
                repository.applyOutgoingQueueStatus(
                    outgoing,
                    MessageStatus.ERROR,
                    source = db.source,
                    routingError = 7,
                    expectedAttempt = stale,
                ),
            )
            assertEquals(
                MessageStatus.QUEUED,
                db.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )

            val replacement =
                assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(requeued.id, requeued.ownerToken))
            assertNotEquals(first.attemptToken, replacement.attemptToken)
            assertEquals(1, replacement.packet.id, "the replacement reuses the row and mesh packet ID")
            for (status in listOf(MessageStatus.ENROUTE, MessageStatus.DELIVERED, MessageStatus.ERROR)) {
                assertEquals(
                    OutgoingQueueStatusResult.StaleAttempt,
                    repository.applyOutgoingQueueStatus(
                        outgoing,
                        status,
                        source = db.source,
                        routingError = 7.takeIf { status == MessageStatus.ERROR },
                        expectedAttempt = stale,
                    ),
                    "a stale projection must not apply $status",
                )
            }
            val kept = assertNotNull(db.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.ENROUTE, kept.data.status, "the replacement row status must survive")
            assertEquals(1, kept.packetId, "the replacement row packet ID must survive")
            assertEquals(-1, kept.routingError, "a stale projection must not write its routing error")
            assertEquals(
                replacement.attemptToken,
                repository.getActiveAttemptToken(saved.id),
                "the replacement claim must survive",
            )
            assertTrue(repository.isCurrentQueuedClaim(replacement))

            val current = QueuedSendAttempt(replacement.id, replacement.packet.id, replacement.attemptToken)
            val settled =
                assertIs<OutgoingQueueStatusResult.Resolved>(
                    repository.applyOutgoingQueueStatus(
                        outgoing,
                        MessageStatus.DELIVERED,
                        source = db.source,
                        routingError = 5,
                        expectedAttempt = current,
                    ),
                )
            assertEquals(saved.id, settled.packet.id)
            val finalRow = assertNotNull(db.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.DELIVERED, finalRow.data.status)
            assertEquals(5, finalRow.routingError)
            assertNull(repository.getActiveAttemptToken(saved.id))
        }

    @Test
    fun `a queue status projection from another storage leaves the admitted row and claim untouched`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val id = seedRow(dbA, contact, uuid = 1L, text = "A", status = MessageStatus.ENROUTE, packetId = 1)
                assertEquals(
                    id,
                    seedRow(dbB, contact, uuid = 1L, text = "B", status = MessageStatus.QUEUED, packetId = 1),
                )
                dbProvider.switchTo(dbB)
                val queued = repository.getQueuedPackets().single { it.id == id }
                val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(queued.id, queued.ownerToken))
                val attempt = QueuedSendAttempt(claim.id, claim.packet.id, claim.attemptToken)
                val outgoing =
                    MeshPacket.Builder()
                        .also { wb ->
                            wb.from = 0xaaaa0001.toInt()
                            wb.to = 0xffffffff.toInt()
                            wb.id = 1
                            wb.decoded = Data.Builder().also { it.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                        }
                        .build()

                assertEquals(
                    OutgoingQueueStatusResult.ForeignStorage,
                    repository.applyOutgoingQueueStatus(
                        outgoing,
                        MessageStatus.ERROR,
                        source = dbA.source,
                        routingError = 7,
                    ),
                )
                assertEquals(
                    OutgoingQueueStatusResult.ForeignStorage,
                    repository.applyOutgoingQueueStatus(
                        outgoing,
                        MessageStatus.ERROR,
                        source = dbA.source,
                        routingError = 7,
                        expectedAttempt = attempt,
                    ),
                )
                val keptB = assertNotNull(dbB.packetDao().getPacketByPersistedId(0, id.uuid))
                assertEquals(MessageStatus.ENROUTE, keptB.data.status)
                assertEquals(-1, keptB.routingError)
                assertEquals(claim.attemptToken, repository.getActiveAttemptToken(claim.id))
                assertTrue(repository.isCurrentQueuedClaim(claim))
                val keptA = assertNotNull(dbA.packetDao().getPacketByPersistedId(0, id.uuid))
                assertEquals(MessageStatus.ENROUTE, keptA.data.status)
                assertEquals(-1, keptA.routingError)

                val applied =
                    assertIs<OutgoingQueueStatusResult.Resolved>(
                        repository.applyOutgoingQueueStatus(
                            outgoing,
                            MessageStatus.ERROR,
                            source = dbB.source,
                            routingError = 7,
                            expectedAttempt = attempt,
                        ),
                    )
                assertEquals(claim.id, applied.packet.id)
                val settled = assertNotNull(dbB.packetDao().getPacketByPersistedId(0, id.uuid))
                assertEquals(MessageStatus.ERROR, settled.data.status)
                assertEquals(7, settled.routingError)
                assertNull(repository.getActiveAttemptToken(claim.id))
            } finally {
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `a reaction queue status projection from another storage leaves the admitted row untouched`() =
        runTest(testDispatcher) {
            val dbA = dbProvider.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            try {
                val reactionId = seedEnrouteReaction(dbA)
                assertEquals(
                    reactionId,
                    seedEnrouteReaction(dbB),
                    "both storages hold the same colliding reaction identity",
                )
                dbProvider.switchTo(dbB)
                assertEquals(
                    OutgoingReactionQueueStatusResult.ForeignStorage,
                    repository.applyOutgoingReactionQueueStatus(
                        LOCAL_REACTION_PACKET_ID,
                        MessageStatus.ERROR,
                        source = dbA.source,
                        routingError = 7,
                    ),
                )
                val keptB = assertNotNull(dbB.packetDao().getReactionByPacketId(LOCAL_REACTION_PACKET_ID))
                assertEquals(MessageStatus.ENROUTE, keptB.status)
                assertEquals(0, keptB.routingError)
                val keptA = assertNotNull(dbA.packetDao().getReactionByPacketId(LOCAL_REACTION_PACKET_ID))
                assertEquals(MessageStatus.ENROUTE, keptA.status)
                assertEquals(0, keptA.routingError)

                val applied =
                    assertIs<OutgoingReactionQueueStatusResult.Resolved>(
                        repository.applyOutgoingReactionQueueStatus(
                            LOCAL_REACTION_PACKET_ID,
                            MessageStatus.ERROR,
                            source = dbB.source,
                            routingError = 7,
                        ),
                    )
                assertEquals(reactionId, applied.reaction.id)
                val settled = assertNotNull(dbB.packetDao().getReactionByPacketId(LOCAL_REACTION_PACKET_ID))
                assertEquals(MessageStatus.ERROR, settled.status)
                assertEquals(7, settled.routingError)
            } finally {
                dbProvider.switchTo(dbA)
                dbB.close()
            }
        }

    @Test
    fun `outgoing status projections still apply on a same-storage reopen`() = runTest(testDispatcher) {
        val contact = "0^all"
        val dbA = dbProvider.currentDb.value
        val reopened = getInMemoryDatabaseBuilder().build()
        try {
            reopened.storageIdentity = dbA.storageIdentity
            assertNotEquals(dbA.source, reopened.source)
            assertEquals(dbA.source.sameStorageKey, reopened.source.sameStorageKey)
            val id = seedRow(dbA, contact, uuid = 1L, text = "A", status = MessageStatus.QUEUED, packetId = 1)
            assertEquals(
                id,
                seedRow(reopened, contact, uuid = 1L, text = "reopen", status = MessageStatus.QUEUED, packetId = 1),
            )
            seedEnrouteReaction(dbA)
            seedEnrouteReaction(reopened)
            dbProvider.switchTo(reopened)
            val outgoing =
                MeshPacket.Builder()
                    .also { wb ->
                        wb.from = 0xaaaa0001.toInt()
                        wb.to = 0xffffffff.toInt()
                        wb.id = 1
                        wb.decoded = Data.Builder().also { it.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                    }
                    .build()

            val packet =
                assertIs<OutgoingQueueStatusResult.Resolved>(
                    repository.applyOutgoingQueueStatus(outgoing, MessageStatus.ENROUTE, source = dbA.source),
                )
            assertEquals(id, packet.packet.id)
            val reaction =
                assertIs<OutgoingReactionQueueStatusResult.Resolved>(
                    repository.applyOutgoingReactionQueueStatus(
                        LOCAL_REACTION_PACKET_ID,
                        MessageStatus.DELIVERED,
                        source = dbA.source,
                    ),
                )
            assertEquals(LOCAL_REACTION_PACKET_ID, reaction.reaction.reaction.packetId)
            assertEquals(
                MessageStatus.ENROUTE,
                reopened.packetDao().getPacketByPersistedId(0, id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.DELIVERED,
                reopened.packetDao().getReactionByPacketId(LOCAL_REACTION_PACKET_ID)?.status,
            )
            assertEquals(
                MessageStatus.QUEUED,
                dbA.packetDao().getPacketByPersistedId(0, id.uuid)?.data?.status,
            )
            assertEquals(
                MessageStatus.ENROUTE,
                dbA.packetDao().getReactionByPacketId(LOCAL_REACTION_PACKET_ID)?.status,
            )
        } finally {
            dbProvider.switchTo(dbA)
            reopened.close()
        }
    }

    @Test
    fun `a stale status cleanup cannot clear a replacement claim`() = runTest(testDispatcher) {
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(data)",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
        ) { _, _, data ->
            repository.updateMessageStatus(data.copy(status = MessageStatus.ERROR), MessageStatus.ERROR)
        }
        assertStaleStatusInterleaving(
            scope = this,
            label = "update",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
        ) { _, _, data ->
            repository.update(data.copy(status = MessageStatus.ERROR), routingError = 7)
        }
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(id)",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
    }

    @Test
    fun `a stale unclaimed status cleanup cannot clear a replacement claim`() = runTest(testDispatcher) {
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(unclaimed)",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
            seedUnclaimed = true,
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
    }

    @Test
    fun `a stale status cleanup cannot clear a replacement resend registration`() = runTest(testDispatcher) {
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(registration)",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
            claimBeforeRelease = false,
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(unclaimed registration)",
            barrier = UpdateThenSiblingReadDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver())),
            seedUnclaimed = true,
            claimBeforeRelease = false,
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
    }

    @Test
    fun `a status write suspended before its write cannot overwrite a replacement claim`() = runTest(testDispatcher) {
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(id)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "uuid = ?" in sql },
            ),
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
        assertStaleStatusInterleaving(
            scope = this,
            label = "updateMessageStatus(data)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.updateMessageStatus(data.copy(status = MessageStatus.ERROR), MessageStatus.ERROR)
        }
        assertStaleStatusInterleaving(
            scope = this,
            label = "update",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.update(data.copy(status = MessageStatus.ERROR), routingError = 7)
        }
    }

    @Test
    fun `a stale registered capture cannot overwrite a completed replacement attempt`() = runTest(testDispatcher) {
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "updateMessageStatus(id)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "uuid = ?" in sql },
            ),
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.DELIVERED)
        }
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "updateMessageStatus(data)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.updateMessageStatus(data.copy(status = MessageStatus.DELIVERED), MessageStatus.DELIVERED)
        }
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "update",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.update(data.copy(status = MessageStatus.DELIVERED), routingError = 5)
        }
    }

    @Test
    fun `a stale unclaimed capture cannot overwrite a completed replacement attempt`() = runTest(testDispatcher) {
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "updateMessageStatus(id) unclaimed",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "uuid = ?" in sql },
            ),
            seedUnclaimed = true,
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.DELIVERED)
        }
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "updateMessageStatus(data) unclaimed",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
            seedUnclaimed = true,
        ) { _, _, data ->
            repository.updateMessageStatus(data.copy(status = MessageStatus.DELIVERED), MessageStatus.DELIVERED)
        }
        assertStaleCaptureBlockedAfterCompletedReplacement(
            scope = this,
            label = "update unclaimed",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
            seedUnclaimed = true,
        ) { _, _, data ->
            repository.update(data.copy(status = MessageStatus.DELIVERED), routingError = 5)
        }
    }

    @Test
    fun `an unrelated colliding registration does not invalidate another row's key based status write`() =
        runTest(testDispatcher) {
            val contact = "0^all"
            val initial = dbProvider.currentDb.value
            val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueCollidingRegistration-${Uuid.random()}"
            FileSystem.SYSTEM.createDirectories(dir)
            val file = dir / "a.db"
            val driver =
                GatedSqliteDriver(
                    BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                    pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
                )
            var oldHandle: MeshtasticDatabase? = null
            var statusUpdate: Deferred<Unit>? = null
            try {
                val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
                dbProvider.switchTo(oldDb)
                val kept = seedRow(oldDb, contact, uuid = 41L, text = "kept row", packetId = 7)
                val resent =
                    seedRow(
                        oldDb,
                        contact,
                        uuid = 42L,
                        text = "resent row",
                        status = MessageStatus.ENROUTE,
                        packetId = 7,
                    )
                val keptRow = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, kept.uuid))
                driver.arm()
                statusUpdate =
                    async(Dispatchers.IO) {
                        repository.updateMessageStatus(
                            keptRow.data.copy(status = MessageStatus.DELIVERED),
                            MessageStatus.DELIVERED,
                        )
                    }
                assertTrue(
                    driver.reached.await(5, TimeUnit.SECONDS),
                    "the key based write must capture before reaching its read barrier",
                )

                assertNotNull(
                    repository.resendMessage(resent.uuid, packetId = 7, source = oldDb.source),
                    "only the resent row's registration must land while the key based write is suspended",
                )
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeout(5_000L) { statusUpdate.await() } }

                assertEquals(
                    MessageStatus.DELIVERED,
                    oldDb.packetDao().getPacketByPersistedId(0, kept.uuid)?.data?.status,
                    "an unrelated row's colliding registration must not invalidate this row's capture",
                )
                assertEquals(
                    MessageStatus.QUEUED,
                    oldDb.packetDao().getPacketByPersistedId(0, resent.uuid)?.data?.status,
                    "the registered row's replacement attempt keeps its own status",
                )
            } finally {
                driver.releaseGate()
                withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { statusUpdate?.join() } }
                if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
                oldHandle?.close()
                dbProvider.close()
                FileSystem.SYSTEM.deleteRecursively(dir)
            }
        }

    @Test
    fun `a status write on a superseded database handle is fenced and retires no claim`() = runTest(testDispatcher) {
        assertSupersededHandleFenced(
            scope = this,
            label = "updateMessageStatus(id)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "uuid = ?" in sql },
            ),
        ) { _, id, _ ->
            repository.updateMessageStatus(id, MessageStatus.ERROR)
        }
        assertSupersededHandleFenced(
            scope = this,
            label = "updateMessageStatus(data)",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.updateMessageStatus(data.copy(status = MessageStatus.ERROR), MessageStatus.ERROR)
        }
        assertSupersededHandleFenced(
            scope = this,
            label = "update",
            barrier =
            GatedSqliteDriver(
                BusyTimeoutSQLiteDriver(BundledSQLiteDriver()),
                pauseOnSql = { sql -> "SELECT * FROM packet" in sql && "packet_id = ?" in sql },
            ),
        ) { _, _, data ->
            repository.update(data.copy(status = MessageStatus.ERROR), routingError = 7)
        }
    }

    /**
     * Drives a terminal status write on one handle while a replacement resend and claim execute through a second handle
     * on the same file. The barrier pauses either before the status write or at its post-write sibling cleanup read;
     * both orderings must leave the replacement claim and storage ownership intact and allow rollback and settlement.
     */
    private suspend fun assertStaleStatusInterleaving(
        scope: CoroutineScope,
        label: String,
        barrier: StatusBarrierGate,
        seedUnclaimed: Boolean = false,
        claimBeforeRelease: Boolean = true,
        statusWrite: suspend (MeshtasticDatabase, PersistedPacketId, DataPacket) -> Unit,
    ) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueStaleStatus-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var otherHandle: MeshtasticDatabase? = null
        var statusUpdate: Deferred<Unit>? = null
        try {
            val oldDb = openFileBackedDatabase(file, barrier).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val savedId: PersistedPacketId
            val firstToken: Long?
            if (seedUnclaimed) {
                savedId =
                    seedRow(
                        oldDb,
                        contact,
                        uuid = 42L,
                        text = "retry same id",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    )
                firstToken = null
            } else {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "retry same id"), 1L)
                savedId = saved.id
                firstToken =
                    assertIs<QueuedClaim.Claimed>(
                        repository.claimQueuedPacket(saved.id, saved.ownerToken),
                    )
                        .attemptToken
            }
            val siblingPacket = queuedPacket(1, "sibling").copy(from = "!bbbb0002", to = "!22222222")
            val sibling = repository.saveQueuedPacket(0, "0!sibling", siblingPacket, 2L)

            val otherDb = getInMemoryDatabaseBuilder().build().also { otherHandle = it }
            dbProvider.switchTo(otherDb)
            seedRow(
                otherDb,
                contact,
                uuid = savedId.uuid,
                text = "other storage",
                status = MessageStatus.QUEUED,
                packetId = 1,
                receivedTime = 3L,
            )
            val otherQueued = repository.getQueuedPackets().single()
            val otherClaim =
                assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(otherQueued.id, otherQueued.ownerToken))

            dbProvider.switchTo(oldDb)
            val row = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid))
            barrier.arm()
            statusUpdate = scope.async(Dispatchers.IO) { statusWrite(oldDb, savedId, row.data) }
            assertTrue(barrier.reached.await(5, TimeUnit.SECONDS), "$label: status write must reach its barrier")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val requeued =
                assertNotNull(repository.resendMessage(savedId.uuid, packetId = 1, source = replacementDb.source))
            val replacementBeforeRelease =
                if (claimBeforeRelease) {
                    val claimed =
                        assertIs<QueuedClaim.Claimed>(
                            repository.claimQueuedPacket(requeued.id, requeued.ownerToken),
                        )
                    firstToken?.let { assertNotEquals(it, claimed.attemptToken) }
                    claimed
                } else {
                    null
                }

            dbProvider.switchTo(oldDb)
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeout(5_000L) { statusUpdate.await() } }

            val replacement =
                replacementBeforeRelease
                    ?: run {
                        assertNull(repository.getActiveAttemptToken(savedId))
                        assertEquals(
                            MessageStatus.QUEUED,
                            oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status,
                            "$label: the replacement resend must remain queued before claim",
                        )
                        val claimed =
                            assertIs<QueuedClaim.Claimed>(
                                repository.claimQueuedPacket(savedId, requeued.ownerToken),
                                "$label: the replacement registration must survive the stale status completion",
                            )
                        firstToken?.let { assertNotEquals(it, claimed.attemptToken) }
                        claimed
                    }
            assertEquals(
                replacement.attemptToken,
                repository.getActiveAttemptToken(savedId),
                "$label: the replacement claim must survive the stale status completion",
            )
            assertEquals(
                MessageStatus.ENROUTE,
                oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status,
                "$label: the replacement row status must survive",
            )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.rollbackEnroutePacket(replacement, refusedBeforeSend = true),
                "$label: the replacement claim must still roll back",
            )
            assertEquals(
                MessageStatus.QUEUED,
                oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status,
            )
            val siblingClaim =
                assertIs<QueuedClaim.Claimed>(
                    repository.claimQueuedPacket(sibling.id, sibling.ownerToken),
                    "$label: the sibling registration must survive",
                )
            assertEquals(oldDb.source, siblingClaim.source)
            val reClaim =
                assertIs<QueuedClaim.Claimed>(
                    repository.claimQueuedPacket(savedId, requeued.ownerToken),
                    "$label: the requeued replacement must remain claimable",
                )
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.markQueuedPacketFailed(reClaim),
                "$label: the replacement failure settlement must remain available",
            )
            assertEquals(MessageStatus.ERROR, oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status)
            dbProvider.switchTo(otherDb)
            assertEquals(
                otherClaim.attemptToken,
                repository.getActiveAttemptToken(savedId),
                "$label: another storage's claim must survive",
            )
            assertEquals(
                MessageStatus.ENROUTE,
                otherDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status,
                "$label: another storage's row must survive",
            )
        } finally {
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { statusUpdate?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            otherHandle?.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    /**
     * Pauses a registered status write before its transaction, settles a replacement attempt that reuses the same row
     * and packet ID to a terminal failure, then releases the stale write. The stale write must not overwrite the
     * replacement's status, while a fresh late ACK written after it still applies and preserves unrelated columns.
     */
    private suspend fun assertStaleCaptureBlockedAfterCompletedReplacement(
        scope: CoroutineScope,
        label: String,
        barrier: StatusBarrierGate,
        seedUnclaimed: Boolean = false,
        statusWrite: suspend (MeshtasticDatabase, PersistedPacketId, DataPacket) -> Unit,
    ) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueCompletedReplacement-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var statusUpdate: Deferred<Unit>? = null
        try {
            val oldDb = openFileBackedDatabase(file, barrier).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val savedId: PersistedPacketId
            var firstToken: Long? = null
            if (seedUnclaimed) {
                savedId =
                    seedRow(
                        oldDb,
                        contact,
                        uuid = 42L,
                        text = "stale capture",
                        status = MessageStatus.ENROUTE,
                        packetId = 1,
                    )
            } else {
                val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "stale capture"), 1L)
                savedId = saved.id
                firstToken =
                    assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken)).attemptToken
            }
            val row = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid))
            barrier.arm()
            statusUpdate = scope.async(Dispatchers.IO) { statusWrite(oldDb, savedId, row.data) }
            assertTrue(barrier.reached.await(5, TimeUnit.SECONDS), "$label: status write must reach its barrier")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val requeued =
                assertNotNull(repository.resendMessage(savedId.uuid, packetId = 1, source = replacementDb.source))
            val replacement =
                assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(requeued.id, requeued.ownerToken))
            firstToken?.let { assertNotEquals(it, replacement.attemptToken) }
            assertEquals(
                QueuedSettlementOutcome.Applied,
                repository.markQueuedPacketFailed(replacement),
                "$label: replacement attempt must settle to ERROR before the stale write resumes",
            )
            assertEquals(
                MessageStatus.ERROR,
                oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid)?.data?.status,
            )

            dbProvider.switchTo(oldDb)
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeout(5_000L) { statusUpdate.await() } }

            val settled = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid))
            assertEquals(
                MessageStatus.ERROR,
                settled.data.status,
                "$label: a stale capture must not overwrite the completed replacement's status",
            )
            assertNull(
                repository.getActiveAttemptToken(savedId),
                "$label: the completed replacement has no live claim",
            )

            repository.setMessageTranslation(savedId.uuid, "translated", oldDb.source)
            repository.update(settled.data.copy(status = MessageStatus.DELIVERED), routingError = 5)
            val late = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, savedId.uuid))
            assertEquals(MessageStatus.DELIVERED, late.data.status, "$label: a fresh late ACK still applies")
            assertEquals(5, late.routingError)
            assertEquals("translated", late.translatedText, "$label: unrelated row columns survive the status write")
        } finally {
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { statusUpdate?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    /**
     * Pauses a status write before its transaction, then moves the provider to another handle on the same backing file
     * before releasing it. The fenced write is rejected for the superseded handle, leaving the row and claim intact.
     */
    private suspend fun assertSupersededHandleFenced(
        scope: CoroutineScope,
        label: String,
        barrier: StatusBarrierGate,
        statusWrite: suspend (MeshtasticDatabase, PersistedPacketId, DataPacket) -> Unit,
    ) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueFencedHandle-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var statusUpdate: Deferred<Unit>? = null
        try {
            val oldDb = openFileBackedDatabase(file, barrier).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val saved = repository.saveQueuedPacket(0, contact, queuedPacket(1, "fenced handle"), 1L)
            val claim = assertIs<QueuedClaim.Claimed>(repository.claimQueuedPacket(saved.id, saved.ownerToken))
            val row = assertNotNull(oldDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            barrier.arm()
            statusUpdate = scope.async(Dispatchers.IO) { statusWrite(oldDb, saved.id, row.data) }
            assertTrue(barrier.reached.await(5, TimeUnit.SECONDS), "$label: status write must reach its barrier")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeout(5_000L) { statusUpdate.await() } }

            assertEquals(
                MessageStatus.ENROUTE,
                oldDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
                "$label: a superseded database handle must not write",
            )
            assertEquals(
                claim.attemptToken,
                repository.getActiveAttemptToken(saved.id),
                "$label: a rejected write must retire no claim",
            )
        } finally {
            barrier.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { statusUpdate?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    /**
     * Pauses an old pool's claim after its DAO commit and before claim registration, then requeues the committed row
     * through a replacement pool over the same storage. Optionally claims the replacement before the old claim resumes,
     * reusing the old packet ID so token identity alone rejects the stale claim. The stale claim must be rejected
     * without displacing the newer attempt, and the newer claim must still roll back.
     */
    private suspend fun assertLateOldPoolClaimPreservesNewerAttempt(
        scope: CoroutineScope,
        claimReplacementBeforeRelease: Boolean,
    ) {
        val contact = "0^all"
        val initial = dbProvider.currentDb.value
        val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "packetQueueLatePoolClaim-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(dir)
        val file = dir / "a.db"
        val driver = TransactionCommitGateDriver(BusyTimeoutSQLiteDriver(BundledSQLiteDriver()))
        var oldHandle: MeshtasticDatabase? = null
        var replacementHandle: MeshtasticDatabase? = null
        var oldClaim: Deferred<QueuedClaim>? = null
        try {
            val oldDb = openFileBackedDatabase(file, driver).also { oldHandle = it }
            dbProvider.switchTo(oldDb)
            val queuedRepository =
                PacketRepositoryImpl(
                    dbProvider,
                    CoroutineDispatchers(io = Dispatchers.IO, main = testDispatcher, default = testDispatcher),
                )
            val saved = queuedRepository.saveQueuedPacket(0, contact, queuedPacket(1, "queued in old pool"), 1L)
            driver.arm()
            oldClaim = scope.async(Dispatchers.IO) { queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken) }
            assertTrue(
                driver.commitReached.await(5, TimeUnit.SECONDS),
                "the old pool claim must commit before pausing ahead of claim registration",
            )
            assertFalse(oldClaim.isCompleted, "the old claim is paused after its DAO commit before acceptClaim")

            val replacementDb = openFileBackedDatabase(file).also { replacementHandle = it }
            assertEquals(oldDb.storageIdentity, replacementDb.storageIdentity)
            dbProvider.switchTo(replacementDb)
            val committed = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.ENROUTE, committed.data.status, "the old claim committed its DAO transition")
            assertEquals(1, committed.packetId)
            val resendPacketId = if (claimReplacementBeforeRelease) 1 else 2
            val resend =
                assertNotNull(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.resendMessage(
                                saved.id.uuid,
                                packetId = resendPacketId,
                                source = replacementDb.source,
                            )
                        }
                    },
                    "the replacement pool requeues the old claim's committed row",
                )
            assertEquals(saved.id, resend.id)
            assertEquals(
                resendPacketId,
                replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.packetId,
                "the resend registered its packet id on the durable row",
            )
            val replacementBeforeRelease =
                if (claimReplacementBeforeRelease) {
                    assertIs<QueuedClaim.Claimed>(
                        withContext(Dispatchers.Default) {
                            withTimeout(5_000L) {
                                queuedRepository.claimQueuedPacket(resend.id, resend.ownerToken)
                            }
                        },
                    )
                } else {
                    null
                }

            driver.releaseGate()
            val staleOutcome = withContext(Dispatchers.Default) { withTimeout(5_000L) { oldClaim.await() } }
            assertNull(driver.failure.get(), "the commit gate must be released without timing out")
            assertFalse(
                staleOutcome is QueuedClaim.Claimed,
                "the stale old claim must not displace the newer attempt",
            )
            assertEquals(QueuedClaim.Unavailable, staleOutcome, "the stale old registration is rejected")

            val replacement =
                replacementBeforeRelease
                    ?: run {
                        assertNull(
                            queuedRepository.getActiveAttemptToken(saved.id),
                            "the rejected old claim installed no active attempt",
                        )
                        val pending = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
                        assertEquals(MessageStatus.QUEUED, pending.data.status, "the fresh resend remains queued")
                        assertEquals(2, pending.packetId, "the fresh resend packet id survives the stale claim")
                        val queued = assertNotNull(queuedRepository.getQueuedPackets().singleOrNull())
                        assertEquals(saved.id, queued.id)
                        assertIs<QueuedClaim.Claimed>(
                            withContext(Dispatchers.Default) {
                                withTimeout(5_000L) {
                                    queuedRepository.claimQueuedPacket(queued.id, queued.ownerToken)
                                }
                            },
                        )
                    }
            assertEquals(
                replacement.attemptToken,
                queuedRepository.getActiveAttemptToken(saved.id),
                "the replacement claim remains the active attempt",
            )
            assertTrue(queuedRepository.isCurrentQueuedClaim(replacement))
            assertEquals(1, queuedRepository.withCurrentQueuedClaim(replacement) { 1 })
            val enroute = assertNotNull(replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid))
            assertEquals(MessageStatus.ENROUTE, enroute.data.status)
            assertEquals(resendPacketId, enroute.packetId)
            assertEquals(
                QueuedSettlementOutcome.Applied,
                queuedRepository.rollbackEnroutePacket(replacement, refusedBeforeSend = true),
                "the preserved replacement claim still rolls back",
            )
            assertEquals(
                MessageStatus.QUEUED,
                replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )
            assertEquals(listOf(saved.id), queuedRepository.getQueuedPackets().map { it.id })
            assertEquals(
                1,
                replacementDb.packetDao().findPacketsWithId(resendPacketId).size,
                "no duplicate row is created",
            )
            val reclaimed =
                assertIs<QueuedClaim.Claimed>(
                    withContext(Dispatchers.Default) {
                        withTimeout(5_000L) {
                            queuedRepository.claimQueuedPacket(saved.id, saved.ownerToken)
                        }
                    },
                )
            assertEquals(replacementDb.source, reclaimed.source)
            assertEquals(resendPacketId, reclaimed.packet.id)
            assertEquals(
                MessageStatus.ENROUTE,
                replacementDb.packetDao().getPacketByPersistedId(0, saved.id.uuid)?.data?.status,
            )
        } finally {
            driver.releaseGate()
            withContext(Dispatchers.Default) { withTimeoutOrNull(5_000L) { oldClaim?.join() } }
            if (dbProvider.currentDb.value !== initial) dbProvider.switchTo(initial)
            oldHandle?.close()
            replacementHandle?.close()
            dbProvider.close()
            FileSystem.SYSTEM.deleteRecursively(dir)
        }
    }

    private fun testNode(id: String?): Node =
        Node(num = 0, user = User.Builder().also { wb -> wb.id = id.orEmpty() }.build())
}
