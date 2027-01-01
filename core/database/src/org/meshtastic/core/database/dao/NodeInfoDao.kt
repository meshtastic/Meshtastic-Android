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
package org.meshtastic.core.database.dao

import androidx.room3.Dao
import androidx.room3.MapColumn
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow
import okio.ByteString
import org.meshtastic.core.common.util.crc32
import org.meshtastic.core.database.entity.MetadataEntity
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.NodeEntity
import org.meshtastic.core.database.entity.NodeWithRelations
import org.meshtastic.core.database.validDeviceIdOrNull
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.mergePowerChannelLabel
import org.meshtastic.proto.HardwareModel

@Suppress("TooManyFunctions")
@Dao
interface NodeInfoDao {

    companion object {
        const val KEY_SIZE = 32

        /** SQLite has a limit of ~999 bind parameters per query. */
        const val MAX_BIND_PARAMS = 999
    }

    /**
     * Verifies a [NodeEntity] before an upsert operation. It handles populating the publicKey for lazy migration,
     * checks for public key conflicts with new nodes, and manages updates to existing nodes, particularly in cases of
     * public key mismatches to prevent potential impersonation or data corruption.
     *
     * @param incomingNode The node entity to be verified.
     * @return A [NodeEntity] that is safe to upsert, or null if the upsert should be aborted (e.g., due to an
     *   impersonation attempt, though this logic is currently commented out).
     */
    private suspend fun getVerifiedNodeForUpsert(incomingNode: NodeEntity): NodeEntity {
        // Populate the NodeEntity.publicKey field from the User.publicKey for consistency
        // and to support lazy migration.
        incomingNode.publicKey = incomingNode.user.public_key

        // Populate denormalized name columns from the User protobuf for search functionality
        // Only populate if the user is not a placeholder (hwModel != UNSET); otherwise keep them null
        if (incomingNode.user.hw_model != HardwareModel.UNSET) {
            incomingNode.longName = incomingNode.user.long_name
            incomingNode.shortName = incomingNode.user.short_name
        } else {
            incomingNode.longName = null
            incomingNode.shortName = null
        }

        val existingNodeEntity = getNodeByNum(incomingNode.num)?.node

        return if (existingNodeEntity == null) {
            handleNewNodeUpsertValidation(incomingNode)
        } else {
            // Never trusted here, whatever the number says: this path carries mesh-received NodeInfo, so matching the
            // local node number only proves the sender claimed it. The radio's own key is trusted in installConfig,
            // where selfNum comes from the device over the local link.
            handleExistingNodeUpsertValidation(existingNodeEntity, incomingNode)
        }
    }

    /**
     * Validates a new node before it is inserted into the database. This is the mesh-time (single upsert) path: anyone
     * can broadcast a NodeInfo, so a known key arriving under a different num is conservatively mapped back to the
     * existing identity — even when the num is the canonical crc32-derived one. Renumber migration happens only in
     * [installConfig], where the entries come from the connected device's own vetted node DB over the local link.
     */
    private suspend fun handleNewNodeUpsertValidation(newNode: NodeEntity): NodeEntity {
        // Check if the new node's public key (if present and not empty)
        // is already claimed by another existing node.
        if (newNode.publicKey.isUsableKey()) {
            val nodeWithSamePK = findNodeByPublicKey(newNode.publicKey)
            if (nodeWithSamePK != null && nodeWithSamePK.num != newNode.num) {
                // This is a potential impersonation attempt.
                return nodeWithSamePK
            }
        }
        // If no conflicting public key is found, or if the impersonation check is not active,
        // the new node is considered safe to add.
        return newNode
    }

