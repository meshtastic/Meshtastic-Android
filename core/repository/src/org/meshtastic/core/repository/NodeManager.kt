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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.NodeIdLookup
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.FirmwareEdition
import org.meshtastic.proto.Paxcount
import org.meshtastic.proto.StatusMessage
import org.meshtastic.proto.User
import org.meshtastic.sdk.NodeField
import org.meshtastic.proto.NodeInfo as ProtoNodeInfo
import org.meshtastic.proto.Position as ProtoPosition

/**
 * Fresh-handshake identity for one connection session. Separate from the general [NodeManager.myNodeNum]/
 * [NodeManager.myDeviceId] StateFlows, which can retain stale cached values across transport switches. [address],
 * [nodeNum], and [deviceId] are captured from one selected transport and one MyNodeInfo handshake so consumers never
 * have to combine independently delivered address and identity flows. [sessionGeneration] is the active transport
 * session generation at handshake time, so the association collector can discard an identity retained from a previous
 * transport instance even if every other field is equal.
 */
data class ConnectionIdentity(
    val sessionGeneration: Long,
    val address: String,
    val nodeNum: Int,
    val deviceId: String?,
    val firmwareVersion: String? = null,
) {
    /** Privacy-safe diagnostic form: neither the transport address nor factory-burned device ID may enter logs. */
    override fun toString(): String = "ConnectionIdentity(sessionGeneration=$sessionGeneration, address=..., " +
        "nodeNum=$nodeNum, deviceIdPresent=${deviceId != null})"
}

/** Interface for managing the in-memory node database and processing received node information. */
@Suppress("TooManyFunctions")
interface NodeManager : NodeIdLookup {
    /** Reactive map of all nodes by their number. */
    val nodeDBbyNodeNum: Map<Int, Node>

    /** Look up a node by its user ID string (e.g. `"!a1b2c3d4"`). */
    fun getNodeById(id: String): Node?

    /** Whether the node database is ready. */
    val isNodeDbReady: StateFlow<Boolean>

    /** Sets whether the node database is ready. */
    fun setNodeDbReady(ready: Boolean)

    /** Whether node database writes are allowed. */
    val allowNodeDbWrites: StateFlow<Boolean>

    /** Sets whether node database writes are allowed. */
    fun setAllowNodeDbWrites(allowed: Boolean)

    /** The local node number as a thread-safe [StateFlow]. */
    val myNodeNum: StateFlow<Int?>

    /** Sets the local node number. */
    fun setMyNodeNum(num: Int?)

    /**
     * The connected device's factory-burned hardware id from MyNodeInfo, as a thread-safe [StateFlow]. Null when not
     * connected or when the hardware/firmware doesn't report one. Unlike [myNodeNum] (which firmware 2.8 re-derives
     * from the public key), this survives upgrades, erases, and key changes.
     */
    val myDeviceId: StateFlow<String?>

    /** Sets the connected device's hardware id. */
    fun setMyDeviceId(id: String?)

    /** The firmware edition reported by the connected device. */
    val firmwareEdition: StateFlow<FirmwareEdition?>

    /** Sets the firmware edition of the connected device. */
    fun setFirmwareEdition(edition: FirmwareEdition?)

    /**
     * Whether the connected firmware reports NodeInfo.heard_on_current_lora. False until local metadata proves it, and
     * false again on disconnect. Consumers of the unheard state (marker, banner, filter) gate on this rather than on
     * the stored flag alone, so a stale false cannot surface while the database normalization is still in flight.
     */
    val reportsHeardOnCurrentLora: StateFlow<Boolean>

    /**
     * Records the connected device's firmware version so node ingestion can gate on its capabilities. Passing null (a
     * disconnect, or metadata not yet received) resets to the least-capable assumption.
     */
    fun setFirmwareVersion(version: String?, session: RadioSessionContext? = null)

    /**
     * Fresh-handshake identity for the current connection session. Null when no handshake identity has been confirmed
     * for the active transport. Cleared synchronously before a new address is published, and populated atomically when
     * [handleMyInfo] captures the selected address and decodes nodeNum and deviceId from the same MyNodeInfo packet.
     * Generation-boundary cleanup atomically preserves an identity already published for the new session. Never
     * populated by [loadCachedNodeDB] or reactive DB cache emissions.
     */
    val connectionIdentity: StateFlow<ConnectionIdentity?>

    /** Clears the connection-session identity source synchronously. */
    fun clearConnectionIdentity()

