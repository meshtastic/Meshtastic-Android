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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import org.meshtastic.core.database.DatabaseConstants.SQLITE_MAX_BIND_PARAMETERS
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.TracerouteNodePositionEntity
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.TracerouteSnapshotRepository
import org.meshtastic.proto.Position

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class TracerouteSnapshotRepositoryImpl(
    private val dbManager: DatabaseProvider,
    private val dispatchers: CoroutineDispatchers,
) : TracerouteSnapshotRepository {

    override fun getSnapshotPositions(logUuid: String): Flow<Map<Int, Position>> = dbManager
        .observeCurrentDb("TracerouteSnapshotRepository.getSnapshotPositions") {
            it.tracerouteNodePositionDao().getByLogUuid(logUuid)
        }
        .distinctUntilChanged()
        .mapLatest { list -> list.associate { it.nodeNum to it.position } }
        .flowOn(dispatchers.io)
        .conflate()

    override fun getSnapshotPositionsByLog(logUuids: List<String>): Flow<Map<String, Map<Int, Position>>> {
        require(logUuids.size <= SQLITE_MAX_BIND_PARAMETERS) { "Too many traceroute logs for one query" }
        return dbManager
            .observeCurrentDb("TracerouteSnapshotRepository.getSnapshotPositionsByLog") {
                it.tracerouteNodePositionDao().getByLogUuids(logUuids)
            }
            .distinctUntilChanged()
            .mapLatest { list ->
                list.groupBy { it.logUuid }.mapValues { (_, rows) -> rows.associate { it.nodeNum to it.position } }
            }
            .flowOn(dispatchers.io)
            .conflate()
    }

    override suspend fun upsertSnapshotPositions(logUuid: String, requestId: Int, positions: Map<Int, Position>) {
        withContext(dispatchers.io) {
            val entities = positions.map { (nodeNum, position) ->
                TracerouteNodePositionEntity(
                    logUuid = logUuid,
                    requestId = requestId,
                    nodeNum = nodeNum,
                    position = position,
                )
            }
            // Single transactional DAO call — delete + insert is atomic. An authoritative empty result deliberately
            // deletes the previous snapshot instead of retaining stale positions.
            dbManager.withDb { it.tracerouteNodePositionDao().replaceByLogUuid(logUuid, entities) }
        }
    }
}
