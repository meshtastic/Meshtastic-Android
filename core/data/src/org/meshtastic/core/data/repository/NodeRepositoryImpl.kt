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

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.data.datasource.NodeInfoReadDataSource
import org.meshtastic.core.data.datasource.NodeInfoWriteDataSource
import org.meshtastic.core.database.entity.MetadataEntity
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.toEntity
import org.meshtastic.core.datastore.LocalStatsDataSource
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.model.matchesSearch
import org.meshtastic.core.model.util.onlineTimeThreshold
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.User

/** Repository for managing node-related data, including hardware info, node database, and identity. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Suppress("TooManyFunctions")
class NodeRepositoryImpl(
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
    private val nodeInfoReadDataSource: NodeInfoReadDataSource,
    private val nodeInfoWriteDataSource: NodeInfoWriteDataSource,
    private val dispatchers: CoroutineDispatchers,
    private val localStatsDataSource: LocalStatsDataSource,
) : NodeRepository {
    /** Hardware info about our local device (can be null if not connected). */
    override val myNodeInfo: StateFlow<MyNodeInfo?> =
        nodeInfoReadDataSource
            .myNodeInfoFlow()
            .map { it?.toMyNodeInfo() }
            .flowOn(dispatchers.io)
            .stateIn(processLifecycle.coroutineScope, SharingStarted.Eagerly, null)

    /** Information about the locally connected node, as seen from the mesh. */
    override val ourNodeInfo: StateFlow<Node?>
        field: MutableStateFlow<Node?> = MutableStateFlow(null)

    /** The unique userId (hex string) of our local node. */
    override val myId: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(null)

    /** The latest local stats telemetry received from the locally connected node. */
    override val localStats: StateFlow<LocalStats> =
        localStatsDataSource.localStatsFlow.stateIn(
            processLifecycle.coroutineScope,
            SharingStarted.Eagerly,
            LocalStats.Builder().build(),
        )

    /** Update the cached local stats telemetry. */
    override fun updateLocalStats(stats: LocalStats) {
        processLifecycle.coroutineScope.launch { localStatsDataSource.setLocalStats(stats) }
    }

    /**
     * The whole node table, our node first and then most recently heard. The one observed copy: every full-list reader
     * shares it, because a second query rebuilds every [Node] again on each write.
     *
     * Not a StateFlow: it holds nothing until the first load, and it re-emits when only the order changed.
     */
    private val allNodes: SharedFlow<List<Node>> =
        nodeInfoReadDataSource
            .nodeDBbyNumFlow()
            .mapLatest { map -> map.values.map { it.toModel() } }
            .flowOn(dispatchers.io)
            .conflate()
            .shareIn(processLifecycle.coroutineScope, SharingStarted.Eagerly, replay = 1)

    /**
     * A reactive map from nodeNum to [Node] objects, representing the entire mesh.
     *
     * `SharingStarted.Eagerly` over the process lifecycle means a terminal upstream failure is unrecoverable for the
     * process — re-navigation cannot restart the sharing coroutine. [NodeInfoReadDataSource] therefore restarts its DB
     * flows after a recoverable Room pool failure, so this upstream never terminates on a pool wedge (#6608).
     */
    override val nodeDBbyNum: StateFlow<Map<Int, Node>> =
        allNodes
            .map { nodes -> nodes.associateBy { it.num } }
            .flowOn(dispatchers.io)
            .stateIn(processLifecycle.coroutineScope, SharingStarted.Eagerly, emptyMap())

    init {
        // Backfill denormalized name columns for existing nodes on startup. A withDb timeout or SQL failure here is
        // reported, not fatal: this scope has no exception handler.
        processLifecycle.coroutineScope.handledLaunch {
            processLifecycle.repeatOnLifecycle(Lifecycle.State.CREATED) {
                withContext(dispatchers.io) { nodeInfoWriteDataSource.backfillDenormalizedNames() }
            }
        }

        // Keep ourNodeInfo and myId correctly updated based on current connection and node DB
        combine(nodeDBbyNum, nodeInfoReadDataSource.myNodeInfoFlow()) { db, info -> info?.myNodeNum?.let { db[it] } }
            .onEach { node ->
                ourNodeInfo.value = node
                myId.value = node?.user?.id
            }
            .launchIn(processLifecycle.coroutineScope)
    }

    /**
     * Returns the node number used for log queries. Maps [nodeNum] to [MeshLog.NODE_NUM_LOCAL] (0) if it is the locally
     * connected node.
     */
    override fun effectiveLogNodeId(nodeNum: Int): Flow<Int> = nodeInfoReadDataSource
        .myNodeInfoFlow()
        .map { info -> if (nodeNum == info?.myNodeNum) MeshLog.NODE_NUM_LOCAL else nodeNum }
        .distinctUntilChanged()

    /** Returns the [Node] associated with a given [userId]. Falls back to a generic node if not found. */
    override fun getNode(userId: String): Node = nodeDBbyNum.value.values.find { it.user.id == userId }
        ?: Node(num = NodeAddress.idToNum(userId) ?: 0, user = getUser(userId))

    override suspend fun getNodeForSource(userId: String, source: DatabaseSource): Node? = withContext(dispatchers.io) {
        nodeInfoReadDataSource.getNodeForSource(userId, source)?.toModel()
    }

    /** Returns the [User] info for a given [nodeNum]. */
    override fun getUser(nodeNum: Int): User = getUser(NodeAddress.numToDefaultId(nodeNum))

    private val last4 = 4

    /** Returns the [User] info for a given [userId]. Falls back to a generic user if not found. */
    override fun getUser(userId: String): User {
        val found = nodeDBbyNum.value.values.find { it.user.id == userId }?.user
        if (found != null && found.long_name.isNotBlank() && found.short_name.isNotBlank()) {
            return found
        }

        val fallbackId = userId.takeLast(last4)
        // Single equality check replaces two NodeAddress.fromString calls — getUser is called per paged contact
        // and per text-message arrival, so the parser allocations add up.
        val isLocal = userId == NodeAddress.ID_LOCAL
        val defaultLong =
            if (isLocal) {
                ourNodeInfo.value?.user?.long_name?.takeIf { it.isNotBlank() } ?: "Local"
            } else {
                "Meshtastic $fallbackId"
            }
        val defaultShort =
            if (isLocal) {
                ourNodeInfo.value?.user?.short_name?.takeIf { it.isNotBlank() } ?: "Local"
            } else {
                fallbackId
            }

        return found
            ?.newBuilder()
            ?.also { wb ->
                wb.long_name = found.long_name.takeIf { it.isNotBlank() } ?: defaultLong
                wb.short_name = found.short_name.takeIf { it.isNotBlank() } ?: defaultShort
            }
            ?.build()
            ?: User.Builder()
                .also { wb ->
                    wb.id = userId
                    wb.long_name = defaultLong
                    wb.short_name = defaultShort
                }
                .build()
    }

    /** Returns a flow of nodes filtered and sorted according to the parameters. */
    override fun getNodes(
        sort: NodeSortOption,
        filter: String,
        includeUnknown: Boolean,
        onlyOnline: Boolean,
        onlyDirect: Boolean,
    ): Flow<List<Node>> {
        val isWholeTable = sort == NodeSortOption.LAST_HEARD && includeUnknown && !onlyOnline && !onlyDirect
        if (isWholeTable && filter.isBlank()) return allNodes
        val nodes =
            if (isWholeTable) {
                allNodes
            } else {
                nodeInfoReadDataSource
                    .getNodesFlow(
                        sort = sort.sqlValue,
                        includeUnknown = includeUnknown,
                        onlyDirect = onlyDirect,
                        lastHeardMin = if (onlyOnline) onlineTimeThreshold() else -1,
                    )
                    .mapLatest { list -> list.map { it.toModel() } }
            }
        return nodes
            .mapLatest { list -> list.filter { node -> node.matchesSearch(filter) } }
            .flowOn(dispatchers.io)
            .conflate()
    }

    /** Upserts a [Node] to the database. */
    override suspend fun upsert(node: Node) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.upsert(node.toEntity()) }

    override suspend fun setFavoriteForSource(nodeNum: Int, favorite: Boolean, source: DatabaseSource): Boolean =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.setFavoriteForSource(nodeNum, favorite, source) }

    /** Installs initial configuration data (local info and remote nodes) into the database. */
    override suspend fun installConfig(mi: MyNodeInfo, nodes: List<Node>): List<Int> = withContext(dispatchers.io) {
        nodeInfoWriteDataSource.installConfig(mi.toEntity(), nodes.map { it.toEntity() })
    }

    /** Deletes all nodes from the database, optionally preserving favorites. */
    override suspend fun clearNodeDB(preserveFavorites: Boolean) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.clearNodeDB(preserveFavorites) }

    /** Clears the local node's connection info. */
    override suspend fun clearMyNodeInfo() = withContext(dispatchers.io) { nodeInfoWriteDataSource.clearMyNodeInfo() }

    /** Deletes a node and its metadata by [num]. */
    override suspend fun deleteNode(num: Int) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.deleteNodeAndMetadata(num) }

    /** Deletes multiple nodes and their metadata. */
    override suspend fun deleteNodes(nodeNums: List<Int>) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.deleteNodesAndMetadata(nodeNums) }

    override suspend fun getNodesOlderThan(lastHeard: Int): List<Node> =
        withContext(dispatchers.io) { nodeInfoReadDataSource.getNodesOlderThan(lastHeard).map { it.toModel() } }

    override suspend fun getUnknownNodes(): List<Node> =
        withContext(dispatchers.io) { nodeInfoReadDataSource.getUnknownNodes().map { it.toModel() } }

    override suspend fun getNodeDbSnapshot(): Map<Int, Node> =
        withContext(dispatchers.io) { nodeInfoReadDataSource.getNodeDbSnapshot().mapValues { (_, it) -> it.toModel() } }

    /** Persists hardware metadata for a node. */
    override suspend fun insertMetadata(nodeNum: Int, metadata: DeviceMetadata) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.upsert(MetadataEntity(nodeNum, metadata)) }

    /**
     * Flow emitting the count of nodes currently considered "online". Counted from [nodeDBbyNum], which already holds
     * the table, so a collector adds no database query.
     */
    override val onlineNodeCount: Flow<Int> =
        nodeDBbyNum.map { map -> map.values.count { it.lastHeard > onlineTimeThreshold() } }.distinctUntilChanged()

    /** Flow emitting the total number of nodes in the database, counted from [nodeDBbyNum]. */
    override val totalNodeCount: Flow<Int> = nodeDBbyNum.map { it.size }.distinctUntilChanged()

    override suspend fun setNodeNotes(num: Int, notes: String) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.setNodeNotes(num, notes) }

    override suspend fun setNodeDisplayName(num: Int, displayName: String) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.setNodeDisplayName(num, displayName) }

    override suspend fun markAllHeardOnCurrentLora() =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.markAllHeardOnCurrentLora() }

    override suspend fun updatePowerChannelLabel(num: Int, channelIndex: Int, label: String) =
        withContext(dispatchers.io) { nodeInfoWriteDataSource.updatePowerChannelLabel(num, channelIndex, label) }

    private fun MyNodeInfo.toEntity() = MyNodeEntity(
        myNodeNum = myNodeNum,
        model = model,
        firmwareVersion = firmwareVersion,
        minAppVersion = minAppVersion,
        hasWifi = hasWifi,
        deviceId = deviceId,
        pioEnv = pioEnv,
    )
}
