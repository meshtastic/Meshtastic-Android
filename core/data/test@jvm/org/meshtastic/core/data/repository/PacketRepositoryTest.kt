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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.paging.PagingDataTestPresenter
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
            var enqueued = false

            assertNull(
                repository.resendMessage(rowB.uuid, packetId = 2, source = staleToken) { enqueued = true },
                "a stale token must not requeue the replacement row that reused the uuid",
            )
            assertFalse(enqueued, "the enqueue side effect runs only after an admitted requeue")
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
        var enqueued = false

        assertNull(repository.resendMessage(original.uuid, packetId = 2, source = null) { enqueued = true })

        assertFalse(enqueued)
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

            val enqueued = mutableListOf<PersistedPacketId>()
            val id = repository.resendMessage(rowB.uuid, packetId = 2, source = dbB.source) { enqueued += it }

            assertEquals(rowB, id)
            assertEquals(listOf(rowB), enqueued)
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

    private fun testNode(id: String?): Node =
        Node(num = 0, user = User.Builder().also { wb -> wb.id = id.orEmpty() }.build())
}