    /**
     * True when this node's num is the canonical pubkey-derived number introduced by firmware 2.8 (`my_node_num =
     * crc32(public_key)`, see NodeDB::createNewIdentity). A canonical num proves the num/key pairing was not chosen
     * independently of the key, so a same-key-new-num sighting is a renumber rather than a spoof. Only consulted for
     * entries streamed by the connected device during a config install (trusted local link), never for mesh packets.
     */
    private fun NodeEntity.hasCanonicalNum(): Boolean {
        val key = publicKey ?: user.public_key
        return key.size == KEY_SIZE && key != NodeEntity.ERROR_BYTE_STRING && key.crc32().toInt() == num
    }

    /**
     * Moves a node's identity from the [from] row to the incoming [to] entity after a legitimate renumber (the local
     * device reconciled by [migrateLocalNodeIdentity], or a mesh peer whose new num is its canonical pubkey-derived
     * number). Carries the app-local state the mesh doesn't broadcast, drops the stale row, and re-keys the DM thread
     * so the conversation follows the node. The caller upserts [to] afterwards.
     */
    private suspend fun migrateNodeIdentity(from: NodeEntity, to: NodeEntity) {
        if (to.notes.isBlank()) to.notes = from.notes
        if (to.displayName.isBlank()) to.displayName = from.displayName
        if (to.powerChannelLabels.isEmpty()) to.powerChannelLabels = from.powerChannelLabels
        to.manuallyVerified = to.manuallyVerified || from.manuallyVerified
        to.isFavorite = to.isFavorite || from.isFavorite
        to.isIgnored = to.isIgnored || from.isIgnored
        to.isMuted = to.isMuted || from.isMuted
        deleteNode(from.num)
        deleteMetadata(from.num)
        val oldId = from.user.id.ifEmpty { NodeAddress.numToDefaultId(from.num) }
        val newId = to.user.id.ifEmpty { NodeAddress.numToDefaultId(to.num) }
        if (oldId != newId) {
            remapDmContactKey(oldId, newId)
            remapDmContactSettings(oldId, newId)
            deleteDmContactSettings(oldId)
        }
    }

    /**
     * Resolves the public key for an existing node during an update.
     *
     * This function implements safety checks to prevent public key conflicts (PKC) and ensure robust handling of key
     * updates.
     *
     * First-wins: once a valid key is stored it is never replaced by a different inbound one. That would let any mesh
     * or MQTT peer destroy a contact's trusted key by broadcasting a NodeInfo under their node number, breaking PKC
     * direct messages until the node is deleted and re-added. Firmware refuses the same substitution
     * (`NodeDB::updateUser` logs "Public Key mismatch, drop NodeInfo" and keeps its copy), so overwriting here threw
     * away a key the radio itself still held.
     *
     * @param existingNode The current state of the node in the database.
     * @param incomingNode The new node data being upserted.
     * @return the resolved key, and whether it matched:
     * - the stored key with `keyMatch = false`: a *different* valid key arrived; the refusal is recorded, not applied.
     * - `incomingNode.publicKey`: the incoming key is new or matches the stored one.
     * - `existingNode.publicKey`: the incoming update has no key, or the user is licensed but already has a valid key
     *   (prevents wiping).
     * - [ByteString.EMPTY]: the user is licensed and had no key before (or the key is explicitly cleared).
     */
    private fun resolvePublicKey(existingNode: NodeEntity, incomingNode: NodeEntity): ResolvedPublicKey {
        val existingKey = existingNode.publicKey ?: existingNode.user.public_key
        val incomingKey = incomingNode.publicKey

        val incomingHasKey = incomingKey.isUsableKey()
        val existingHasKey = existingKey.isUsableKey()

        return when {
            incomingHasKey ->
                when {
                    existingHasKey && incomingKey != existingKey ->
                        // A different key for a node we already hold one for: keep ours, record the refusal.
                        ResolvedPublicKey(existingKey, keyMatch = false, newPublicKey = incomingKey)

                    existingHasKey ->
                        // The key already on file. It settles nothing: a recorded refusal stands until the connected
                        // radio speaks for itself, or the next legitimate beacon would hide the substitute.
                        ResolvedPublicKey(
                            incomingKey,
                            keyMatch = existingNode.keyMatch && incomingNode.keyMatch,
                            newPublicKey = incomingNode.newPublicKey ?: existingNode.newPublicKey,
                        )

                    // A first key, or recovery from a legacy sentinel row.
                    else -> ResolvedPublicKey(incomingKey, keyMatch = true)
                }

            existingHasKey -> ResolvedPublicKey(existingKey, existingNode.keyMatch, existingNode.newPublicKey)

            incomingNode.user.is_licensed -> ResolvedPublicKey(ByteString.EMPTY, keyMatch = true)

            else -> ResolvedPublicKey(existingKey, existingNode.keyMatch, existingNode.newPublicKey)
        }
    }

