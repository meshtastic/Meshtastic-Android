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

import kotlinx.coroutines.flow.Flow
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.DiscoveredNodeEntity
import org.meshtastic.core.database.entity.DiscoveryPresetResultEntity
import org.meshtastic.core.database.entity.DiscoverySessionEntity

/**
 * A switch-aware [DiscoveryDao] that resolves the active database on every call instead of pinning the one that was
 * current at injection time. This is what the graph hands to `DiscoveryRepositoryImpl`, which the discovery ViewModels
 * read through, and to the scan engine and its coordinators; all of them hold it for their whole lifetime:
 * - Flow methods re-latch through [DatabaseProvider.observeCurrentDb], so an open discovery screen follows a device/DB
 *   switch and recovers from a wedged active Room pool.
 * - Suspend methods go through [DatabaseProvider.withDb], so writes register with the cross-transport merge drain
 *   barrier (a mid-scan merge can't snapshot-then-retire the DB underneath an in-flight session write). A callback is
 *   never replayed after it starts, so higher layers must make any retry policy explicit where idempotency is known.
 *
 * `withDb` can return null while no database is available. Collection reads use empty defaults, count reads return
 * zero, and operations that require a created row retain non-null checks so callers cannot proceed with an invalid id.
 */
@Suppress("TooManyFunctions")
class SwitchingDiscoveryDao(private val dbManager: DatabaseProvider) : DiscoveryDao {

    // region Session operations

    override suspend fun insertSession(session: DiscoverySessionEntity): Long =
        checkNotNull(dbManager.withDb { it.discoveryDao().insertSession(session) })

    override suspend fun updateSession(session: DiscoverySessionEntity) {
        dbManager.withDb { it.discoveryDao().updateSession(session) }
    }

    override fun getAllSessions(): Flow<List<DiscoverySessionEntity>> =
        dbManager.observeCurrentDb("DiscoveryDao.getAllSessions") { it.discoveryDao().getAllSessions() }

    override suspend fun getAllSessionsSnapshot(): List<DiscoverySessionEntity> =
        dbManager.withDb { it.discoveryDao().getAllSessionsSnapshot() }.orEmpty()

    override suspend fun getSession(sessionId: Long): DiscoverySessionEntity? = dbManager.withDb {
        it.discoveryDao().getSession(sessionId)
    }

    override suspend fun countSessionsForDevice(sessionId: Long, deviceAddress: String): Int =
        dbManager.withDb { it.discoveryDao().countSessionsForDevice(sessionId, deviceAddress) } ?: 0

    override suspend fun updateSessionCompletionStatus(sessionId: Long, status: String): Int =
        dbManager.withDb { it.discoveryDao().updateSessionCompletionStatus(sessionId, status) } ?: 0

    override suspend fun updateSessionAggregates(
        sessionId: Long,
        totalUniqueNodes: Int,
        totalDwellSeconds: Long,
        totalMessages: Int,
        totalSensorPackets: Int,
        furthestNodeDistance: Double,
        avgChannelUtilization: Double,
    ) {
        dbManager.withDb {
            it.discoveryDao()
                .updateSessionAggregates(
                    sessionId,
                    totalUniqueNodes,
                    totalDwellSeconds,
                    totalMessages,
                    totalSensorPackets,
                    furthestNodeDistance,
                    avgChannelUtilization,
                )
        }
    }

    override suspend fun updateRecoverableSessionCompletionStatus(sessionId: Long, status: String): Int =
        dbManager.withDb { it.discoveryDao().updateRecoverableSessionCompletionStatus(sessionId, status) } ?: 0

    override fun getSessionFlow(sessionId: Long): Flow<DiscoverySessionEntity?> =
        dbManager.observeCurrentDb("DiscoveryDao.getSessionFlow") { it.discoveryDao().getSessionFlow(sessionId) }

    override suspend fun deleteSession(sessionId: Long) {
        dbManager.withDb { it.discoveryDao().deleteSession(sessionId) }
    }

