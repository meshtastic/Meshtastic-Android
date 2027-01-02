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
package org.meshtastic.core.testing.node

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.mergePowerChannelLabel
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.User

/**
 * A test double for [NodeRepository] that provides an in-memory implementation.
 *
 * Tracks node operations and exposes mutable state for assertions in tests.
 *
 * Example:
 * ```kotlin
 * val nodeRepository = FakeNodeRepository()
 * nodeRepository.setNodes(TestDataFactory.createTestNodes(3))
 * assertEquals(3, nodeRepository.nodeDBbyNum.value.size)
 * ```
 */
@Suppress("TooManyFunctions")
class FakeNodeRepository :
    BaseFake(),
    NodeRepository {

    private val _myNodeInfo = mutableStateFlow<MyNodeInfo?>(null)
    override val myNodeInfo: StateFlow<MyNodeInfo?> = _myNodeInfo

    private val _ourNodeInfo = mutableStateFlow<Node?>(null)
    override val ourNodeInfo: StateFlow<Node?> = _ourNodeInfo

    private val _myId = mutableStateFlow<String?>(null)
    override val myId: StateFlow<String?> = _myId

    private val _localStats = mutableStateFlow(LocalStats.Builder().build())
    override val localStats: StateFlow<LocalStats> = _localStats

    private val _nodeDBbyNum = mutableStateFlow<Map<Int, Node>>(emptyMap())
    override val nodeDBbyNum: StateFlow<Map<Int, Node>> = _nodeDBbyNum

    /** The token standing in for the active database for source-bound reads and writes. */
    private val nodeSource = mutableStateFlow(DatabaseSource())

    /** Simulates the active node database moving. */
    fun publishSource(source: DatabaseSource) {
        nodeSource.value = source
    }

    /** Runs inside [getNodeForSource] before admission, so a test can switch the database or session mid-lookup. */
    var onGetNodeForSource: suspend (String, DatabaseSource) -> Unit = { _, _ -> }

    /** Runs inside [setFavoriteForSource] before admission, so a test can switch the database mid-write. */
    var onSetFavoriteForSource: suspend (Int, Boolean, DatabaseSource) -> Unit = { _, _, _ -> }

    private val countsOverride = mutableStateFlow<Pair<Int, Int>?>(null)

    /** Both counts follow the node map's size until [setNodeCounts] pins them. */
    override val onlineNodeCount: Flow<Int> = combine(_nodeDBbyNum, countsOverride) { db, o -> o?.first ?: db.size }
    override val totalNodeCount: Flow<Int> = combine(_nodeDBbyNum, countsOverride) { db, o -> o?.second ?: db.size }

    /** Every node passed to [upsert], in call order. */
    val upserted = mutableListOf<Node>()

    /** Runs at the start of every [upsert], before the node is stored, so a test can hold or fail the write. */
    var onUpsert: suspend (Node) -> Unit = {}

    /** Every node number passed to [deleteNode] or [deleteNodes], in call order. */
    val deletedNodeNums = mutableListOf<Int>()

    /** Every [insertMetadata] call, in order, whether or not the node exists. */
    val insertedMetadata = mutableListOf<Pair<Int, DeviceMetadata>>()

    /** Every [installConfig] call, in order. */
    val installedConfigs = mutableListOf<Pair<MyNodeInfo, List<Node>>>()

    /** Runs in every [installConfig] before the state is replaced; its result is returned. May suspend or throw. */
    var onInstallConfig: suspend (MyNodeInfo, List<Node>) -> List<Int> = { _, _ -> emptyList() }

    /** Number of [markAllHeardOnCurrentLora] calls. */
    var markAllHeardCount = 0
        private set

    /** Every [setNodeDisplayName] call, in order, including ones that then fail. */
    val displayNameSets = mutableListOf<Pair<Int, String>>()

    /** Thrown by [setNodeDisplayName], when set. */
    var setNodeDisplayNameFailure: Exception? = null

    /** Replaces [getNodeDbSnapshot] when set, for tests where the snapshot and [nodeDBbyNum] differ. */
    var nodeDbSnapshotProvider: (suspend () -> Map<Int, Node>)? = null

    init {
        registerResetAction {
            upserted.clear()
            onUpsert = {}
            deletedNodeNums.clear()
            insertedMetadata.clear()
            installedConfigs.clear()
            onInstallConfig = { _, _ -> emptyList() }
            markAllHeardCount = 0
            displayNameSets.clear()
            setNodeDisplayNameFailure = null
            nodeDbSnapshotProvider = null
            onMyNodeInfoSet = null
            onGetNodeForSource = { _, _ -> }
            onSetFavoriteForSource = { _, _, _ -> }
        }
    }

    override fun updateLocalStats(stats: LocalStats) {
        _localStats.value = stats
    }

    override fun effectiveLogNodeId(nodeNum: Int): Flow<Int> = MutableStateFlow(0)

    override fun getNode(userId: String): Node = _nodeDBbyNum.value.values.find { it.user.id == userId }
        ?: Node(num = 0, user = User.Builder().also { wb -> wb.id = userId }.build())

    override suspend fun getNodeForSource(userId: String, source: DatabaseSource): Node? {
        onGetNodeForSource(userId, source)
        if (source != nodeSource.value) return null
        return _nodeDBbyNum.value.values.find { it.user.id == userId }
    }

    override fun getUser(nodeNum: Int): User = _nodeDBbyNum.value[nodeNum]?.user ?: User.Builder().build()

    override fun getUser(userId: String): User =
        _nodeDBbyNum.value.values.find { it.user.id == userId }?.user ?: User.Builder().build()

    override fun getNodes(
        sort: NodeSortOption,
        filter: String,
        includeUnknown: Boolean,
        onlyOnline: Boolean,
        onlyDirect: Boolean,
    ): Flow<List<Node>> = _nodeDBbyNum.map { db ->
        db.values
            .asSequence()
            .filter { filterNode(it, filter, includeUnknown, onlyOnline, onlyDirect) }
            .toList()
            .let { nodes ->
                when (sort) {
                    NodeSortOption.ALPHABETICAL -> nodes.sortedBy { it.effectiveLongName.lowercase() }

                    NodeSortOption.LAST_HEARD -> nodes.sortedByDescending { it.lastHeard }

                    NodeSortOption.DISTANCE -> nodes.sortedBy { it.position.latitude_i }

                    // Simplified
                    NodeSortOption.HOPS_AWAY -> nodes.sortedBy { it.hopsAway }

                    NodeSortOption.CHANNEL -> nodes.sortedBy { it.channel }

                    NodeSortOption.VIA_MQTT -> nodes.sortedBy { if (it.viaMqtt) 0 else 1 }

                    NodeSortOption.VIA_FAVORITE -> nodes.sortedBy { if (it.isFavorite) 0 else 1 }
                }
            }
    }

    private fun filterNode(
        node: Node,
        filter: String,
        includeUnknown: Boolean,
        onlyOnline: Boolean,
        onlyDirect: Boolean,
    ): Boolean {
        val matchesFilter =
            filter.isBlank() ||
                node.user.long_name.contains(filter, ignoreCase = true) ||
                node.user.id.contains(filter, ignoreCase = true)
        val matchesUnknown = includeUnknown || !node.isUnknownUser
        val matchesOnline = !onlyOnline || node.isOnline
        val matchesDirect = !onlyDirect || (node.hopsAway == 0 && !node.viaMqtt)

        return matchesFilter && matchesUnknown && matchesOnline && matchesDirect
    }

    override suspend fun getNodesOlderThan(lastHeard: Int): List<Node> =
        _nodeDBbyNum.value.values.filter { it.lastHeard < lastHeard }

    override suspend fun getUnknownNodes(): List<Node> = _nodeDBbyNum.value.values.filter { it.isUnknownUser }

    override suspend fun getNodeDbSnapshot(): Map<Int, Node> = nodeDbSnapshotProvider?.invoke() ?: _nodeDBbyNum.value

    override suspend fun clearNodeDB(preserveFavorites: Boolean) {
        if (preserveFavorites) {
            _nodeDBbyNum.value = _nodeDBbyNum.value.filter { it.value.isFavorite }
        } else {
            _nodeDBbyNum.value = emptyMap()
        }
    }

    override suspend fun clearMyNodeInfo() {
        _myNodeInfo.value = null
    }

    override suspend fun deleteNode(num: Int) {
        deletedNodeNums += num
        _nodeDBbyNum.value = _nodeDBbyNum.value - num
    }

    override suspend fun deleteNodes(nodeNums: List<Int>) {
        deletedNodeNums += nodeNums
        _nodeDBbyNum.value = _nodeDBbyNum.value - nodeNums.toSet()
    }

    override suspend fun markAllHeardOnCurrentLora() {
        markAllHeardCount++
        _nodeDBbyNum.value = _nodeDBbyNum.value.mapValues { (_, n) -> n.copy(heardOnCurrentLora = true) }
    }

    override suspend fun setNodeNotes(num: Int, notes: String) {
        val node = _nodeDBbyNum.value[num] ?: return
        _nodeDBbyNum.value = _nodeDBbyNum.value + (num to node.copy(notes = notes))
    }

    override suspend fun setNodeDisplayName(num: Int, displayName: String) {
        displayNameSets += num to displayName
        setNodeDisplayNameFailure?.let { throw it }
        val node = _nodeDBbyNum.value[num] ?: return
        _nodeDBbyNum.value = _nodeDBbyNum.value + (num to node.copy(displayName = displayName))
    }

    override suspend fun updatePowerChannelLabel(num: Int, channelIndex: Int, label: String) {
        val node = _nodeDBbyNum.value[num] ?: return
        val merged = mergePowerChannelLabel(node.powerChannelLabels, channelIndex, label)
        _nodeDBbyNum.value = _nodeDBbyNum.value + (num to node.copy(powerChannelLabels = merged))
    }

    override suspend fun upsert(node: Node) {
        upserted += node
        onUpsert(node)
        _nodeDBbyNum.value = _nodeDBbyNum.value + (node.num to node)
    }

    override suspend fun setFavoriteForSource(nodeNum: Int, favorite: Boolean, source: DatabaseSource): Boolean {
        onSetFavoriteForSource(nodeNum, favorite, source)
        val node = _nodeDBbyNum.value[nodeNum]
        if (source != nodeSource.value || node == null) return false
        _nodeDBbyNum.value = _nodeDBbyNum.value + (nodeNum to node.copy(isFavorite = favorite))
        return true
    }

    override suspend fun installConfig(mi: MyNodeInfo, nodes: List<Node>): List<Int> {
        installedConfigs += mi to nodes
        val result = onInstallConfig(mi, nodes)
        _myNodeInfo.value = mi
        _nodeDBbyNum.value = nodes.associateBy { it.num }
        return result
    }

    override suspend fun insertMetadata(nodeNum: Int, metadata: DeviceMetadata) {
        insertedMetadata += nodeNum to metadata
        val node = _nodeDBbyNum.value[nodeNum] ?: return
        _nodeDBbyNum.value = _nodeDBbyNum.value + (nodeNum to node.copy(metadata = metadata))
    }

    // --- Helper methods for testing ---

    fun setNodes(nodes: List<Node>) {
        _nodeDBbyNum.value = nodes.associateBy { it.num }
    }

    /** Pins [onlineNodeCount] and [totalNodeCount] independently of the node map. */
    fun setNodeCounts(online: Int, total: Int) {
        countsOverride.value = online to total
    }

    fun setMyId(id: String) {
        _myId.value = id
    }

    fun setOurNode(node: Node?) {
        _ourNodeInfo.value = node
    }

    /** Runs when [setMyNodeInfo] updates the repository's node info; a test can model a fresh handshake report. */
    var onMyNodeInfoSet: ((MyNodeInfo?) -> Unit)? = null

    fun setMyNodeInfo(info: MyNodeInfo?) {
        _myNodeInfo.value = info
        onMyNodeInfoSet?.invoke(info)
    }

    /** Updates the DB-backed flow without signalling a fresh session report, as a cached row would. */
    fun setCachedMyNodeInfo(info: MyNodeInfo?) {
        _myNodeInfo.value = info
    }
}