    /**
     * A resolved public key, whether the inbound one matched it, and the refused key when it did not — see
     * [resolvePublicKey].
     */
    private data class ResolvedPublicKey(
        val key: ByteString?,
        val keyMatch: Boolean,
        val newPublicKey: ByteString? = null,
    )

    /**
     * A key the DAO will act on: present, full length, and not the legacy mismatch sentinel. The sentinel is 32 bytes
     * too, so a size check alone would record it as a refused key or, on the local link, write it over the real one.
     */
    private fun ByteString?.isUsableKey(): Boolean =
        this != null && size == KEY_SIZE && this != NodeEntity.ERROR_BYTE_STRING

    /**
     * Handles the validation logic when upserting an existing node.
     *
     * It distinguishes between two scenarios:
     * 1. **Preservation**: If the incoming update is a placeholder (unset HW model) with a default name, and the
     *    existing node has full user info, we preserve the existing identity (user, keys, names, verification) while
     *    updating telemetry and status fields from the incoming packet.
     * 2. **Update**: If it's a normal update, we validate the public key using [resolvePublicKey] to prevent conflicts
     *    or accidental key wiping, and then update the node.
     *
     * [trustIncomingKey] skips the mismatch check and accepts a valid incoming key as-is. Set only for the local node:
     * the connected device is authoritative for its own key over the local link, and an erase-and-reflash, a factory
     * reset or a 2.8 re-key legitimately changes it (a mismatch there would otherwise poison the local node with
     * [NodeEntity.ERROR_BYTE_STRING] and break PKI traffic until app data is cleared). Every other node keeps
     * first-wins.
     */
    @Suppress("CyclomaticComplexMethod", "MagicNumber")
    private fun handleExistingNodeUpsertValidation(
        existingNode: NodeEntity,
        incomingNode: NodeEntity,
        trustIncomingKey: Boolean = false,
    ): NodeEntity {
        val resolvedNotes = incomingNode.notes.ifBlank { existingNode.notes }
        val resolvedDisplayName = incomingNode.displayName.ifBlank { existingNode.displayName }
        val resolvedPowerChannelLabels = incomingNode.powerChannelLabels.ifEmpty { existingNode.powerChannelLabels }

        val isPlaceholder = incomingNode.user.hw_model == HardwareModel.UNSET
        val hasExistingUser = existingNode.user.hw_model != HardwareModel.UNSET
        val isDefaultName = incomingNode.user.long_name.matches(DEFAULT_NODE_NAME)

        if (hasExistingUser && isPlaceholder && isDefaultName) {
            return incomingNode.copy(
                user = existingNode.user,
                publicKey = existingNode.publicKey,
                keyMatch = existingNode.keyMatch,
                newPublicKey = existingNode.newPublicKey,
                longName = existingNode.longName,
                shortName = existingNode.shortName,
                manuallyVerified = incomingNode.manuallyVerified || existingNode.manuallyVerified,
                notes = resolvedNotes,
                displayName = resolvedDisplayName,
                powerChannelLabels = resolvedPowerChannelLabels,
            )
        }

        val resolved =
            if (trustIncomingKey && incomingNode.publicKey.isUsableKey()) {
                // The connected radio is authoritative for its own key, so this also clears any recorded mismatch.
                ResolvedPublicKey(incomingNode.publicKey, keyMatch = true)
            } else {
                resolvePublicKey(existingNode, incomingNode)
            }

        return incomingNode.copy(
            user =
            incomingNode.user.newBuilder().also { wb -> wb.public_key = resolved.key ?: ByteString.EMPTY }.build(),
            publicKey = resolved.key,
            keyMatch = resolved.keyMatch,
            newPublicKey = resolved.newPublicKey,
            manuallyVerified = incomingNode.manuallyVerified || existingNode.manuallyVerified,
            notes = resolvedNotes,
            displayName = resolvedDisplayName,
            powerChannelLabels = resolvedPowerChannelLabels,
        )
    }