    /**
     * Atomically clears an identity retained from a generation other than [activeSessionGeneration]. An identity that
     * already belongs to the active generation is preserved, even when its publication races a delayed boundary
     * collector from the same generation.
     */
    fun clearStaleConnectionIdentity(activeSessionGeneration: Long)

    /**
     * Publishes a fresh connection-session identity from a handshake MyNodeInfo and its config metadata. Invoked once
     * per handshake after [sessionGeneration], [address], [nodeNum], [deviceId], and [firmwareVersion] have been
     * captured for the same session; [firmwareVersion] is the version the fresh handshake reported, never a cache.
     */
    fun publishConnectionIdentity(
        sessionGeneration: Long,
        address: String,
        nodeNum: Int,
        deviceId: String?,
        firmwareVersion: String? = null,
    )

    /** Loads the cached node database from the repository. */
    fun loadCachedNodeDB()

    /** Clears the in-memory node database. */
    fun clear()

    /** Returns information about the local node. */
    fun getMyNodeInfo(): MyNodeInfo?

    /** Returns the local node ID. */
    fun getMyId(): String

    /** Processes a received user packet. */
    fun handleReceivedUser(
        fromNum: Int,
        p: User,
        channel: Int = 0,
        manuallyVerified: Boolean = false,
        session: RadioSessionContext? = null,
    )

    /** Processes a received position packet. */
    fun handleReceivedPosition(
        fromNum: Int,
        myNodeNum: Int,
        p: ProtoPosition,
        defaultTime: Long,
        session: RadioSessionContext? = null,
    )

    /** Processes a received paxcounter packet. */
    fun handleReceivedPaxcounter(fromNum: Int, p: Paxcount, session: RadioSessionContext? = null)

    /** Processes a received node status message. */
    fun handleReceivedNodeStatus(fromNum: Int, s: StatusMessage, session: RadioSessionContext? = null)

    /** Updates node status and awaits any required persistence. */
    suspend fun updateNodeStatusAndPersist(nodeNum: Int, status: String?)

    /**
     * Updates a node using a side-effect-free [transform] and schedules persistence. The transform may be evaluated
     * more than once after compare-and-set contention; callers must perform notifications and other effects afterward.
     */
    fun updateNode(nodeNum: Int, channel: Int = 0, transform: (Node) -> Node)

    /** Session-bound counterpart to [updateNode]; deferred persistence is admitted only for [session]. */
    fun updateNodeForSession(nodeNum: Int, session: RadioSessionContext, channel: Int = 0, transform: (Node) -> Node)

    /**
     * Runs the source- and session-admitted partial favorite [write] serialized with this node's scheduled full-row
     * persistence. When [write] returns true, a cached node changes only its favorite flag; a cache miss creates no
     * default node and schedules no persistence, because the partial write is the favorite's only persistence. A
     * cache-miss favorite survives a cache load whose snapshot read began before it, so the stale row cannot restore
     * the previous flag. The cache update applies only within the session generation that started the operation. A
     * refused [write] leaves the cache untouched. The caller performs radio, session, and source admission inside
     * [write].
     */
    suspend fun applySourceFavorite(nodeNum: Int, favorite: Boolean, write: suspend () -> Boolean): Boolean

    /** Removes a node from the in-memory database by its number. */
    fun removeByNodenum(nodeNum: Int)

    /** Ends a removal the radio did not apply, so the node's next packet brings it back. */
    fun cancelPendingRemoval(nodeNum: Int) = Unit

    /**
     * Applies node-number removals returned by the trusted configuration install. Removed numbers stay retired for the
     * current device/database session so delayed field packets cannot recreate migrated identities.
     */
    fun applyTrustedIdentityMigrations(removedNums: Collection<Int>)

    /**
     * Installs a node from an SDK handshake or NodeDB refresh snapshot in memory. The caller persists the whole
     * snapshot through [NodeRepository.installConfig].
     */
    fun installNodeInfo(info: ProtoNodeInfo)

    /**
     * Applies a node the SDK session added ([changed] null) or updated after Ready. A user change routes through
     * [handleReceivedUser] so identity correlation, retirement and the new-node notification apply; other fields merge
     * only as far as [changed] names them, and never touch the app-owned link metrics.
     */
    fun applySessionNode(info: ProtoNodeInfo, changed: Set<NodeField>?, session: RadioSessionContext)

    /** Removes a node the SDK dropped after an acknowledged removeNode, ending any local removal waiting for it. */
    fun applySessionNodeRemoved(nodeNum: Int)

    /** Inserts hardware metadata for a node. */
    fun insertMetadata(nodeNum: Int, metadata: DeviceMetadata, session: RadioSessionContext? = null)
}
