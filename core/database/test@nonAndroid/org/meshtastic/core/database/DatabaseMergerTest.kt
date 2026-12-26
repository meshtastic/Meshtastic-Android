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
package org.meshtastic.core.database

import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.database.entity.ContactSettings
import org.meshtastic.core.database.entity.DiscoveredNodeEntity
import org.meshtastic.core.database.entity.DiscoveryPresetResultEntity
import org.meshtastic.core.database.entity.DiscoverySessionEntity
import org.meshtastic.core.database.entity.MeshLog
import org.meshtastic.core.database.entity.MeshPacketEntity
import org.meshtastic.core.database.entity.MetadataEntity
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.Packet
import org.meshtastic.core.database.entity.PacketReceptionEntity
import org.meshtastic.core.database.entity.ReactionEntity
import org.meshtastic.core.database.entity.RxSessionEntity
import org.meshtastic.core.database.entity.SignalSampleEntity
import org.meshtastic.core.database.entity.SignalSurveySessionEntity
import org.meshtastic.core.database.entity.TracerouteNodePositionEntity
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.User
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Verifies [DatabaseMerger] folds a secondary transport's DB into the canonical one for the same node: message history
 * combines with fresh non-colliding ids and stays searchable, node notes are preserved without clobbering, and
 * reactions dedupe on their composite key. This is the data-integrity path for cross-transport DB unification.
 */
class DatabaseMergerTest {

    // Same physical node reached over two transports → same myNodeNum in both DBs.
    private val nodeNum = 0x1234

    // The source DB's file name — the key under which a completed merge is recorded in `dest`.
    private val sourceName = "meshtastic_database_source"

    private val source: MeshtasticDatabase = getInMemoryDatabaseBuilder().build()
    private val dest: MeshtasticDatabase = getInMemoryDatabaseBuilder().build()

    @AfterTest
    fun tearDown() {
        source.close()
        dest.close()
    }

    private fun myNode() = MyNodeEntity(
        myNodeNum = nodeNum,
        model = "TBEAM",
        firmwareVersion = "2.5.0",
        minAppVersion = 1,
        hasWifi = false,
    )

    private fun textPacket(contact: String, text: String, time: Long) = Packet(
        uuid = 0L, // auto-generated
        myNodeNum = nodeNum,
        port_num = PortNum.TEXT_MESSAGE_APP.value,
        contact_key = contact,
        received_time = time,
        read = true,
        data =
        DataPacket(
            to = NodeAddress.ID_BROADCAST,
            bytes = text.encodeToByteArray().toByteString(),
            dataType = PortNum.TEXT_MESSAGE_APP.value,
        ),
        messageText = text, // FTS indexes this column
    )

    private fun node(num: Int, notes: String = "", displayName: String = "") = NodeEntity(
        num = num,
        user =
        User.Builder()
            .also { wb ->
                wb.id = "!$num"
                wb.long_name = "Node $num"
                wb.hw_model = HardwareModel.TBEAM
            }
            .build(),
        notes = notes,
        displayName = displayName,
    )

    private fun logEntry(uuid: String, portNum: Int, time: Long) = MeshLog(
        uuid = uuid,
        message_type = "Packet",
        received_date = time,
        raw_message = "",
        fromNum = 30,
        portNum = portNum,
    )

