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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.FirmwareEdition
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.StatusMessage
import org.meshtastic.proto.User
import org.meshtastic.sdk.NodeField
import org.meshtastic.proto.NodeInfo as ProtoNodeInfo
import org.meshtastic.proto.Position as ProtoPosition

/**
 * In-memory [NodeManager] for tests: state setters feed the matching flows, and node reads reflect node writes.
 *
 * Modeled as in `NodeManagerImpl`: the node map and its lookups ([getNodeById], [toNodeID], [getMyId]), [updateNode]
 * creating a default node for an unknown number, [applySourceFavorite] updating a cached node only, removal, [clear],
 * [setFirmwareVersion] deriving [reportsHeardOnCurrentLora], the connection identity operations, and node status.
 * Simplified: [installNodeInfo], [applySessionNode], [handleReceivedUser] and [handleReceivedPosition] keep only the
 * number, the user and the position (no merge rules, retirement, eviction or persistence). Record-only:
 * [loadCachedNodeDB], [insertMetadata], [cancelPendingRemoval] and [applySessionNodeRemoved]'s removal bookkeeping.
 */
@Suppress("TooManyFunctions")
class FakeNodeManager :
    BaseFake(),
    NodeManager {

    private val nodes = mutableStateFlow<Map<Int, Node>>(emptyMap())

    override val nodeDBbyNodeNum: Map<Int, Node>
        get() = nodes.value

    override val isNodeDbReady: MutableStateFlow<Boolean> = mutableStateFlow(false)
    override val allowNodeDbWrites: MutableStateFlow<Boolean> = mutableStateFlow(false)
    override val myNodeNum: MutableStateFlow<Int?> = mutableStateFlow(null)
    override val myDeviceId: MutableStateFlow<String?> = mutableStateFlow(null)
    override val firmwareEdition: MutableStateFlow<FirmwareEdition?> = mutableStateFlow(null)
    override val reportsHeardOnCurrentLora: MutableStateFlow<Boolean> = mutableStateFlow(false)
    override val connectionIdentity: MutableStateFlow<ConnectionIdentity?> = mutableStateFlow(null)

    /** What [getMyNodeInfo] returns. */
    var localNodeInfo: MyNodeInfo? = null

    /** Every version passed to [setFirmwareVersion], with its session. */
    val firmwareVersions = mutableListOf<Pair<String?, RadioSessionContext?>>()

    /** One [updateNodeForSession] call; the transform is applied to the stored node as well. */
    data class SessionNodeUpdate(val nodeNum: Int, val session: RadioSessionContext, val channel: Int)

    /** Every [updateNodeForSession] call, in order. */
    val sessionNodeUpdates = mutableListOf<SessionNodeUpdate>()

    /** Every number passed to [removeByNodenum]. */
    val removedNodeNums = mutableListOf<Int>()

    /** Every collection passed to [applyTrustedIdentityMigrations]. */
    val trustedIdentityMigrations = mutableListOf<Collection<Int>>()

    /** Every node passed to [installNodeInfo], in order. */
    val installedNodeInfos = mutableListOf<ProtoNodeInfo>()

    /** Every [applySessionNode] call, in order. */
    val sessionNodes = mutableListOf<ProtoNodeInfo>()

    /** Every number passed to [applySessionNodeRemoved]. */
    val sessionRemovedNodeNums = mutableListOf<Int>()

    /** Every number passed to [cancelPendingRemoval]. */
    val cancelledRemovals = mutableListOf<Int>()

    /** Every [insertMetadata] call as the node number and its metadata. */
    val insertedMetadata = mutableListOf<Pair<Int, DeviceMetadata>>()

    /** Every [updateNodeStatusAndPersist] call as the node number and status. */
    val nodeStatusUpdates = mutableListOf<Pair<Int, String?>>()

    /** How many times [loadCachedNodeDB] ran. */
    var loadCachedNodeDbCount = 0
        private set

    /** Every [setNodeDbReady] value, in order. */
    val nodeDbReadyCalls = mutableListOf<Boolean>()

    /** Every value passed to [setMyNodeNum], in order. */
    val myNodeNumCalls = mutableListOf<Int?>()

    /** Runs at the end of every [loadCachedNodeDB], after it is counted. */
    var onLoadCachedNodeDB: () -> Unit = {}

    /** Runs at the end of every [setNodeDbReady]. */
    var onSetNodeDbReady: (Boolean) -> Unit = {}

    /** Runs at the end of every [applyTrustedIdentityMigrations]. */
    var onApplyTrustedIdentityMigrations: (Collection<Int>) -> Unit = {}

    /** Runs at the end of every [installNodeInfo], so a test can change state while an install is in flight. */
    var onInstallNodeInfo: (ProtoNodeInfo) -> Unit = {}

    /** Runs at the start of every [updateNodeStatusAndPersist], before the status is stored. */
    var onUpdateNodeStatusAndPersist: suspend (Int, String?) -> Unit = { _, _ -> }

    /** One [handleReceivedUser] call as it arrived. */
    data class ReceivedUser(
        val fromNum: Int,
        val user: User,
        val channel: Int,
        val manuallyVerified: Boolean,
        val session: RadioSessionContext?,
    )

    /** Every [handleReceivedUser] call, in order. */
    val receivedUsers = mutableListOf<ReceivedUser>()

    /** Every node number passed to [updateNode], in order. */
    val nodeUpdates = mutableListOf<Int>()

    /** Every value passed to [setAllowNodeDbWrites], in order. */
    val allowNodeDbWritesCalls = mutableListOf<Boolean>()

    /** Every generation passed to [clearStaleConnectionIdentity], in order. */
    val staleIdentityClears = mutableListOf<Long>()

    /** Runs at the end of every [handleReceivedUser], after it is recorded and before the node is stored. */
    var onHandleReceivedUser: (ReceivedUser) -> Unit = {}

    /** Runs at the end of every [setAllowNodeDbWrites], after it is recorded and before the flag is stored. */
    var onSetAllowNodeDbWrites: (Boolean) -> Unit = {}

    init {
        registerResetAction {
            localNodeInfo = null
            firmwareVersions.clear()
            removedNodeNums.clear()
            sessionNodeUpdates.clear()
            trustedIdentityMigrations.clear()
            installedNodeInfos.clear()
            sessionNodes.clear()
            sessionRemovedNodeNums.clear()
            cancelledRemovals.clear()
            insertedMetadata.clear()
            nodeStatusUpdates.clear()
            loadCachedNodeDbCount = 0
            nodeDbReadyCalls.clear()
            myNodeNumCalls.clear()
            onLoadCachedNodeDB = {}
            onSetNodeDbReady = {}
            onApplyTrustedIdentityMigrations = {}
            onInstallNodeInfo = {}
            onUpdateNodeStatusAndPersist = { _, _ -> }
            receivedUsers.clear()
            receivedPositions.clear()
            nodeUpdates.clear()
            allowNodeDbWritesCalls.clear()
            staleIdentityClears.clear()
            onHandleReceivedUser = {}
            onSetAllowNodeDbWrites = {}
        }
    }

    /** Replaces the node map with [list]. */
    fun setNodes(list: Collection<Node>) {
        nodes.value = list.associateBy { it.num }
    }

    /** Stores [node] under its number. */
    fun putNode(node: Node) {
        nodes.update { it + (node.num to node) }
    }

    override fun getNodeById(id: String): Node? = nodes.value.values.firstOrNull { it.user.id == id }

    override fun toNodeID(nodeNum: Int): String = if (nodeNum == NodeAddress.NODENUM_BROADCAST) {
        NodeAddress.ID_BROADCAST
    } else {
        nodes.value[nodeNum]?.user?.id ?: NodeAddress.numToDefaultId(nodeNum)
    }

    override fun setNodeDbReady(ready: Boolean) {
        nodeDbReadyCalls += ready
        isNodeDbReady.value = ready
        onSetNodeDbReady(ready)
    }

    override fun setAllowNodeDbWrites(allowed: Boolean) {
        allowNodeDbWritesCalls += allowed
        onSetAllowNodeDbWrites(allowed)
        allowNodeDbWrites.value = allowed
    }

    override fun setMyNodeNum(num: Int?) {
        myNodeNumCalls += num
        myNodeNum.value = num
    }

    override fun setMyDeviceId(id: String?) {
        myDeviceId.value = id
    }

    override fun setFirmwareEdition(edition: FirmwareEdition?) {
        firmwareEdition.value = edition
    }

    override fun setFirmwareVersion(version: String?, session: RadioSessionContext?) {
        firmwareVersions += version to session
        reportsHeardOnCurrentLora.value = Capabilities(version).supportsHeardOnCurrentLora
    }

    override fun clearConnectionIdentity() {
        connectionIdentity.value = null
    }

    override fun clearStaleConnectionIdentity(activeSessionGeneration: Long) {
        staleIdentityClears += activeSessionGeneration
        connectionIdentity.update { identity -> identity?.takeIf { it.sessionGeneration == activeSessionGeneration } }
    }

    override fun publishConnectionIdentity(
        sessionGeneration: Long,
        address: String,
        nodeNum: Int,
        deviceId: String?,
        firmwareVersion: String?,
    ) {
        connectionIdentity.value = ConnectionIdentity(sessionGeneration, address, nodeNum, deviceId, firmwareVersion)
    }

    override fun loadCachedNodeDB() {
        loadCachedNodeDbCount++
        onLoadCachedNodeDB()
    }

    override fun clear() {
        nodes.value = emptyMap()
        isNodeDbReady.value = false
        allowNodeDbWrites.value = false
        myNodeNum.value = null
        myDeviceId.value = null
        firmwareEdition.value = null
        reportsHeardOnCurrentLora.value = false
        connectionIdentity.value = null
    }

    override fun getMyNodeInfo(): MyNodeInfo? = localNodeInfo

    override fun getMyId(): String =
        (myNodeNum.value ?: localNodeInfo?.myNodeNum)?.let { nodes.value[it]?.user?.id }.orEmpty()

    override fun handleReceivedUser(
        fromNum: Int,
        p: User,
        channel: Int,
        manuallyVerified: Boolean,
        session: RadioSessionContext?,
    ) {
        val call = ReceivedUser(fromNum, p, channel, manuallyVerified, session)
        receivedUsers += call
        onHandleReceivedUser(call)
        updateNode(fromNum, channel) { it.copy(user = p, manuallyVerified = it.manuallyVerified || manuallyVerified) }
    }

    data class ReceivedPosition(
        val fromNum: Int,
        val myNodeNum: Int,
        val position: ProtoPosition,
        val defaultTime: Long,
    )

    val receivedPositions = mutableListOf<ReceivedPosition>()

    override fun handleReceivedPosition(
        fromNum: Int,
        myNodeNum: Int,
        p: ProtoPosition,
        defaultTime: Long,
        session: RadioSessionContext?,
    ) {
        receivedPositions += ReceivedPosition(fromNum, myNodeNum, p, defaultTime)
        updateNode(fromNum) { it.copy(position = p) }
    }

    /** Every [handleReceivedPaxcounter] call as the sender, paxcount and session, in call order. */
    val receivedPaxcounters = mutableListOf<Triple<Int, Paxcount, RadioSessionContext?>>()

    init {
        registerResetAction { receivedPaxcounters.clear() }
    }

    override fun handleReceivedPaxcounter(fromNum: Int, p: Paxcount, session: RadioSessionContext?) {
        receivedPaxcounters += Triple(fromNum, p, session)
        updateNode(fromNum) { it.copy(paxcounter = p) }
    }

    override fun handleReceivedNodeStatus(fromNum: Int, s: StatusMessage, session: RadioSessionContext?) {
        updateNode(fromNum) { it.copy(nodeStatus = s.status.takeIf { status -> status.isNotEmpty() }) }
    }

    override suspend fun updateNodeStatusAndPersist(nodeNum: Int, status: String?) {
        onUpdateNodeStatusAndPersist(nodeNum, status)
        nodeStatusUpdates += nodeNum to status
        updateNode(nodeNum) { it.copy(nodeStatus = status?.takeIf { s -> s.isNotEmpty() }) }
    }

    override fun updateNode(nodeNum: Int, channel: Int, transform: (Node) -> Node) {
        nodeUpdates += nodeNum
        nodes.update { it + (nodeNum to transform(it[nodeNum] ?: defaultNode(nodeNum, channel))) }
    }

    override fun updateNodeForSession(
        nodeNum: Int,
        session: RadioSessionContext,
        channel: Int,
        transform: (Node) -> Node,
    ) {
        sessionNodeUpdates += SessionNodeUpdate(nodeNum, session, channel)
        updateNode(nodeNum, channel, transform)
    }

    override suspend fun applySourceFavorite(nodeNum: Int, favorite: Boolean, write: suspend () -> Boolean): Boolean {
        if (!write()) return false
        nodes.update { map ->
            val node = map[nodeNum] ?: return@update map
            map + (nodeNum to node.copy(isFavorite = favorite))
        }
        return true
    }

    override fun removeByNodenum(nodeNum: Int) {
        removedNodeNums += nodeNum
        nodes.update { it - nodeNum }
    }

    override fun cancelPendingRemoval(nodeNum: Int) {
        cancelledRemovals += nodeNum
    }

    override fun applyTrustedIdentityMigrations(removedNums: Collection<Int>) {
        trustedIdentityMigrations += removedNums
        nodes.update { it - removedNums.toSet() }
        onApplyTrustedIdentityMigrations(removedNums)
    }

    override fun installNodeInfo(info: ProtoNodeInfo) {
        installedNodeInfos += info
        storeNodeInfo(info)
        onInstallNodeInfo(info)
    }

    override fun applySessionNode(info: ProtoNodeInfo, changed: Set<NodeField>?, session: RadioSessionContext) {
        sessionNodes += info
        storeNodeInfo(info)
    }

    override fun applySessionNodeRemoved(nodeNum: Int) {
        sessionRemovedNodeNums += nodeNum
        nodes.update { it - nodeNum }
    }

    override fun insertMetadata(nodeNum: Int, metadata: DeviceMetadata, session: RadioSessionContext?) {
        insertedMetadata += nodeNum to metadata
    }

    private fun storeNodeInfo(info: ProtoNodeInfo) {
        updateNode(info.num, info.channel) { node ->
            node.copy(user = info.user ?: node.user, position = info.position ?: node.position)
        }
    }

    private fun defaultNode(num: Int, channel: Int): Node {
        val id = NodeAddress.numToDefaultId(num)
        return Node(
            num = num,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = id
                    wb.long_name = "Meshtastic ${id.takeLast(DEFAULT_NAME_SUFFIX_LENGTH)}"
                    wb.short_name = id.takeLast(DEFAULT_NAME_SUFFIX_LENGTH)
                    wb.hw_model = HardwareModel.UNSET
                }
                .build(),
            channel = channel,
        )
    }

    private companion object {
        const val DEFAULT_NAME_SUFFIX_LENGTH = 4
    }
}
