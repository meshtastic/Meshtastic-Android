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

@Suppress("TooManyFunctions") // One method per persisted node field; the count tracks the schema.
interface NodeInfoWriteDataSource {
    suspend fun upsert(node: NodeEntity)

    /**
     * Sets [num]'s favorite flag only while [source] still owns the selected database, returning false without writing
     * when the source is superseded or the node is not stored.
     */
    suspend fun setFavoriteForSource(num: Int, favorite: Boolean, source: DatabaseSource): Boolean

    /** @return node numbers removed by identity migration (see `NodeInfoDao.installConfig`). */
    suspend fun installConfig(mi: MyNodeEntity, nodes: List<NodeEntity>): List<Int>

    suspend fun clearNodeDB(preserveFavorites: Boolean)

    suspend fun clearMyNodeInfo()

    suspend fun deleteNodeAndMetadata(num: Int)

    suspend fun deleteNodesAndMetadata(nodeNums: List<Int>)

    suspend fun upsert(metadata: MetadataEntity)

    suspend fun setNodeNotes(num: Int, notes: String)

    suspend fun setNodeDisplayName(num: Int, displayName: String)

    suspend fun markAllHeardOnCurrentLora()

    suspend fun updatePowerChannelLabel(num: Int, channelIndex: Int, label: String)

    suspend fun backfillDenormalizedNames()
}