    @Query("SELECT * FROM my_node")
    fun getMyNodeInfo(): Flow<MyNodeEntity?>

    @Upsert suspend fun setMyNodeInfo(myInfo: MyNodeEntity)

    @Query("DELETE FROM my_node")
    suspend fun clearMyNodeInfo()

    @Query(
        """
        SELECT * FROM nodes
        ORDER BY CASE
            WHEN num = (SELECT myNodeNum FROM my_node LIMIT 1) THEN 0
            ELSE 1
        END,
        last_heard DESC
        """,
    )
    @Transaction
    fun nodeDBbyNum(): Flow<
        Map<
            @MapColumn(columnName = "num")
            Int,
            NodeWithRelations,
            >,
        >

    /**
     * One-shot snapshot of every node row in the CURRENTLY SELECTED database (not the process-wide stateIn cache). Used
     * by session-safe cache loads (see NodeManagerImpl.loadCachedNodeDB) so a transport switch can't deliver a stale
     * pre-switch map.
     */
    @Query(
        """
        SELECT * FROM nodes
        ORDER BY CASE
            WHEN num = (SELECT myNodeNum FROM my_node LIMIT 1) THEN 0
            ELSE 1
        END,
        last_heard DESC
        """,
    )
    @Transaction
    suspend fun nodeDBbyNumSnapshot(): Map<
        @MapColumn(columnName = "num")
        Int,
        NodeWithRelations,
        >

    // Text search (name/id) is applied in Kotlin (NodeRepositoryImpl), not here: SQLite's LIKE/UPPER/LOWER only
    // case-fold ASCII a-z/A-Z, so a WHERE-clause LIKE can't match e.g. "kolså" against "KOLSÅS" (#6750).
    //
    // Direct means hops_away = 0 AND NOT via_mqtt: an MQTT-bridged node carries the hop count the uplink gateway
    // heard, not ours, so zero hops there is no claim about our radio. The row renderers read it the same way.
    @Query(
        """
    WITH OurNode AS (
        SELECT latitude, longitude
        FROM nodes
        WHERE num = (SELECT myNodeNum FROM my_node LIMIT 1)
    )
    SELECT * FROM nodes
    WHERE (:includeUnknown = 1 OR short_name IS NOT NULL)
        AND (:lastHeardMin = -1 OR last_heard >= :lastHeardMin)
        AND (:onlyDirect = 0 OR (hops_away = 0 AND via_mqtt = 0) OR num = (SELECT myNodeNum FROM my_node LIMIT 1))
    ORDER BY CASE
        WHEN num = (SELECT myNodeNum FROM my_node LIMIT 1) THEN 0
        ELSE 1
    END,
    CASE
        WHEN :sort = 'last_heard' THEN last_heard * -1
        WHEN :sort = 'alpha' THEN UPPER(CASE WHEN TRIM(display_name) <> '' THEN display_name ELSE long_name END)
        WHEN :sort = 'distance' THEN
            CASE
                WHEN latitude IS NULL OR longitude IS NULL OR
                    (latitude = 0.0 AND longitude = 0.0) THEN 999999999
                ELSE
                    (latitude - (SELECT latitude FROM OurNode)) *
                    (latitude - (SELECT latitude FROM OurNode)) +
                    (longitude - (SELECT longitude FROM OurNode)) *
                    (longitude - (SELECT longitude FROM OurNode))
            END
        WHEN :sort = 'hops_away' THEN
            CASE
                WHEN hops_away = -1 THEN 999999999
                ELSE hops_away
            END
        WHEN :sort = 'channel' THEN channel
        WHEN :sort = 'via_mqtt' THEN via_mqtt
        WHEN :sort = 'via_favorite' THEN is_favorite * -1
        ELSE 0
    END ASC,
    last_heard DESC
    """,
    )
    @Transaction
    fun getNodes(
        sort: String,
        includeUnknown: Boolean,
        onlyDirect: Boolean,
        lastHeardMin: Int,
    ): Flow<List<NodeWithRelations>>

