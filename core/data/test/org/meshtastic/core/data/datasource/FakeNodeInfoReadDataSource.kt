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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.NodeWithRelations
import org.meshtastic.core.model.DatabaseSource

/**
 * [NodeInfoReadDataSource] backed by [myNodeInfo] and [nodeDb]; the filtered node lists and the cleanup queries are
 * empty.
 */
class FakeNodeInfoReadDataSource : NodeInfoReadDataSource {
    val myNodeInfo = MutableStateFlow<MyNodeEntity?>(null)
    val nodeDb = MutableStateFlow<Map<Int, NodeWithRelations>>(emptyMap())

    /** How many times a filtered or sorted node query was requested. */
    var getNodesQueries = 0
        private set

    override fun myNodeInfoFlow(): Flow<MyNodeEntity?> = myNodeInfo

    override fun nodeDBbyNumFlow(): Flow<Map<Int, NodeWithRelations>> = nodeDb

    override fun getNodesFlow(
        sort: String,
        includeUnknown: Boolean,
        onlyDirect: Boolean,
        lastHeardMin: Int,
    ): Flow<List<NodeWithRelations>> {
        getNodesQueries++
        return MutableStateFlow(emptyList())
    }

    override suspend fun getNodesOlderThan(lastHeard: Int): List<NodeEntity> = emptyList()

    override suspend fun getUnknownNodes(): List<NodeEntity> = emptyList()

    override suspend fun getNodeDbSnapshot(): Map<Int, NodeWithRelations> = nodeDb.value

    /** The source the fake counts as active; tests publish a replacement to model a database switch. */
    var activeSource: DatabaseSource = DatabaseSource()

    override suspend fun getNodeForSource(userId: String, source: DatabaseSource): NodeWithRelations? {
        if (source != activeSource) return null
        return nodeDb.value.values.firstOrNull { it.node.user.id == userId }
    }
}