    @Test
    fun mergeFoldsSecondaryTransportIntoCanonical() = runTest {
        // Canonical (dest): one message, a noted node (#10), an un-noted node (#20), a contact setting, a reaction.
        dest.nodeInfoDao().setMyNodeInfo(myNode())
        dest.packetDao().insert(textPacket("0!broadcast", "destmsg", time = 100))
        dest.nodeInfoDao().upsert(node(10, notes = "keep me"))
        dest.nodeInfoDao().upsert(node(20)) // no notes yet
        dest.nodeInfoDao().upsert(node(50, displayName = "dest name"))
        dest.nodeInfoDao().upsert(node(60))
        dest.packetDao().upsertContactSettings(listOf(ContactSettings(contact_key = "0!broadcast", muteUntil = 999)))
        dest
            .packetDao()
            .insert(ReactionEntity(myNodeNum = nodeNum, replyId = 1, userId = "!u", emoji = "👍", timestamp = 1))
        dest.meshLogDao().insert(logEntry("destlog", PortNum.TELEMETRY_APP.value, time = 50))
        dest
            .nodeInfoDao()
            .upsert(
                MetadataEntity(num = 10, proto = DeviceMetadata.Builder().build(), timestamp = 1000),
            ) // newer than src

        // Secondary (source): two messages, notes for #20 (dest blank → fill) and a source-only node (#30 → insert),
        // the same reaction (dedupe) plus a new one, and a conflicting contact setting (dest's must win).
        source.nodeInfoDao().setMyNodeInfo(myNode())
        source.packetDao().insert(textPacket("0!broadcast", "srcmsgone", time = 200))
        source.packetDao().insert(textPacket("0!broadcast", "srcmsgtwo", time = 300))
        source.nodeInfoDao().upsert(node(20, notes = "src note"))
        source.nodeInfoDao().upsert(node(30, notes = "src-only note"))
        source.nodeInfoDao().upsert(node(50, displayName = "src name"))
        source.nodeInfoDao().upsert(node(60, displayName = "src name"))
        source.packetDao().upsertContactSettings(listOf(ContactSettings(contact_key = "0!broadcast", muteUntil = 1)))
        source
            .packetDao()
            .insert(ReactionEntity(myNodeNum = nodeNum, replyId = 1, userId = "!u", emoji = "👍", timestamp = 1))
        source
            .packetDao()
            .insert(ReactionEntity(myNodeNum = nodeNum, replyId = 1, userId = "!v", emoji = "❤️", timestamp = 2))
        // Telemetry + position history (audit log) plus a traceroute position referencing a log entry.
        source.meshLogDao().insert(logEntry("srctelemetry", PortNum.TELEMETRY_APP.value, time = 200))
        source.meshLogDao().insert(logEntry("srcposition", PortNum.POSITION_APP.value, time = 210))
        source
            .tracerouteNodePositionDao()
            .insertAll(
                listOf(
                    TracerouteNodePositionEntity(
                        logUuid = "srcposition",
                        requestId = 7,
                        nodeNum = 30,
                        position = Position.Builder().build(),
                    ),
                ),
            )
        source.nodeInfoDao().upsert(node(40)) // source-only node, no notes → still brought over
        source
            .nodeInfoDao()
            .upsert(
                MetadataEntity(num = 10, proto = DeviceMetadata.Builder().build(), timestamp = 500),
            ) // older → dest wins
        source
            .nodeInfoDao()
            .upsert(
                MetadataEntity(num = 30, proto = DeviceMetadata.Builder().build(), timestamp = 500),
            ) // dest lacks → added
        val srcSession =
            source
                .discoveryDao()
                .insertSession(
                    DiscoverySessionEntity(timestamp = 1, presetsScanned = "LongFast", homePreset = "LongFast"),
                )
        val srcPreset =
            source
                .discoveryDao()
                .insertPresetResult(DiscoveryPresetResultEntity(sessionId = srcSession, presetName = "LongFast"))
        source
            .discoveryDao()
            .insertDiscoveredNodes(listOf(DiscoveredNodeEntity(presetResultId = srcPreset, nodeNum = 30L)))
        // Both sides hold a survey session with the same id, so the source's is re-keyed and its reading follows it.
        val srcSurvey =
            source.signalSampleDao().insertSession(SignalSurveySessionEntity(startedAt = 5, modemPreset = "LONG_FAST"))
        val dstSurvey = dest.signalSampleDao().insertSession(SignalSurveySessionEntity(startedAt = 6))
        val reading =
            SignalSampleEntity(
                sessionId = srcSurvey,
                time = 5,
                latitude = 1.0,
                longitude = 2.0,
                fromNum = 30,
                rssi = -90,
                direct = true,
            )
        source.signalSampleDao().insert(reading)
        dest.signalSampleDao().insert(reading.copy(sessionId = dstSurvey, time = 6, rssi = -100))

        DatabaseMerger.merge(source, dest, sourceName)

        // Survey sessions from both transports are kept, each still holding its own reading.
        val surveys = dest.signalSampleDao().getAllSessions().sortedBy { it.startedAt }
        assertEquals(listOf<String?>("LONG_FAST", null), surveys.map { it.modemPreset })
        assertEquals(2, surveys.map { it.id }.toSet().size)
        assertEquals(listOf(-90), dest.signalSampleDao().getSamples(surveys[0].id).map { it.rssi })
        assertEquals(listOf(-100), dest.signalSampleDao().getSamples(surveys[1].id).map { it.rssi })

        // Packets: 1 + 2, with fresh distinct non-zero uuids (no collision with dest's existing uuid).
        val packets = dest.packetDao().getAllPacketsSnapshot()
        assertEquals(3, packets.size, "all messages combined")
        assertEquals(3, packets.map { it.uuid }.toSet().size, "uuids are unique")
        assertTrue(packets.none { it.uuid == 0L }, "every merged packet got a real id")

        // Merged messages remain searchable via the rebuilt FTS index.
        assertEquals(1, dest.packetDao().searchMessages("srcmsgone").size, "copied message is searchable")

        // Node notes: dest's existing note kept, blank note filled from source, source-only node brought over.
        assertEquals("keep me", dest.nodeInfoDao().getNodeByNum(10)?.node?.notes)
        assertEquals("src note", dest.nodeInfoDao().getNodeByNum(20)?.node?.notes)
        assertNotNull(dest.nodeInfoDao().getNodeByNum(30), "source-only noted node inserted")

        // Display names follow the same rule: dest's kept, blank filled from source.
        assertEquals("dest name", dest.nodeInfoDao().getNodeByNum(50)?.node?.displayName)
        assertEquals("src name", dest.nodeInfoDao().getNodeByNum(60)?.node?.displayName)

        // Reactions dedupe on composite PK: R1 (already in dest) + R2 (new) = 2.
        assertEquals(2, dest.packetDao().getAllReactionsSnapshot().size)

        // Contact settings: destination's value wins on conflict (IGNORE), never overwritten.
        assertEquals(
            999,
            dest.packetDao().getAllContactSettingsSnapshot().first { it.contact_key == "0!broadcast" }.muteUntil,
        )

        // Telemetry/position history lives in the audit log: both transports' entries combine, and traceroute
        // positions come along with their (now-present) parent log rows.
        assertEquals(3, dest.meshLogDao().getAllLogsSnapshot().size, "log history from both transports combined")
        assertEquals(1, dest.tracerouteNodePositionDao().getAllSnapshot().size, "traceroute positions merged")

        // Source-only nodes are brought over even without notes.
        assertNotNull(dest.nodeInfoDao().getNodeByNum(40), "source-only node brought over")

        // Metadata: newest timestamp wins on overlap, source-only rows added.
        val metadata = dest.nodeInfoDao().getAllMetadataSnapshot().associateBy { it.num }
        assertEquals(1000, metadata[10]?.timestamp, "dest's newer metadata kept")
        assertNotNull(metadata[30], "source-only metadata inserted")

        // Discovery: the session → preset → node chain is appended with rewired foreign keys.
        val sessions = dest.discoveryDao().getAllSessionsSnapshot()
        assertEquals(1, sessions.size, "discovery session appended")
        val presets = dest.discoveryDao().getPresetResults(sessions.first().id)
        assertEquals(1, presets.size, "preset appended under rewired session id")
        assertEquals(
            1,
            dest.discoveryDao().getDiscoveredNodes(presets.first().id).size,
            "node appended under rewired preset id",
        )
    }

