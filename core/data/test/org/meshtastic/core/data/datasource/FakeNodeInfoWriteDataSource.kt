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

import org.meshtastic.core.database.entity.MetadataEntity
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.model.DatabaseSource

/** Records every write; [backfillFailure] makes the startup name backfill throw. */
@Suppress("TooManyFunctions") // One method per persisted node field, mirroring the interface.
class FakeNodeInfoWriteDataSource : NodeInfoWriteDataSource {
    var backfillFailure: Throwable? = null
    var backfillCount = 0
        private set

    val upsertedNodes = mutableListOf<NodeEntity>()
    val upsertedMetadata = mutableListOf<MetadataEntity>()
    val deletedNodeNums = mutableListOf<Int>()
    val nodeNotes = mutableMapOf<Int, String>()
    val nodeDisplayNames = mutableMapOf<Int, String>()

    override suspend fun upsert(node: NodeEntity) {
        upsertedNodes += node
    }

    /** The source the fake counts as active; tests publish a replacement to model a database switch. */
    var activeSource: DatabaseSource = DatabaseSource()

    /** Every [setFavoriteForSource] call as the node number, flag and captured source. */
    val favoriteWrites = mutableListOf<Triple<Int, Boolean, DatabaseSource>>()

    override suspend fun setFavoriteForSource(num: Int, favorite: Boolean, source: DatabaseSource): Boolean {
        if (source != activeSource) return false
        favoriteWrites += Triple(num, favorite, source)
        return true
    }

    override suspend fun installConfig(mi: MyNodeEntity, nodes: List<NodeEntity>): List<Int> = emptyList()

    override suspend fun clearNodeDB(preserveFavorites: Boolean) = Unit

    override suspend fun clearMyNodeInfo() = Unit

    override suspend fun deleteNodeAndMetadata(num: Int) {
        deletedNodeNums += num
    }

    override suspend fun deleteNodesAndMetadata(nodeNums: List<Int>) {
        deletedNodeNums += nodeNums
    }

    override suspend fun upsert(metadata: MetadataEntity) {
        upsertedMetadata += metadata
    }

    override suspend fun setNodeNotes(num: Int, notes: String) {
        nodeNotes[num] = notes
    }

    override suspend fun setNodeDisplayName(num: Int, displayName: String) {
        nodeDisplayNames[num] = displayName
    }

    override suspend fun markAllHeardOnCurrentLora() = Unit

    override suspend fun updatePowerChannelLabel(num: Int, channelIndex: Int, label: String) = Unit

    override suspend fun backfillDenormalizedNames() {
        backfillCount++
        backfillFailure?.let { throw it }
    }
}