    @Transaction
    suspend fun clearNodeInfo(preserveFavorites: Boolean) {
        if (preserveFavorites) {
            deleteNonFavoriteNodes()
        } else {
            deleteAllNodes()
        }
    }

    @Query("DELETE FROM nodes WHERE is_favorite = 0")
    suspend fun deleteNonFavoriteNodes()

    @Query("DELETE FROM nodes")
    suspend fun deleteAllNodes()

    @Query("DELETE FROM nodes WHERE num=:num")
    suspend fun deleteNode(num: Int)

    @Query("DELETE FROM nodes WHERE num IN (:nodeNums)")
    suspend fun deleteNodes(nodeNums: List<Int>)

    @Query("SELECT * FROM nodes WHERE last_heard < :lastHeard")
    suspend fun getNodesOlderThan(lastHeard: Int): List<NodeEntity>

    @Query("SELECT * FROM nodes WHERE short_name IS NULL")
    suspend fun getUnknownNodes(): List<NodeEntity>

    @Upsert suspend fun upsert(meta: MetadataEntity)

    @Query("DELETE FROM metadata WHERE num=:num")
    suspend fun deleteMetadata(num: Int)

    @Query("DELETE FROM metadata WHERE num IN (:nodeNums)")
    suspend fun deleteMetadataForNodes(nodeNums: List<Int>)

    /** Atomically deletes one node and its separately stored device metadata. */
    @Transaction
    suspend fun deleteNodeAndMetadata(num: Int) {
        deleteNode(num)
        deleteMetadata(num)
    }

    /**
     * Atomically deletes nodes and their metadata, chunking both `IN` queries below SQLite's bind-parameter limit.
     * Every chunk participates in the same transaction, so cancellation or a query failure rolls back the whole batch.
     */
    @Transaction
    suspend fun deleteNodesAndMetadata(nodeNums: List<Int>) {
        for (chunk in nodeNums.chunked(MAX_BIND_PARAMS)) {
            deleteNodes(chunk)
            deleteMetadataForNodes(chunk)
        }
    }

    /** Snapshot used by DatabaseMerger to carry per-node DeviceMetadata across transports (newest timestamp wins). */
    @Query("SELECT * FROM metadata")
    suspend fun getAllMetadataSnapshot(): List<MetadataEntity>

    @Query("SELECT * FROM nodes WHERE num=:num")
    @Transaction
    suspend fun getNodeByNum(num: Int): NodeWithRelations?

    @Query("SELECT * FROM nodes WHERE num IN (:nodeNums)")
    suspend fun getNodeEntitiesByNums(nodeNums: List<Int>): List<NodeEntity>

    @Query("SELECT * FROM nodes WHERE public_key = :publicKey LIMIT 1")
    suspend fun findNodeByPublicKey(publicKey: ByteString?): NodeEntity?

    @Query("SELECT * FROM nodes WHERE public_key IN (:publicKeys)")
    suspend fun findNodesByPublicKeys(publicKeys: List<ByteString>): List<NodeEntity>