    @Test
    fun staleAssociationAtCommitRollsBackEntireMerge() = runTest {
        source.nodeInfoDao().setMyNodeInfo(myNode())
        source.packetDao().insert(textPacket("0!broadcast", "must-not-commit", time = 200))

        var authorityChecks = 0
        assertFailsWith<StaleAssociationException> {
            DatabaseMerger.merge(
                source = source,
                dest = dest,
                sourceName = sourceName,
                isAssociationActive = { authorityChecks++ == 0 },
            )
        }

        assertEquals(2, authorityChecks, "authority is revalidated immediately before commit")
        assertTrue(dest.packetDao().getAllPacketsSnapshot().isEmpty(), "stale merge writes must roll back")
        assertTrue(!dest.mergeMarkerDao().isMerged(sourceName), "stale merge marker must roll back")
    }

    @Test
    fun alreadyMergedPathRechecksAssociationAuthority() = runTest {
        DatabaseMerger.merge(source, dest, sourceName)
        var authorityChecks = 0

        assertFailsWith<StaleAssociationException> {
            DatabaseMerger.merge(
                source = source,
                dest = dest,
                sourceName = sourceName,
                isAssociationActive = { authorityChecks++ == 0 },
            )
        }

        assertEquals(2, authorityChecks, "already-merged path must revalidate authority before returning")
    }