    override suspend fun markInterruptedSessions() {
        dbManager.withDb { it.discoveryDao().markInterruptedSessions() }
    }

    override suspend fun getInterruptedSession(deviceAddress: String): DiscoverySessionEntity? = dbManager.withDb {
        it.discoveryDao().getInterruptedSession(deviceAddress)
    }

    // endregion

    // region Preset result operations

    override suspend fun insertPresetResult(result: DiscoveryPresetResultEntity): Long =
        checkNotNull(dbManager.withDb { it.discoveryDao().insertPresetResult(result) })

    /**
     * One resolution, one transaction. Inheriting [DiscoveryDao]'s default body here would issue a separate [withDb]
     * per statement and reintroduce the switch window the transaction exists to close.
     */
    override suspend fun insertDwellIfSessionExists(
        result: DiscoveryPresetResultEntity,
        nodes: List<DiscoveredNodeEntity>,
        deviceAddress: String,
    ): Long? = dbManager.withDb { it.discoveryDao().insertDwellIfSessionExists(result, nodes, deviceAddress) }

    override suspend fun updatePresetResult(result: DiscoveryPresetResultEntity) {
        dbManager.withDb { it.discoveryDao().updatePresetResult(result) }
    }

    override suspend fun getPresetResults(sessionId: Long): List<DiscoveryPresetResultEntity> =
        dbManager.withDb { it.discoveryDao().getPresetResults(sessionId) }.orEmpty()

    override fun getPresetResultsFlow(sessionId: Long): Flow<List<DiscoveryPresetResultEntity>> =
        dbManager.observeCurrentDb("DiscoveryDao.getPresetResultsFlow") {
            it.discoveryDao().getPresetResultsFlow(sessionId)
        }

    // endregion

    // region Discovered node operations

    override suspend fun insertDiscoveredNode(node: DiscoveredNodeEntity): Long =
        checkNotNull(dbManager.withDb { it.discoveryDao().insertDiscoveredNode(node) })

    override suspend fun insertDiscoveredNodes(nodes: List<DiscoveredNodeEntity>) {
        dbManager.withDb { it.discoveryDao().insertDiscoveredNodes(nodes) }
    }

    override suspend fun updateDiscoveredNode(node: DiscoveredNodeEntity) {
        dbManager.withDb { it.discoveryDao().updateDiscoveredNode(node) }
    }

    override suspend fun getDiscoveredNodes(presetResultId: Long): List<DiscoveredNodeEntity> =
        dbManager.withDb { it.discoveryDao().getDiscoveredNodes(presetResultId) }.orEmpty()

    override fun getDiscoveredNodesFlow(presetResultId: Long): Flow<List<DiscoveredNodeEntity>> =
        dbManager.observeCurrentDb("DiscoveryDao.getDiscoveredNodesFlow") {
            it.discoveryDao().getDiscoveredNodesFlow(presetResultId)
        }

    override suspend fun getDiscoveredNodesForPresetResults(presetResultIds: List<Long>): List<DiscoveredNodeEntity> =
        dbManager.withDb { it.discoveryDao().getDiscoveredNodesForPresetResults(presetResultIds) }.orEmpty()

    override suspend fun getUniqueNodeNums(sessionId: Long): List<Long> =
        dbManager.withDb { it.discoveryDao().getUniqueNodeNums(sessionId) }.orEmpty()

    // endregion

    // region Aggregate queries

    override suspend fun getUniqueNodeCount(sessionId: Long): Int =
        dbManager.withDb { it.discoveryDao().getUniqueNodeCount(sessionId) } ?: 0

    override suspend fun getMaxDistance(sessionId: Long): Double? = dbManager.withDb {
        it.discoveryDao().getMaxDistance(sessionId)
    }

    override suspend fun getSessionWithResults(sessionId: Long): DiscoverySessionEntity? = dbManager.withDb {
        it.discoveryDao().getSessionWithResults(sessionId)
    }

    // endregion
}