    @Upsert suspend fun doUpsert(node: NodeEntity)

    @Transaction
    suspend fun upsert(node: NodeEntity) {
        val verifiedNode = getVerifiedNodeForUpsert(node)
        doUpsert(verifiedNode)
    }

    @Upsert suspend fun putAll(nodes: List<NodeEntity>)

    /**
     * Clears the unheard flag on every node. Called when the connected firmware cannot report
     * NodeInfo.heard_on_current_lora, so a value written by a radio that could does not outlive it and leave nodes
     * shown as unreachable. Normalizing in the database rather than in memory keeps every reader correct, including the
     * repository-backed flows the node list renders from.
     */
    @Query("UPDATE nodes SET heard_on_current_lora = 1 WHERE heard_on_current_lora = 0")
    suspend fun markAllHeardOnCurrentLora()

    @Query("UPDATE nodes SET notes = :notes WHERE num = :num")
    suspend fun setNodeNotes(num: Int, notes: String)

    /** Changes only the favorite flag, returning zero if the contact no longer exists. */
    @Query("UPDATE nodes SET is_favorite = :favorite WHERE num = :num")
    suspend fun setFavorite(num: Int, favorite: Boolean): Int

    @Query("UPDATE nodes SET display_name = :displayName WHERE num = :num")
    suspend fun setNodeDisplayName(num: Int, displayName: String)

    @Query("UPDATE nodes SET power_channel_labels = :labels WHERE num = :num")
    suspend fun setPowerChannelLabels(num: Int, labels: List<String>)

    /**
     * Sets a single power-channel [label] (0-based [channelIndex]) atomically: the read-modify-write runs inside a
     * transaction that reads the current labels from the DB, so concurrent edits to different channels can't clobber
     * each other via a stale read. Earlier channels keep their slot (blank padding); trailing blanks are dropped.
     *
     * Reads via [getNodeByNum] rather than a scalar `SELECT power_channel_labels`: Room reads a `List<String>` query
     * result as one String per row (returning the raw JSON text), not as the column's converted `List<String>`.
     */
    @Transaction
    suspend fun updatePowerChannelLabel(num: Int, channelIndex: Int, label: String) {
        val existing = getNodeByNum(num)?.node?.powerChannelLabels ?: emptyList()
        setPowerChannelLabels(num, mergePowerChannelLabel(existing, channelIndex, label))
    }