    /**
     * Regression for #6230: a crash after the merge transaction commits but before the address alias is persisted
     * re-runs [DatabaseMerger.merge] on the next connection. The non-idempotent tables (packets, discovery) must not be
     * duplicated. The durable per-source merge marker, written inside the merge transaction, makes the second merge a
     * no-op.
     */
    @Test
    fun mergeIsIdempotentAcrossRetry() = runTest {
        source.nodeInfoDao().setMyNodeInfo(myNode())
        source.packetDao().insert(textPacket("0!broadcast", "srcmsgone", time = 200))
        source.packetDao().insert(textPacket("0!broadcast", "srcmsgtwo", time = 300))
        val srcSession =
            source
                .discoveryDao()
                .insertSession(
                    DiscoverySessionEntity(timestamp = 1, presetsScanned = "LongFast", homePreset = "LongFast"),
                )
        val srcPreset =
            source
                .discoveryDao()
                .insertPresetResult(DiscoveryPresetResultEntity(sessionId = srcSession, presetName = "LongFast"))
        source
            .discoveryDao()
            .insertDiscoveredNodes(listOf(DiscoveredNodeEntity(presetResultId = srcPreset, nodeNum = 30L)))

        DatabaseMerger.merge(source, dest, sourceName)

        val packetsAfterFirst = dest.packetDao().getAllPacketsSnapshot().size
        val sessionsAfterFirst = dest.discoveryDao().getAllSessionsSnapshot().size
        assertEquals(2, packetsAfterFirst, "both source packets merged once")
        assertEquals(1, sessionsAfterFirst, "source discovery session merged once")

        // Simulate the crash-window retry: same source folded into the same dest again.
        DatabaseMerger.merge(source, dest, sourceName)

        assertEquals(
            packetsAfterFirst,
            dest.packetDao().getAllPacketsSnapshot().size,
            "packets not duplicated on retry",
        )
        assertEquals(
            sessionsAfterFirst,
            dest.discoveryDao().getAllSessionsSnapshot().size,
            "discovery sessions not duplicated on retry",
        )
    }

    /** Both databases number their packet log from 1, so a merge that kept or reused ids would cross the links. */
    @Test
    fun mergeKeepsEachPacketWithItsOwnReceptionsAndSession() = runTest {
        storePacketLog(dest, link = "BLUETOOTH", packetIds = listOf(10, 11))
        storePacketLog(source, link = "TCP", packetIds = List(PACKETS_OVER_ONE_PAGE) { 1000 + it })
        listOf(dest, source).forEach { db ->
            val dao = db.packetLogDao()
            dao.insertPacket(dao.getPacketsAfter(0, 1).single().copy(id = 0, sessionId = 1, outgoing = true))
        }
        val before = packetLogLinks(dest) + packetLogLinks(source)

        DatabaseMerger.merge(source, dest, sourceName)

        assertEquals(before, packetLogLinks(dest))
        assertEquals(listOf("BLUETOOTH", "TCP"), sentPacketLinks(dest))
    }

    /** One session whose packets each have two receptions, the second heard over a relay. */
    private suspend fun storePacketLog(db: MeshtasticDatabase, link: String, packetIds: List<Int>) {
        val dao = db.packetLogDao()
        val session = dao.insertSession(RxSessionEntity(0, 1, link, nodeNum, firmwareVersion = null, appVersion = "1"))
        packetIds.forEach { packetId ->
            val packet =
                dao.insertPacket(
                    MeshPacketEntity(
                        loggedAt = 1,
                        sessionId = null,
                        outgoing = false,
                        fromNum = 30,
                        toNum = -1,
                        packetId = packetId,
                        portNum = PortNum.TEXT_MESSAGE_APP.value,
                        channel = 0,
                        hopStart = 3,
                        wantAck = false,
                        wantResponse = false,
                        pkiEncrypted = false,
                        priority = 0,
                        requestId = 0,
                        data = Data.Builder().build(),
                    ),
                )
            dao.insertReceptions(
                listOf(0, packetId).map { relay ->
                    PacketReceptionEntity(
                        meshPacketId = packet,
                        sessionId = session,
                        sequence = 0,
                        receivedAt = 1,
                        rxTime = null,
                        snr = null,
                        rssi = null,
                        hopLimit = 3,
                        relayNode = relay,
                        nextHop = 0,
                        transport = 0,
                        viaMqtt = false,
                        isReplay = false,
                    )
                },
            )
        }
    }

    private suspend fun sentPacketLinks(db: MeshtasticDatabase): List<String?> {
        val links = db.packetLogDao().getSessions().associate { it.id to it.link }
        return db.packetLogDao().getPacketsAfter(0, Int.MAX_VALUE).filter { it.outgoing }.map { links[it.sessionId] }
    }

    /** Every reception as the link it came in on, the packet it is of and the relay it was heard from. */
    private suspend fun packetLogLinks(db: MeshtasticDatabase): List<Triple<String?, Int, Int>> {
        val dao = db.packetLogDao()
        val links = dao.getSessions().associate { it.id to it.link }
        val packetIds = dao.getPacketsAfter(0, Int.MAX_VALUE).associate { it.id to it.packetId }
        return dao.getReceptionsAfter(0, Int.MAX_VALUE).map {
            Triple(links.getValue(it.sessionId), packetIds.getValue(it.meshPacketId), it.relayNode)
        }
    }

    private companion object {
        const val PACKETS_OVER_ONE_PAGE = 501
    }
}
