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
package org.meshtastic.core.data.datasource

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.NodeWithRelations
import org.meshtastic.core.database.retryOnDbPoolFailure
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.NodeAddress

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SwitchingNodeInfoReadDataSource(private val dbManager: DatabaseProvider) : NodeInfoReadDataSource {

    // These flows back process-lifetime eager StateFlows (NodeRepositoryImpl); retryOnDbPoolFailure keeps them
    // restartable after a pool-wedge failure exhausts observeCurrentDb's in-place recovery budget (#6608).
    override fun myNodeInfoFlow(): Flow<MyNodeEntity?> = dbManager
        .observeCurrentDb("NodeInfoDataSource.myNodeInfoFlow") { db -> db.nodeInfoDao().getMyNodeInfo() }
        .retryOnDbPoolFailure("myNodeInfo")

    override fun nodeDBbyNumFlow(): Flow<Map<Int, NodeWithRelations>> = dbManager
        .observeCurrentDb("NodeInfoDataSource.nodeDBbyNumFlow") { db -> db.nodeInfoDao().nodeDBbyNum() }
        .retryOnDbPoolFailure("nodeDBbyNum")

    override fun getNodesFlow(
        sort: String,
        includeUnknown: Boolean,
        onlyDirect: Boolean,
        lastHeardMin: Int,
    ): Flow<List<NodeWithRelations>> = dbManager
        .observeCurrentDb("NodeInfoDataSource.getNodesFlow") { db ->
            db.nodeInfoDao()
                .getNodes(
                    sort = sort,
                    includeUnknown = includeUnknown,
                    onlyDirect = onlyDirect,
                    lastHeardMin = lastHeardMin,
                )
        }
        .retryOnDbPoolFailure("getNodes")

    override suspend fun getNodesOlderThan(lastHeard: Int): List<NodeEntity> = dbManager.withReadDb {
        it.nodeInfoDao().getNodesOlderThan(lastHeard)
    }

    override suspend fun getUnknownNodes(): List<NodeEntity> = dbManager.withReadDb {
        it.nodeInfoDao().getUnknownNodes()
    }

    override suspend fun getNodeDbSnapshot(): Map<Int, NodeWithRelations> = dbManager.withReadDb {
        it.nodeInfoDao().nodeDBbyNumSnapshot()
    }

    override suspend fun getNodeForSource(userId: String, source: DatabaseSource): NodeWithRelations? =
        dbManager.withReadDb { db ->
            if (db.source != source) return@withReadDb null
            val direct =
                NodeAddress.idToNum(userId)
                    ?.let { db.nodeInfoDao().getNodeByNum(it) }
                    ?.takeIf { it.node.user.id == userId }
            val found =
                direct ?: db.nodeInfoDao().nodeDBbyNumSnapshot().values.firstOrNull { it.node.user.id == userId }
            found?.takeIf { dbManager.currentDb.value.source == source }
        }
}