    /**
     * Batch version of [getVerifiedNodeForUpsert]. Pre-fetches all existing nodes and public-key conflicts in two
     * queries instead of N individual queries, then processes each node in memory.
     *
     * [selfNum] is the connected device's node number during a config install; its key updates are trusted (see
     * [handleExistingNodeUpsertValidation]) and a key conflict against it always migrates. Node numbers whose rows were
     * migrated away are appended to [removedNums].
     */
    @Suppress("NestedBlockDepth")
    private suspend fun getVerifiedNodesForUpsert(
        incomingNodes: List<NodeEntity>,
        selfNum: Int? = null,
        removedNums: MutableList<Int> = mutableListOf(),
    ): List<NodeEntity> {
        // Prepare all incoming nodes (populate denormalized fields)
        incomingNodes.forEach { node ->
            node.publicKey = node.user.public_key
            if (node.user.hw_model != HardwareModel.UNSET) {
                node.longName = node.user.long_name
                node.shortName = node.user.short_name
            } else {
                node.longName = null
                node.shortName = null
            }
        }

        // Batch fetch all existing nodes by num (chunked for SQLite bind-param limit)
        val existingNodesMap =
            incomingNodes
                .map { it.num }
                .chunked(MAX_BIND_PARAMS)
                .flatMap { getNodeEntitiesByNums(it) }
                .associateBy { it.num }

        // Partition into updates vs. inserts and resolve existing nodes in-memory
        val result = mutableListOf<NodeEntity>()
        val newNodes = mutableListOf<NodeEntity>()
        for (incoming in incomingNodes) {
            val existing = existingNodesMap[incoming.num]
            if (existing != null) {
                result.add(handleExistingNodeUpsertValidation(existing, incoming, incoming.num == selfNum))
            } else {
                newNodes.add(incoming)
            }
        }

        // Batch validate new nodes' public keys (one query instead of N)
        val publicKeysToCheck = newNodes.mapNotNull { node -> node.publicKey?.takeIf { it.isUsableKey() } }.distinct()
        val pkConflicts =
            if (publicKeysToCheck.isNotEmpty()) {
                publicKeysToCheck
                    .chunked(MAX_BIND_PARAMS)
                    .flatMap { findNodesByPublicKeys(it) }
                    .associateBy { it.publicKey }
            } else {
                emptyMap()
            }

        for (newNode in newNodes) {
            if (newNode.publicKey.isUsableKey()) {
                val conflicting = pkConflicts[newNode.publicKey]
                if (conflicting != null && conflicting.num != newNode.num) {
                    // Same key under a different num. Migrate when this is the connected device itself
                    // (device-authoritative over the local link) or the num is the canonical crc32(key)
                    // number (firmware 2.8 renumber); otherwise keep the existing identity.
                    if (newNode.num == selfNum || newNode.hasCanonicalNum()) {
                        migrateNodeIdentity(from = conflicting, to = newNode)
                        removedNums += conflicting.num
                        result.add(newNode)
                    } else if (conflicting.num !in existingNodesMap) {
                        // A stored copy added after the batch's own row for that num would overwrite it.
                        result.add(conflicting)
                    }
                } else {
                    result.add(newNode)
                }
            } else {
                result.add(newNode)
            }
        }

        // Drop batch entries for identities that were migrated away — a device mid-transition can
        // still list the old num alongside the new one, and re-inserting it would resurrect the ghost.
        result.removeAll { it.num in removedNums }
        return result
    }

    @Query("SELECT * FROM my_node LIMIT 1")
    suspend fun getMyNodeEntity(): MyNodeEntity?

    /** Re-scopes stored messages from one owning node number to another (see `Packet.myNodeNum`). */
    @Query("UPDATE packet SET myNodeNum = :newNum WHERE myNodeNum = :oldNum")
    suspend fun remapPacketOwner(oldNum: Int, newNum: Int)

    /** OR IGNORE: myNodeNum is part of the reactions PK; drop the rare duplicate instead of aborting. */
    @Query("UPDATE OR IGNORE reactions SET myNodeNum = :newNum WHERE myNodeNum = :oldNum")
    suspend fun remapReactionOwner(oldNum: Int, newNum: Int)

    @Query("DELETE FROM reactions WHERE myNodeNum = :oldNum")
    suspend fun deleteReactionsForOwner(oldNum: Int)

    /** Contact keys are `"$channel$userId"`, so a suffix match rewrites just the DM threads of one node. */
    @Query("UPDATE packet SET contact_key = replace(contact_key, :oldId, :newId) WHERE contact_key LIKE '%' || :oldId")
    suspend fun remapDmContactKey(oldId: String, newId: String)

    @Query(
        "UPDATE OR IGNORE contact_settings SET contact_key = replace(contact_key, :oldId, :newId) " +
            "WHERE contact_key LIKE '%' || :oldId",
    )
    suspend fun remapDmContactSettings(oldId: String, newId: String)

    @Query("DELETE FROM contact_settings WHERE contact_key LIKE '%' || :oldId")
    suspend fun deleteDmContactSettings(oldId: String)

