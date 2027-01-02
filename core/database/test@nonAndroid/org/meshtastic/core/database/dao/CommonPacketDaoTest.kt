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
package org.meshtastic.core.database.dao

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.Packet
import org.meshtastic.core.database.entity.ReactionEntity
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

abstract class CommonPacketDaoTest {
    private lateinit var database: MeshtasticDatabase
    private lateinit var nodeInfoDao: NodeInfoDao
    private lateinit var packetDao: PacketDao

    private val myNodeInfo: MyNodeEntity =
        MyNodeEntity(
            myNodeNum = 42424242,
            model = null,
            firmwareVersion = null,
            minAppVersion = 1,
            hasWifi = false,
        )

    private val myNodeNum: Int
        get() = myNodeInfo.myNodeNum

    private val testContactKeys = listOf("0${NodeAddress.ID_BROADCAST}", "1!test1234")

    private fun generateTestPackets(myNodeNum: Int) = testContactKeys.flatMap { contactKey ->
        List(SAMPLE_SIZE) {
            Packet(
                uuid = 0L,
                myNodeNum = myNodeNum,
                port_num = PortNum.TEXT_MESSAGE_APP.value,
                contact_key = contactKey,
                received_time = nowMillis + it,
                read = false,
                data =
                DataPacket(
                    to = NodeAddress.ID_BROADCAST,
                    bytes = "Message $it!".encodeToByteArray().toByteString(),
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                ),
            )
        }
    }

    suspend fun createDb() {
        database = getInMemoryDatabaseBuilder().build()
        nodeInfoDao = database.nodeInfoDao().apply { setMyNodeInfo(myNodeInfo) }

        packetDao =
            database.packetDao().apply {
                generateTestPackets(42424243).forEach { insert(it) }
                generateTestPackets(myNodeNum).forEach { insert(it) }
            }
    }

    @AfterTest
    fun closeDb() {
        if (::database.isInitialized) database.close()
    }

