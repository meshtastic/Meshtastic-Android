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

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import org.meshtastic.core.database.DatabaseConstants.SQLITE_MAX_BIND_PARAMETERS
import org.meshtastic.core.database.entity.MeshLog
import org.meshtastic.core.database.entity.MeshPacketEntity
import org.meshtastic.core.database.entity.PacketReceptionEntity
import org.meshtastic.core.database.entity.RxSessionEntity

/**
 * The packet log: one [MeshPacketEntity] per packet, one [PacketReceptionEntity] per hearing, one [RxSessionEntity] per
 * connection. It follows the `log` table's off switch, retention and deletes, so it never keeps a packet the user
 * removed from there.
 */
@Dao
@Suppress("TooManyFunctions")
interface PacketLogDao {
    @Insert suspend fun insertSession(session: RxSessionEntity): Long

    /** The stored copy of [startedAt]'s session. A clear or a retention pass may have deleted it mid-connection. */
    @Query("SELECT id FROM rx_session WHERE started_at = :startedAt AND my_node_num = :myNodeNum AND link IS :link")
    suspend fun findSession(startedAt: Long, myNodeNum: Int, link: String?): Long?

    @Insert suspend fun insertSessions(sessions: List<RxSessionEntity>)

    @Insert suspend fun insertPacket(packet: MeshPacketEntity): Long

    @Insert suspend fun insertPackets(packets: List<MeshPacketEntity>)

    @Insert suspend fun insertReception(reception: PacketReceptionEntity)

    @Insert suspend fun insertReceptions(receptions: List<PacketReceptionEntity>)

    @Query("SELECT * FROM rx_session ORDER BY id")
    suspend fun getSessions(): List<RxSessionEntity>

    @Query("SELECT * FROM mesh_packet WHERE id > :afterId ORDER BY id LIMIT :pageSize")
    suspend fun getPacketsAfter(afterId: Long, pageSize: Int): List<MeshPacketEntity>

    @Query("SELECT * FROM packet_reception WHERE id > :afterId ORDER BY id LIMIT :pageSize")
    suspend fun getReceptionsAfter(afterId: Long, pageSize: Int): List<PacketReceptionEntity>

    @Query("SELECT COALESCE(MAX(id), 0) FROM rx_session")
    suspend fun getMaxSessionId(): Long

    @Query("SELECT COALESCE(MAX(id), 0) FROM mesh_packet")
    suspend fun getMaxPacketId(): Long

    @Query("SELECT COALESCE(MAX(id), 0) FROM packet_reception")
    suspend fun getMaxReceptionId(): Long

    /** Clears the packet log; the receptions go with their packets. */
    @Transaction
    suspend fun deleteAll() {
        deleteAllPackets()
        deleteAllSessions()
    }

    @Query("DELETE FROM mesh_packet")
    suspend fun deleteAllPackets()

    @Query("DELETE FROM rx_session")
    suspend fun deleteAllSessions()

    /** Deletes at most [limit] receptions from before [cutoff] and returns how many. */
    @Query(
        """
        DELETE FROM packet_reception WHERE id IN (
            SELECT id FROM packet_reception WHERE received_at < :cutoff LIMIT :limit
        )
        """,
    )
    suspend fun deleteReceptionsOlderThan(cutoff: Long, limit: Int): Int

    /** Deletes at most [limit] packets logged before [cutoff] that no reception is left of, and returns how many. */
    @Query(
        """
        DELETE FROM mesh_packet WHERE id IN (
            SELECT id FROM mesh_packet WHERE logged_at < :cutoff
                AND NOT EXISTS (SELECT 1 FROM packet_reception WHERE mesh_packet_id = mesh_packet.id)
            LIMIT :limit
        )
        """,
    )
    suspend fun deletePacketsOlderThan(cutoff: Long, limit: Int): Int

    /** Deletes the sessions started before [cutoff] that nothing left was sent or received in. */
    @Query(
        """
        DELETE FROM rx_session WHERE started_at < :cutoff
            AND NOT EXISTS (SELECT 1 FROM packet_reception WHERE session_id = rx_session.id)
            AND NOT EXISTS (SELECT 1 FROM mesh_packet WHERE session_id = rx_session.id)
        """,
    )
    suspend fun deleteUnusedSessionsOlderThan(cutoff: Long)

    @Query("SELECT * FROM mesh_packet WHERE from_num = :fromNum AND packet_id = :packetId AND outgoing = 0")
    suspend fun getReceivedPackets(fromNum: Int, packetId: Int): List<MeshPacketEntity>

    @Query("DELETE FROM mesh_packet WHERE from_num = :fromNum AND COALESCE(port_num, 0) = :portNum")
    suspend fun deletePackets(fromNum: Int, portNum: Int)

    /** Deletes the connected node's packets under every number it has had, as `log` keeps them all under one. */
    @Query(
        """
        DELETE FROM mesh_packet WHERE COALESCE(port_num, 0) = :portNum
            AND from_num IN (SELECT 0 UNION ALL SELECT my_node_num FROM rx_session)
        """,
    )
    suspend fun deleteOwnPackets(portNum: Int)

    /**
     * Deletes what the `log` rows [uuids] stand for: the one hearing a received packet's row is of, and the packet once
     * none is left. Call it before deleting those rows.
     */
    @Transaction
    suspend fun deletePacketsOfLogs(uuids: List<String>) {
        uuids.chunked(SQLITE_MAX_BIND_PARAMETERS).forEach { chunk ->
            getLogs(chunk).forEach { log ->
                log.fromRadio.packet?.let {
                    deleteReception(log.received_date, it.from, it.id)
                    deleteReceivedPacketWithoutReceptions(it.from, it.id)
                    if (log.fromNum == MeshLog.NODE_NUM_LOCAL) deleteSentPacket(log.received_date, it.id)
                }
            }
        }
    }

    @Query("SELECT * FROM log WHERE uuid IN (:uuids)")
    suspend fun getLogs(uuids: List<String>): List<MeshLog>

    @Query(
        """
        DELETE FROM packet_reception WHERE received_at = :receivedAt AND mesh_packet_id IN (
            SELECT id FROM mesh_packet WHERE from_num = :fromNum AND packet_id = :packetId
        )
        """,
    )
    suspend fun deleteReception(receivedAt: Long, fromNum: Int, packetId: Int)

    @Query(
        """
        DELETE FROM mesh_packet WHERE from_num = :fromNum AND packet_id = :packetId AND outgoing = 0
            AND NOT EXISTS (SELECT 1 FROM packet_reception WHERE mesh_packet_id = mesh_packet.id)
        """,
    )
    suspend fun deleteReceivedPacketWithoutReceptions(fromNum: Int, packetId: Int)

    @Query("DELETE FROM mesh_packet WHERE logged_at = :loggedAt AND packet_id = :packetId AND outgoing = 1")
    suspend fun deleteSentPacket(loggedAt: Long, packetId: Int)
}