    /**
     * Reconciles a change of the connected device's node number before a config install replaces `my_node`.
     *
     * This database was selected by transport address, so a new node number arriving at the same address is, by
     * default, the same physical device under a new identity: a firmware 2.8 upgrade (`my_node_num` became
     * `crc32(public_key)` instead of the MAC-derived number), an erase-and-reflash, a manual key regeneration or import
     * — all of which renumber the device. Message history and app-local node state follow the device.
     *
     * The public key is deliberately NOT used to establish continuity here: keys can be regenerated or imported by the
     * user, and under firmware 2.8 every key change is also a renumber. The only veto is a hardware one — when both
     * sessions reported a factory-burned device id ([MyNodeEntity.deviceId]) and they differ, this is provably
     * different hardware (e.g. a reused TCP address), so the old history stays scoped under the old number instead of
     * leaking to the new device.
     */
    private suspend fun migrateLocalNodeIdentity(previous: MyNodeEntity, mi: MyNodeEntity, incomingSelf: NodeEntity?) {
        val oldNum = previous.myNodeNum
        val newNum = mi.myNodeNum
        val oldDeviceId = validDeviceIdOrNull(previous.deviceId)
        val newDeviceId = validDeviceIdOrNull(mi.deviceId)
        val differentHardware = oldDeviceId != null && newDeviceId != null && oldDeviceId != newDeviceId

        val oldSelf = getNodeByNum(oldNum)?.node
        if (!differentHardware) {
            remapPacketOwner(oldNum, newNum)
            remapReactionOwner(oldNum, newNum)
            deleteReactionsForOwner(oldNum)
        }
        if (!differentHardware && oldSelf != null && incomingSelf != null) {
            migrateNodeIdentity(from = oldSelf, to = incomingSelf)
        } else {
            // Nothing to carry over — just drop the stale self row so it can't shadow the new identity.
            deleteNode(oldNum)
            deleteMetadata(oldNum)
        }
    }

    /**
     * Installs the config download from the connected device, reconciling any node-number change of the device itself
     * (firmware 2.8 renumber, erase-and-reflash, manual re-key) before the new `my_node` row lands.
     *
     * @return node numbers whose rows were removed by identity migration, so callers can evict them from in-memory
     *   caches.
     */
    @Transaction
    suspend fun installConfig(mi: MyNodeEntity, nodes: List<NodeEntity>): List<Int> {
        val removedNums = mutableListOf<Int>()
        val previous = getMyNodeEntity()
        if (previous != null && previous.myNodeNum != mi.myNodeNum) {
            migrateLocalNodeIdentity(previous, mi, nodes.find { it.num == mi.myNodeNum })
            removedNums += previous.myNodeNum
        }
        clearMyNodeInfo()
        setMyNodeInfo(mi)
        // Only the radio can say a node went unheard, so a row it no longer holds rests at heard; the dump below
        // rewrites the flag on every row it does hold.
        markAllHeardOnCurrentLora()
        putAll(getVerifiedNodesForUpsert(nodes, selfNum = mi.myNodeNum, removedNums = removedNums))
        return removedNums
    }

    /**
     * Backfills longName and shortName columns from the user protobuf for nodes where these columns are NULL. This
     * ensures search functionality works for all nodes. Skips placeholder/default users (hwModel == UNSET).
     */
    @Transaction
    suspend fun backfillDenormalizedNames() {
        val nodes = getAllNodesSnapshot()
        val nodesToUpdate =
            nodes
                .filter { node ->
                    // Only backfill if columns are NULL AND the user is not a placeholder (hwModel != UNSET)
                    (node.longName == null || node.shortName == null) && node.user.hw_model != HardwareModel.UNSET
                }
                .map { node -> node.copy(longName = node.user.long_name, shortName = node.user.short_name) }
        if (nodesToUpdate.isNotEmpty()) {
            putAll(nodesToUpdate)
        }
    }

    @Query("SELECT * FROM nodes")
    suspend fun getAllNodesSnapshot(): List<NodeEntity>
}

/** The name firmware gives a node that has not set one, compiled once for the upsert path. */
private val DEFAULT_NODE_NAME = Regex("^Meshtastic [0-9a-fA-F]{4}$")