    @Test
    fun testGetMessagesFrom() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        val messages = packetDao.getMessagesFrom(contactKey).first()
        assertEquals(SAMPLE_SIZE, messages.size)
        assertTrue(messages.all { it.packet.myNodeNum == myNodeNum })
        assertTrue(messages.all { it.packet.contact_key == contactKey })
    }

    @Test
    fun testGetMessageCount() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        assertEquals(SAMPLE_SIZE, packetDao.getMessageCount(contactKey))
    }

    @Test
    fun testGetUnreadCount() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        assertEquals(SAMPLE_SIZE, packetDao.getUnreadCount(contactKey))
    }

    @Test
    fun testClearUnreadCount() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        packetDao.clearUnreadCount(contactKey, nowMillis + SAMPLE_SIZE)
        assertEquals(0, packetDao.getUnreadCount(contactKey))
    }

    @Test
    fun testMarkContactUnreadRestoresTheBadge() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        packetDao.clearUnreadCount(contactKey, nowMillis + SAMPLE_SIZE)
        assertEquals(0, packetDao.getUnreadCount(contactKey))

        packetDao.markContactUnread(contactKey)

        assertEquals(1, packetDao.getUnreadCount(contactKey))
    }

    /**
     * The regression this feature exists to avoid. `updateLastReadMessageIfNewer` refuses to move the watermark
     * backwards, so flipping a packet's `read` flag without also rewinding it would leave a badge that reopening the
     * conversation could never clear — the read path no-ops whenever the incoming timestamp is not newer than the
     * stored one.
     */
    @Test
    fun testMarkContactUnreadCanBeClearedAgainByReadingIt() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        val newest = nowMillis + SAMPLE_SIZE
        packetDao.clearUnreadCount(contactKey, newest)
        packetDao.updateLastReadMessage(contactKey, messageUuid = 1L, lastReadTimestamp = newest)

        packetDao.markContactUnread(contactKey)
        assertEquals(1, packetDao.getUnreadCount(contactKey))
        assertNull(packetDao.getContactSettings(contactKey)?.lastReadMessageTimestamp)

        // Reopening the conversation clears it, exactly as it would for a genuinely new message.
        packetDao.clearUnreadCount(contactKey, newest)
        packetDao.updateLastReadMessage(contactKey, messageUuid = 1L, lastReadTimestamp = newest)
        assertEquals(0, packetDao.getUnreadCount(contactKey))
    }

    @Test
    fun testMarkContactUnreadOnAnEmptyConversationIsANoOp() = runTest {
        createDb()
        packetDao.markContactUnread("9!nosuchcontact")
        assertEquals(0, packetDao.getUnreadCount("9!nosuchcontact"))
    }

    @Test
    fun testSetPinnedCreatesTheRowAndPreservesMute() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        packetDao.setMuteUntil(listOf(contactKey), Long.MAX_VALUE)

        packetDao.setPinned(listOf(contactKey), pinned = true)

        val settings = packetDao.getContactSettings(contactKey)
        assertEquals(true, settings?.pinned)
        assertEquals(Long.MAX_VALUE, settings?.muteUntil)

        packetDao.setPinned(listOf(contactKey), pinned = false)
        assertEquals(false, packetDao.getContactSettings(contactKey)?.pinned)
    }

    @Test
    fun testClearDraftMatchingRetiresOnlyTheSubmittedText() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        packetDao.setDraft(contactKey, "submitted draft")

        packetDao.clearDraftMatching(contactKey, "different text")
        assertEquals("submitted draft", packetDao.getDraft(contactKey), "a mismatching query clears nothing")

        packetDao.clearDraftMatching(contactKey, "submitted draft")
        assertEquals("", packetDao.getDraft(contactKey))

        // A conversation with no settings row is a no-op that creates nothing.
        packetDao.clearDraftMatching("9!nosuchcontact", "")
        assertNull(packetDao.getContactSettings("9!nosuchcontact"))
    }

    @Test
    fun testInsertQueuedAndClearMatchingDraftRetiresPriorPersistedAndPreservesUnrelated() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        fun queuedPacket(packetId: Int) = Packet(
            uuid = 0L,
            myNodeNum = myNodeNum,
            port_num = PortNum.TEXT_MESSAGE_APP.value,
            contact_key = contactKey,
            received_time = nowMillis + packetId,
            read = true,
            packetId = packetId,
            data =
            DataPacket(
                to = NodeAddress.ID_BROADCAST,
                bytes = "sent $packetId".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = packetId,
                status = MessageStatus.QUEUED,
            ),
        )

        packetDao.setDraft(contactKey, "old stored")
        val priorUuid =
            assertNotNull(
                packetDao.insertQueuedAndClearMatchingDraft(
                    queuedPacket(9001),
                    contactKey,
                    DraftClear("new sent", priorStoredDraft = "old stored"),
                ),
            )
        assertEquals(
            "",
            packetDao.getDraft(contactKey),
            "the admitted send retires the positively known prior persisted draft in its own transaction",
        )
        assertNotNull(packetDao.getPacketByPersistedId(myNodeNum, priorUuid))

        packetDao.setDraft(contactKey, "unrelated stored")
        val mismatchUuid =
            assertNotNull(
                packetDao.insertQueuedAndClearMatchingDraft(
                    queuedPacket(9002),
                    contactKey,
                    DraftClear("new sent", priorStoredDraft = "old stored"),
                ),
            )
        assertEquals(
            "unrelated stored",
            packetDao.getDraft(contactKey),
            "a stored draft the submission never observed is preserved",
        )
        assertNotNull(packetDao.getPacketByPersistedId(myNodeNum, mismatchUuid))

        packetDao.setDraft(contactKey, "old stored")
        val invalidated = DraftClear("new sent", priorStoredDraft = "old stored")
        invalidated.invalidate()
        val invalidatedUuid =
            assertNotNull(
                packetDao.insertQueuedAndClearMatchingDraft(queuedPacket(9003), contactKey, invalidated),
            )
        assertEquals("old stored", packetDao.getDraft(contactKey), "an invalidated token clears nothing")
        assertNotNull(packetDao.getPacketByPersistedId(myNodeNum, invalidatedUuid))

        packetDao.setDraft(contactKey, "old stored")
        val abandoned = DraftClear("new sent", priorStoredDraft = "old stored")
        abandoned.markSaveStarted()
        assertEquals(
            DraftClear.SaveInterruption.ABANDONED,
            abandoned.interruptSave(),
            "an interruption before the transaction entry revokes insert admission",
        )
        val countBeforeAbandonedInsert = packetDao.getMessageCount(contactKey)
        assertNull(
            packetDao.insertQueuedAndClearMatchingDraft(queuedPacket(9004), contactKey, abandoned),
            "a transaction that lost admission before its entry inserts nothing",
        )
        assertEquals(
            countBeforeAbandonedInsert,
            packetDao.getMessageCount(contactKey),
            "a callback still waiting for its connection cannot insert after the send released",
        )
        assertEquals("old stored", packetDao.getDraft(contactKey), "an abandoned insert clears no draft")
        assertFalse(abandoned.saveCommitted)
    }

    @Test
    fun testClearAllUnreadCounts() = runTest {
        createDb()
        packetDao.clearAllUnreadCounts()
        testContactKeys.forEach { assertEquals(0, packetDao.getUnreadCount(it)) }
    }

    @Test
    fun testUpdateMessageStatus() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        val messages = packetDao.getMessagesFrom(contactKey).first()
        val packet = messages.first().packet.data
        val originalStatus = packet.status

        // Ensure packet has a valid ID for updating
        val packetWithId = packet.copy(id = 999, from = "!$myNodeNum")
        val updatedRoomPacket = messages.first().packet.copy(data = packetWithId, packetId = 999)
        packetDao.update(updatedRoomPacket)

        packetDao.updateMessageStatus(packetWithId, MessageStatus.DELIVERED)
        val updatedMessages = packetDao.getMessagesFrom(contactKey).first()
        assertEquals(MessageStatus.DELIVERED, updatedMessages.first { it.packet.data.id == 999 }.packet.data.status)
    }

    private suspend fun insertSentPacket(packetId: Int, status: MessageStatus): Long = packetDao.insertAndGetId(
        Packet(
            uuid = 0L,
            myNodeNum = myNodeNum,
            port_num = PortNum.TEXT_MESSAGE_APP.value,
            contact_key = "sent",
            received_time = nowMillis,
            read = true,
            packetId = packetId,
            data =
            DataPacket(
                to = NodeAddress.ID_BROADCAST,
                bytes = "Sent".encodeToByteArray().toByteString(),
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                id = packetId,
                status = status,
            ),
        ),
    )

    private suspend fun insertSentReaction(
        packetId: Int,
        status: MessageStatus,
        ownerNodeNum: Int = myNodeNum,
        replyId: Int = packetId,
        emoji: String = "👍",
    ) {
        packetDao.insert(
            ReactionEntity(
                myNodeNum = ownerNodeNum,
                replyId = replyId,
                userId = "!local",
                emoji = emoji,
                timestamp = nowMillis,
                packetId = packetId,
                status = status,
            ),
        )
    }

    @Test
    fun timeOutEnroutePacketFailsOnlyStillEnroutePackets() = runTest {
        createDb()
        val uuid = insertSentPacket(packetId = 8001, status = MessageStatus.ENROUTE)

        assertTrue(packetDao.timeOutEnroutePacket(myNodeNum, uuid, 8001, TIMEOUT_ROUTING_ERROR))

        val timedOut = packetDao.getPacketByPacketId(8001)
        assertNotNull(timedOut)
        assertEquals(MessageStatus.ERROR, timedOut.packet.data.status)
        assertEquals(TIMEOUT_ROUTING_ERROR, timedOut.packet.routingError)
    }

    @Test
    fun timeOutEnroutePacketLeavesAResentPacketAlone() = runTest {
        createDb()
        // A retry requeues the same row under a new packet ID; the timer armed for the first attempt must not fail it.
        val uuid = insertSentPacket(packetId = 8012, status = MessageStatus.ERROR)
        packetDao.requeueMessage(uuid, 8013)
        assertNotNull(packetDao.claimQueuedPacket(myNodeNum, uuid))

        assertFalse(packetDao.timeOutEnroutePacket(myNodeNum, uuid, 8012, TIMEOUT_ROUTING_ERROR))

        val resent = assertNotNull(packetDao.getPacketByPersistedId(myNodeNum, uuid))
        assertEquals(MessageStatus.ENROUTE, resent.data.status)
        assertEquals(-1, resent.routingError)
    }

    @Test
    fun timeOutEnroutePacketLeavesAnAlreadyResolvedPacketAlone() = runTest {
        createDb()
        // The ACK that resolved this packet landed while a send-ack timeout was pending; the timeout must not
        // overwrite the delivered status it sampled before the ACK arrived.
        val uuid = insertSentPacket(packetId = 8002, status = MessageStatus.DELIVERED)

        assertFalse(packetDao.timeOutEnroutePacket(myNodeNum, uuid, 8002, TIMEOUT_ROUTING_ERROR))

        val untouched = packetDao.getPacketByPacketId(8002)
        assertNotNull(untouched)
        assertEquals(MessageStatus.DELIVERED, untouched.packet.data.status)
    }

    @Test
    fun applyOutgoingQueueStatusLeavesAnAlreadyResolvedPacketAlone() = runTest {
        createDb()
        insertSentPacket(packetId = 8009, status = MessageStatus.DELIVERED)
        val outgoing =
            MeshPacket.Builder()
                .also { wb ->
                    wb.from = myNodeNum
                    wb.to = NodeAddress.NODENUM_BROADCAST
                    wb.id = 8009
                    wb.decoded = Data.Builder().also { wb -> wb.portnum = PortNum.TEXT_MESSAGE_APP }.build()
                }
                .build()

        val prior = assertNotNull(packetDao.applyOutgoingQueueStatus(outgoing, MessageStatus.ENROUTE))

        assertEquals(MessageStatus.DELIVERED, prior.data.status)
        assertEquals(MessageStatus.DELIVERED, packetDao.getPacketByPacketId(8009)?.packet?.data?.status)
    }

    @Test
    fun applyOutgoingReactionQueueStatusIgnoresAmbiguousMeshIds() = runTest {
        createDb()
        insertSentReaction(packetId = 8011, replyId = 1, emoji = "👍", status = MessageStatus.QUEUED)
        insertSentReaction(packetId = 8011, replyId = 2, emoji = "❤️", status = MessageStatus.QUEUED)

        assertNull(packetDao.applyOutgoingReactionQueueStatus(8011, MessageStatus.ENROUTE))

        val reactions = packetDao.findReactionsWithId(8011).associateBy { it.replyId }
        assertEquals(MessageStatus.QUEUED, reactions.getValue(1).status)
        assertEquals(MessageStatus.QUEUED, reactions.getValue(2).status)
    }

    @Test
    fun queueStatusGuardRejectsStatusesOwnedByOtherTransitions() {
        assertFalse(shouldApplyOutgoingQueueStatus(MessageStatus.DELIVERED, MessageStatus.QUEUED))
        assertFalse(shouldApplyOutgoingQueueStatus(MessageStatus.SFPP_CONFIRMED, MessageStatus.SFPP_ROUTING))
    }

    @Test
    fun getReactionsByStatusReturnsOnlyOwnedRowsWithThatStatus() = runTest {
        createDb()
        insertSentReaction(packetId = 8005, status = MessageStatus.ENROUTE)
        insertSentReaction(packetId = 8006, status = MessageStatus.DELIVERED)
        insertSentReaction(packetId = 8007, status = MessageStatus.ENROUTE, ownerNodeNum = myNodeNum + 1)

        val enroute = packetDao.getReactionsByStatus(MessageStatus.ENROUTE)

        assertEquals(listOf(8005), enroute.map { it.packetId })
    }

    @Test
    fun timeOutEnrouteReactionFailsOnlyStillEnrouteReactions() = runTest {
        createDb()
        insertSentReaction(packetId = 8003, status = MessageStatus.ENROUTE)

        assertTrue(packetDao.timeOutEnrouteReaction(myNodeNum, 8003, "!local", "👍", 8003, TIMEOUT_ROUTING_ERROR))

        val timedOut = packetDao.getReactionByPacketId(8003)
        assertNotNull(timedOut)
        assertEquals(MessageStatus.ERROR, timedOut.status)
        assertEquals(TIMEOUT_ROUTING_ERROR, timedOut.routingError)
    }

    @Test
    fun timeOutEnrouteReactionLeavesAResentReactionAlone() = runTest {
        createDb()
        // A resent reaction replaces its row under a new packet ID; the first attempt's timer must not fail it.
        insertSentReaction(packetId = 8014, replyId = 7014, status = MessageStatus.ERROR)
        insertSentReaction(packetId = 8015, replyId = 7014, status = MessageStatus.ENROUTE)

        assertFalse(packetDao.timeOutEnrouteReaction(myNodeNum, 7014, "!local", "👍", 8014, TIMEOUT_ROUTING_ERROR))

        val resent = assertNotNull(packetDao.getReactionByPacketId(8015))
        assertEquals(MessageStatus.ENROUTE, resent.status)
    }

    @Test
    fun timeOutEnrouteReactionLeavesAnAlreadyResolvedReactionAlone() = runTest {
        createDb()
        insertSentReaction(packetId = 8004, status = MessageStatus.DELIVERED)

        assertFalse(packetDao.timeOutEnrouteReaction(myNodeNum, 8004, "!local", "👍", 8004, TIMEOUT_ROUTING_ERROR))

        val untouched = packetDao.getReactionByPacketId(8004)
        assertNotNull(untouched)
        assertEquals(MessageStatus.DELIVERED, untouched.status)
        assertEquals(0, untouched.routingError)
    }

    @Test
    fun applyOutgoingReactionQueueStatusLeavesAnAlreadyResolvedReactionAlone() = runTest {
        createDb()
        insertSentReaction(packetId = 8010, status = MessageStatus.DELIVERED)

        val prior = assertNotNull(packetDao.applyOutgoingReactionQueueStatus(8010, MessageStatus.ENROUTE))

        assertEquals(MessageStatus.DELIVERED, prior.status)
        assertEquals(MessageStatus.DELIVERED, packetDao.getReactionByPacketId(8010)?.status)
    }

    @Test
    fun timeOutEnrouteReactionTargetsOnlyOnePersistedRowWhenMeshIdsCollide() = runTest {
        createDb()
        insertSentReaction(packetId = 8008, replyId = 1, emoji = "👍", status = MessageStatus.ENROUTE)
        insertSentReaction(packetId = 8008, replyId = 2, emoji = "❤️", status = MessageStatus.ENROUTE)

        assertTrue(packetDao.timeOutEnrouteReaction(myNodeNum, 1, "!local", "👍", 8008, TIMEOUT_ROUTING_ERROR))

        val reactions = packetDao.findReactionsWithId(8008).associateBy { it.replyId }
        assertEquals(MessageStatus.ERROR, reactions.getValue(1).status)
        assertEquals(MessageStatus.ENROUTE, reactions.getValue(2).status)
    }

    @Test
    fun timeOutEnroutePacketTargetsOnlyOnePersistedRowWhenMeshIdsCollide() = runTest {
        createDb()
        val firstUuid = insertSentPacket(packetId = 8003, status = MessageStatus.ENROUTE)
        val secondUuid = insertSentPacket(packetId = 8003, status = MessageStatus.ENROUTE)

        assertTrue(packetDao.timeOutEnroutePacket(myNodeNum, firstUuid, 8003, TIMEOUT_ROUTING_ERROR))

        assertEquals(MessageStatus.ERROR, packetDao.getPacketByPersistedId(myNodeNum, firstUuid)?.data?.status)
        assertEquals(MessageStatus.ENROUTE, packetDao.getPacketByPersistedId(myNodeNum, secondUuid)?.data?.status)
    }

    @Test
    fun testGetQueuedPackets() = runTest {
        createDb()
        val queuedPacket =
            Packet(
                uuid = 0L,
                myNodeNum = myNodeNum,
                port_num = PortNum.TEXT_MESSAGE_APP.value,
                contact_key = "queued",
                received_time = nowMillis,
                read = true,
                data =
                DataPacket(
                    to = NodeAddress.ID_BROADCAST,
                    bytes = "Queued".encodeToByteArray().toByteString(),
                    dataType = PortNum.TEXT_MESSAGE_APP.value,
                    status = MessageStatus.QUEUED,
                ),
            )
        packetDao.insert(queuedPacket)
        val queued = packetDao.getAllDataPackets().filter { it.status == MessageStatus.QUEUED }
        assertNotNull(queued)
        assertEquals(1, queued.size)
        assertEquals("Queued", queued.first().text)
    }

    @Test
    fun testDeleteMessages() = runTest {
        createDb()
        val contactKey = testContactKeys.first()
        packetDao.deleteContacts(listOf(contactKey))
        assertEquals(0, packetDao.getMessageCount(contactKey))
    }

    @Test
    fun testGetContactKeys() = runTest {
        createDb()
        val contacts = packetDao.getContactKeys().first()
        assertEquals(testContactKeys.size, contacts.size)
        testContactKeys.forEach { assertTrue(contacts.containsKey(it)) }
    }

    @Test
    fun testGetWaypoints() = runTest {
        createDb()
        val waypointPacket =
            Packet(
                uuid = 0L,
                myNodeNum = myNodeNum,
                port_num = PortNum.WAYPOINT_APP.value,
                contact_key = "0${NodeAddress.ID_BROADCAST}",
                received_time = nowMillis,
                read = true,
                data =
                DataPacket(
                    to = NodeAddress.ID_BROADCAST,
                    bytes = "Waypoint".encodeToByteArray().toByteString(),
                    dataType = PortNum.WAYPOINT_APP.value,
                ),
            )
        packetDao.insert(waypointPacket)
        val waypoints = packetDao.getAllWaypoints()
        assertEquals(1, waypoints.size)
        // Waypoints aren't text messages, so they don't resolve a string text.
    }

    @Test
    fun testUpsertReaction() = runTest {
        createDb()
        val reaction =
            ReactionEntity(myNodeNum = myNodeNum, replyId = 123, userId = "!test", emoji = "👍", timestamp = nowMillis)
        packetDao.insert(reaction)
    }

    @Test
    fun testGetMessagesFromWithIncludeFiltered() = runTest {
        createDb()
        val contactKey = "filter-test"
        val normalMessages = listOf("Msg 1", "Msg 2")
        val filteredMessages = listOf("Filtered 1")

        normalMessages.forEachIndexed { index, text ->
            val packet =
                Packet(
                    uuid = 0L,
                    myNodeNum = myNodeNum,
                    port_num = PortNum.TEXT_MESSAGE_APP.value,
                    contact_key = contactKey,
                    received_time = nowMillis + index,
                    read = false,
                    data =
                    DataPacket(
                        to = NodeAddress.ID_BROADCAST,
                        bytes = text.encodeToByteArray().toByteString(),
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                    ),
                    filtered = false,
                )
            packetDao.insert(packet)
        }

        filteredMessages.forEachIndexed { index, text ->
            val packet =
                Packet(
                    uuid = 0L,
                    myNodeNum = myNodeNum,
                    port_num = PortNum.TEXT_MESSAGE_APP.value,
                    contact_key = contactKey,
                    received_time = nowMillis + normalMessages.size + index,
                    read = true,
                    data =
                    DataPacket(
                        to = NodeAddress.ID_BROADCAST,
                        bytes = text.encodeToByteArray().toByteString(),
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                    ),
                    filtered = true,
                )
            packetDao.insert(packet)
        }

        val allMessages = packetDao.getMessagesFrom(contactKey).first()
        assertEquals(normalMessages.size + filteredMessages.size, allMessages.size)

        val includingFiltered = packetDao.getMessagesFrom(contactKey, includeFiltered = true).first()
        assertEquals(normalMessages.size + filteredMessages.size, includingFiltered.size)

        val excludingFiltered = packetDao.getMessagesFrom(contactKey, includeFiltered = false).first()
        assertEquals(normalMessages.size, excludingFiltered.size)
        assertFalse(excludingFiltered.any { it.packet.filtered })
    }

    @Test
    fun testGetPacketsByPacketIdsChunked() = runTest {
        createDb()
        // Regression test for SQLITE_MAX_VARIABLE_NUMBER (999) limit. Inserting >999 packets and
        // looking them up by id must not throw; callers are expected to chunk, and each chunk
        // must return the correct rows.
        val totalPackets = 2000
        val chunkSize = NodeInfoDao.MAX_BIND_PARAMS
        val contactKey = "chunk-test"
        val baseTime = nowMillis
        val packetIds = (1..totalPackets).toList()

        packetIds.forEach { id ->
            packetDao.insert(
                Packet(
                    uuid = 0L,
                    myNodeNum = myNodeNum,
                    port_num = PortNum.TEXT_MESSAGE_APP.value,
                    contact_key = contactKey,
                    received_time = baseTime + id,
                    read = false,
                    data =
                    DataPacket(
                        to = NodeAddress.ID_BROADCAST,
                        bytes = "Chunk $id".encodeToByteArray().toByteString(),
                        dataType = PortNum.TEXT_MESSAGE_APP.value,
                    ),
                    packetId = id,
                ),
            )
        }

        val fetched = packetIds.chunked(chunkSize).flatMap { packetDao.getPacketsByPacketIds(it) }
        assertEquals(totalPackets, fetched.size)
        assertEquals(packetIds.toSet(), fetched.map { it.packet.packetId }.toSet())
    }

    companion object {
        private const val SAMPLE_SIZE = 10

        private val TIMEOUT_ROUTING_ERROR = Routing.Error.TIMEOUT.value
    }
}
