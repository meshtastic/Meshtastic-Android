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
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.NodeWithRelations
import org.meshtastic.core.model.DatabaseSource

interface NodeInfoReadDataSource {
    fun myNodeInfoFlow(): Flow<MyNodeEntity?>

    fun nodeDBbyNumFlow(): Flow<Map<Int, NodeWithRelations>>

    fun getNodesFlow(
        sort: String,
        includeUnknown: Boolean,
        onlyDirect: Boolean,
        lastHeardMin: Int,
    ): Flow<List<NodeWithRelations>>

    suspend fun getNodesOlderThan(lastHeard: Int): List<NodeEntity>

    suspend fun getUnknownNodes(): List<NodeEntity>

    /**
     * One-shot snapshot of every node row in the currently selected database. Bypasses the process-wide
     * [nodeDBbyNumFlow] cache so callers see the live DB state at invocation time rather than a `stateIn` value that
     * may belong to a previous transport.
     */
    suspend fun getNodeDbSnapshot(): Map<Int, NodeWithRelations>

    /**
     * Reads one node by its user id only while [source] still owns the selected database, returning null when the
     * source is superseded or the node is not stored. A replacement database's node with the same user id is never
     * returned.
     */
    suspend fun getNodeForSource(userId: String, source: DatabaseSource): NodeWithRelations?
}
