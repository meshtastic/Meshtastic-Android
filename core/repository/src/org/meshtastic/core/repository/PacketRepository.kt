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

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.proto.MeshPacket
import kotlin.jvm.JvmInline

/** Stable identity of one persisted packet row within its owning node database. */
data class PersistedPacketId(val myNodeNum: Int, val uuid: Long)

/**
 * Stable identity of the backing database storage incarnation a queued row belongs to. Legitimate pool reopens of the
 * same stored database share one identity, while a recreated storage after deletion or replacement gets a fresh one; a
 * process restart mints fresh tokens and reconnect enumeration rebinds queued rows. It is not a per-handle
 * [DatabaseSource] token, a database handle, or a row value, so work and recovery stay bound to the same storage
 * incarnation across handle generations.
 */
@JvmInline
value class DatabaseOwner(val storageIdentity: String) {
    /**
     * Stable opaque binding for durable work: the storage identity is hashed so work input and unique names never carry
     * a raw database name or path, while reopens of the same backing storage still derive the same token.
     */
    fun opaqueToken(): String = storageIdentity.encodeUtf8().sha256().hex()
}

/** A newly persisted queued row together with the opaque owner token of its originating storage. */
data class PersistedQueuedPacket(val id: PersistedPacketId, val ownerToken: String)

/** Outcome of claiming one persisted queued row in the current database. */
sealed interface QueuedClaim {
    /**
     * This caller owns the send: the row was QUEUED and has been persisted as ENROUTE. [persisted] carries the claiming
     * handle's token for radio admission; [owner] binds rollback and recovery to its backing storage.
     */
    data class Claimed(val persisted: PersistedPacket, val owner: DatabaseOwner) : QueuedClaim {
        val id: PersistedPacketId
            get() = persisted.id

        val packet: DataPacket
            get() = persisted.packet

        val source: DatabaseSource?
            get() = persisted.source

        /** Process-local token of this claim attempt; stale completions never match a replacement claim. */
        val attemptToken: Long
            get() = persisted.attemptToken
    }

    /** The row already left QUEUED; the work is complete and must not send again. */
    data object AlreadyHandled : QueuedClaim

    /**
     * The current database holds a QUEUED row for this identity, but no owner is registered for it yet (for example
     * after a process restart before the reconnect requeue-all enumerates queued rows). Retry after registration.
     */
    data object PendingRegistration : QueuedClaim

    /**
     * The row has a deferred settlement bound to its owning storage which is not current yet. Retry when that storage
     * is current; the pending settlement is retained until it is applied or another path settles the row.
     */
    data object Deferred : QueuedClaim

    /** The row is missing, retired, ambiguous, or owned by another database; this work cannot proceed here. */
    data object Unavailable : QueuedClaim
}

/** Outcome of settling a claimed queued row after a definite pre-send refusal or permanent rejection. */
sealed interface QueuedSettlementOutcome {
    /** The row was settled in the current database. */
    data object Applied : QueuedSettlementOutcome

    /** The owning storage is unavailable or the claim was superseded; the retryable obligation remains pending. */
    data object Deferred : QueuedSettlementOutcome

    /** The claim is stale, ambiguous, or the row was already resolved; nothing may be retried or rewritten. */
    data object Rejected : QueuedSettlementOutcome
}

/**
 * The uuid of a conversation's first unread row together with the token of the database whose query produced it. Row
 * uuids are only unique within one database, so a consumer that marks a row by this uuid must check [source] against
 * the token its rows were published with: an anchor from a superseded database must never name a replacement row that
 * reused the uuid.
 */
data class UnreadAnchor(val source: DatabaseSource, val uuid: Long?)

/**
 * A persisted packet paired with the stable row identity needed by durable background work. [source] is the token of
 * the database whose read produced it, so work claimed under one database can re-admit its send against that same
 * generation at the radio submit. [attemptToken] identifies the active process-local claim while the row is ENROUTE, or
 * is 0 when no claim is recorded; stale completions never match a replacement claim even when its packet ID matches.
 */
data class PersistedPacket(
    val id: PersistedPacketId,
    val packet: DataPacket,
    val source: DatabaseSource? = null,
    val attemptToken: Long = 0L,
)

/** Immutable identity of one active queued-send attempt whose queue-stage projection may write its persisted row. */
data class QueuedSendAttempt(val id: PersistedPacketId, val packetId: Int, val attemptToken: Long)

/** Outcome of resolving and conditionally applying an outgoing queue-stage status. */
sealed interface OutgoingQueueStatusResult {
    /** The row resolved; [packet] is the stored row as read before any status update. */
    data class Resolved(val packet: PersistedPacket) : OutgoingQueueStatusResult

    /** The expected queued attempt was superseded; nothing was written, retired, or cleared. */
    data object StaleAttempt : OutgoingQueueStatusResult

    /** The admitted database is not the originating storage; nothing was written, retired, or cleared. */
    data object ForeignStorage : OutgoingQueueStatusResult

    /** The row is not persisted yet or its outgoing mesh identity is ambiguous. */
    data object Unresolved : OutgoingQueueStatusResult
}

/** Outcome of resolving and conditionally applying an outgoing reaction queue-stage status. */
sealed interface OutgoingReactionQueueStatusResult {
    /** The reaction resolved; [reaction] is the stored row as read before any status update. */
    data class Resolved(val reaction: PersistedReaction) : OutgoingReactionQueueStatusResult

    /** The admitted database is not the originating storage; nothing was written. */
    data object ForeignStorage : OutgoingReactionQueueStatusResult

    /** No non-received reaction row carries the packet ID, or it matches more than one such row. */
    data object Unresolved : OutgoingReactionQueueStatusResult
}

/** Stable identity of one persisted reaction row within its owning node database. */
data class PersistedReactionId(val myNodeNum: Int, val replyId: Int, val userId: String, val emoji: String)

/** A persisted reaction paired with the exact row identity needed by durable background work. */
data class PersistedReaction(val id: PersistedReactionId, val reaction: Reaction)

/**
 * Repository interface for managing mesh packets and message history.
 *
 * This component provides methods for persisting received packets, querying message history, tracking unread counts,
 * and managing contact-specific settings. It supports both reactive (Flow) and one-shot (suspend) queries.
 */
@Suppress("TooManyFunctions")
interface PacketRepository {
    /** Reactive flow of all persisted waypoints (GPS locations). */
    fun getWaypoints(): Flow<List<DataPacket>>

    /** Reactive flow of all conversation contacts, keyed by their contact identifier. */
    fun getContacts(): Flow<Map<String, DataPacket>>

    /** Reactive paged flow of conversation contacts, each paired with its stored contact key. */
    fun getContactsPaged(): Flow<PagingData<Pair<String, DataPacket>>>

    /** Returns the total number of messages in a conversation. */
    suspend fun getMessageCount(contact: String): Int

    /** Returns the count of unread messages in a conversation. */
    suspend fun getUnreadCount(contact: String): Int

    /**
     * Returns the count of unread messages in [contact] as the database whose token is [source] holds it. A null or
     * superseded token reads nothing and returns null: a decision taken after an acknowledgment must come from the
     * acknowledged database, never from whatever the replacement stores for the same contact.
     */
    suspend fun getUnreadCount(contact: String, source: DatabaseSource?): Int?

    /** Reactive flow of the unread message count in a conversation. */
    fun getUnreadCountFlow(contact: String): Flow<Int>

    /** Reactive flow of the conversation's first unread row, tagged with the database that supplied it. */
    fun getFirstUnreadMessageAnchor(contact: String): Flow<UnreadAnchor>

    /** Reactive flow indicating whether a conversation has any unread messages. */
    fun hasUnreadMessages(contact: String): Flow<Boolean>

    /** Reactive flow of the total unread message count across all conversations. */
    fun getUnreadCountTotal(): Flow<Int>

    /** Clears the unread status for messages in a conversation up to the given timestamp. */
    suspend fun clearUnreadCount(contact: String, timestamp: Long)

    /** Clears the unread status for all messages across all conversations. */
    suspend fun clearAllUnreadCounts()

    /** Updates the identifier of the last read message in a conversation. */
    suspend fun updateLastReadMessage(contact: String, messageUuid: Long, lastReadTimestamp: Long)

    /**
     * Admits the automatic read acknowledgment for [contact] as one write against the database whose token is [source]:
     * the watermark guard is read from that database's own contact settings, and the unread clear and the last-read
     * marker land together or not at all, so a database switch mid-flight can never mark unseen rows read or split the
     * acknowledgment across two databases. Returns true only when the acknowledgment advanced the watermark and both
     * writes landed; a null or superseded token, or a timestamp the admitted watermark already covers, writes nothing
     * and returns false.
     */
    suspend fun markConversationRead(
        contact: String,
        messageUuid: Long,
        lastReadTimestamp: Long,
        source: DatabaseSource?,
    ): Boolean

    /**
     * Returns all packets currently queued for transmission, each with its stable persisted-row identity and the opaque
     * owner token of the storage whose admitted handle enumerated it.
     */
    suspend fun getQueuedPackets(): List<PersistedQueuedPacket>

    /** Returns all sent packets still awaiting a routing ACK/NAK, including stable persisted-row identities. */
    suspend fun getEnroutePackets(): List<PersistedPacket>

    /**
     * Returns the process-local attempt token currently owning [id] on the active storage, or null when no active claim
     * is registered there. Callers arm timeouts with this token so a stale timer cannot settle a replacement claim.
     */
    suspend fun getActiveAttemptToken(id: PersistedPacketId): Long?

    /**
     * Whether [claim] still names the active queued-send attempt in its owning storage: the registered active claim
     * must carry the same row identity, storage owner, attempt packet ID, and nonzero attempt token, and the claim's
     * source must still name the current database handle. A settled, superseded, or foreign-storage claim is false.
     */
    suspend fun isCurrentQueuedClaim(claim: QueuedClaim.Claimed): Boolean

    /**
     * Runs the non-suspending [block] only while [claim] still names the active queued-send attempt in the current
     * database storage: the same handle token, storage owner, row identity, attempt packet ID, and nonzero attempt
     * token must still own the row. Validation and [block] run under the same per-pool admission lock as claim, resend,
     * and settlement, so a requeue or settlement cannot interleave between the check and a synchronous radio submit.
     * The lock is held only across [block], which must not suspend or perform database I/O. Returns [block]'s result,
     * or null when the claim is not current.
     */
    suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T?

    /** Returns all sent reactions still awaiting a routing ACK/NAK, including stable persisted-row identities. */
    suspend fun getEnrouteReactions(): List<PersistedReaction>

    /**
     * Atomically marks a still-[MessageStatus.ENROUTE] packet as failed with [routingError], leaving it untouched if an
     * ACK/NAK already resolved it or a retry resent it under a packet ID other than [packetId]. [armedSource] is the
     * source of the database the timeout was armed on; the write applies only while the admitted database shares its
     * backing storage incarnation ([DatabaseSource.sameStorageKey]), so a pool reopen over the same stored database
     * still settles while a replacement or restored storage is untouched. When [expectedAttemptToken] is non-zero, the
     * write applies only while that claim attempt still owns the row, so a timeout armed for an earlier attempt can
     * never overwrite a replacement claim that reused the packet ID. A null or zero token never times out a row that
     * has an active registered claim.
     *
     * @return true if the packet was timed out.
     */
    suspend fun timeOutEnroutePacket(
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
        expectedAttemptToken: Long? = null,
    ): Boolean

    /**
     * Atomically marks a still-[MessageStatus.ENROUTE] reaction as failed with [routingError], leaving it untouched if
     * an ACK/NAK already resolved it or a retry resent it under a packet ID other than [packetId]. [armedSource] is the
     * source of the database the timeout was armed on; the write applies only while the admitted database shares its
     * backing storage incarnation ([DatabaseSource.sameStorageKey]).
     *
     * @return true if a reaction was timed out.
     */
    suspend fun timeOutEnrouteReaction(
        id: PersistedReactionId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
    ): Boolean

    /**
     * Persists a packet in the database.
     *
     * @param myNodeNum The local node number at the time of receipt.
     * @param contactKey The identifier of the associated conversation.
     * @param packet The [DataPacket] to save.
     * @param receivedTime The timestamp (ms) the packet was received.
     * @param read Whether the packet should be marked as already read.
     * @param filtered Whether the packet was filtered by message rules.
     */
    suspend fun savePacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean = true,
        filtered: Boolean = false,
    ): PersistedPacketId

    /**
     * Persists a queued packet and returns the opaque owner token captured from the storage handle that received the
     * insert, so every enqueue binds to that storage even if another database publishes before the caller enqueues the
     * work.
     */
    suspend fun saveQueuedPacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean = true,
        filtered: Boolean = false,
    ): PersistedQueuedPacket

    /**
     * Persists a queued packet only while [source] is still the database the insert runs against, returning null
     * instead of writing into a replacement database when the capture is superseded. The returned owner token is
     * captured from the same admitting handle as the insert.
     *
     * When [clearDraftMatching] is non-null, the stored draft of [contactKey] is read in the same transaction as the
     * insert and cleared when the token is still live and the stored text equals its positively known
     * [DraftClear.priorStoredDraft] or [DraftClear.text] modulo surrounding whitespace, targeting the exact stored
     * bytes read: an accepted composer send retires its stored draft on the admitted database before any scheduling can
     * move on, so the clear is durable even when acceptance settles after the composer moved to another database. An
     * invalidated [DraftClear] or a draft a newer edit already replaced is preserved, and a refused or superseded save
     * clears nothing. Only meaningful with a non-null [source]; the unbound [saveQueuedPacket] never clears.
     */
    suspend fun saveQueuedPacketAdmitted(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean = true,
        filtered: Boolean = false,
        source: DatabaseSource,
        clearDraftMatching: DraftClear? = null,
    ): PersistedQueuedPacket?

    /**
     * Returns a reactive flow of messages for a conversation that follows the active database across device switches.
     *
     * @param contact The conversation identifier.
     * @param limit Optional maximum number of messages to return.
     * @param includeFiltered Whether to include messages that were marked as filtered.
     * @param getNode Callback to fetch node info for message sender attribution.
     */
    fun getMessagesFrom(
        contact: String,
        limit: Int? = null,
        includeFiltered: Boolean = true,
        getNode: suspend (String?) -> Node,
    ): Flow<List<Message>>

    /** Returns a paged flow of messages for a conversation. */
    fun getMessagesFromPaged(contact: String, getNode: suspend (String?) -> Node): Flow<PagingData<Message>>

    /**
     * Returns a paged flow of messages for a conversation. [showFiltered] is the screen's toggle only; the pager
     * composes it with the conversation's filteringDisabled setting read from each generation's own database, so a
     * database switch loads with that database's effective filter instead of carrying the previous one over.
     */
    fun getMessagesFromPaged(
        contactKey: String,
        showFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<PagingData<Message>>

    /** Updates the transmission status of a packet. */
    suspend fun updateMessageStatus(d: DataPacket, m: MessageStatus)

    /** Updates exactly one persisted packet row without relying on its mesh packet ID. */
    suspend fun updateMessageStatus(id: PersistedPacketId, status: MessageStatus)

    /**
     * Atomically claims a stable queued row for sending in the current database. [QueuedClaim.Claimed] means this
     * caller owns the send and the row is now ENROUTE; [QueuedClaim.AlreadyHandled] means it already left QUEUED and
     * the work is complete; [QueuedClaim.PendingRegistration] means a current QUEUED row has no registered owner yet
     * and the caller should retry after reconnect registration; [QueuedClaim.Deferred] means a deferred recovery bound
     * to the expected owning storage is still pending and the caller should retry once that storage is current;
     * [QueuedClaim.Unavailable] means the row is missing, retired, ambiguous, or owned by another backing database. A
     * uuid-colliding QUEUED row in another database is never consumed; a pending recovery for the claimed row is
     * applied in the claim's transaction.
     */
    suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String? = null): QueuedClaim

    /** Legacy equivalent of [claimQueuedPacket], available only when the mesh packet ID identifies exactly one row. */
    suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String? = null): QueuedClaim

    /**
     * Restores the exact claimed row to QUEUED only if the claim is still the active attempt, the row is still ENROUTE
     * under its attempt packet ID, and the claim is known to have been refused before radio admission
     * ([refusedBeforeSend]). An ambiguous or admitted result returns [QueuedSettlementOutcome.Rejected] and never
     * requeues. When the claiming storage is not current or write admission is unavailable, a valid definite refusal
     * records a retryable obligation bound to the claim attempt and returns [QueuedSettlementOutcome.Deferred]; it is
     * applied when that storage next becomes current or reopens without writing to another database. A stale attempt
     * returns [QueuedSettlementOutcome.Rejected] and never creates or rewrites another attempt's state.
     */
    suspend fun rollbackEnroutePacket(claim: QueuedClaim.Claimed, refusedBeforeSend: Boolean): QueuedSettlementOutcome

    /**
     * Permanently fails the exact active claimed row after a definite pre-submit rejection of invalid data. Only a row
     * still ENROUTE under the claimed packet ID and attempt changes to [MessageStatus.ERROR], so a racing ACK, timeout,
     * or newer claim wins. When the claiming storage is not current or write admission is unavailable, a valid claim
     * records a retryable failure obligation and returns [QueuedSettlementOutcome.Deferred]; it applies when that
     * storage next becomes current or reopens without writing to another database. Stale attempts return
     * [QueuedSettlementOutcome.Rejected].
     */
    suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome

    /**
     * Suspends while [id] has a deferred settlement bound to [ownerToken] and that owning storage is not current.
     * Returns true once the owning storage is current and the deferred attempt can be claimed, including when another
     * path already applied its requeue and registered the row for that owner; returns false when the obligation settled
     * without retryable queued work for that owner. Holds no database lock while waiting.
     */
    suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean

    /**
     * Updates the single persisted row matching an outgoing mesh packet and returns its stable identity. Returns null
     * when the row has not been persisted yet or when the mesh identity is ambiguous, so callers can retry without
     * updating the wrong packet.
     */
    suspend fun updateOutgoingMessageStatus(packet: MeshPacket, status: MessageStatus): PersistedPacketId?

    /**
     * Resolves the single persisted row matching an outgoing mesh packet without changing its status. Returns null when
     * the row is not present yet or the available packet identity is ambiguous.
     */
    suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket?

    /**
     * Atomically resolves and conditionally applies a queue-stage packet status, returning the pre-update row. Returns
     * [OutgoingQueueStatusResult.Unresolved] when the row is not persisted yet or when the mesh identity matches more
     * than one row. A non-null [routingError] is stored with the status when the status applies.
     *
     * When [expectedAttempt] is supplied, only that exact active queued-send attempt may write: if the row, packet ID,
     * or attempt token was superseded (for example by a requeue and reclaim that reused the row and packet ID), the
     * call changes no row and clears no claim, returning [OutgoingQueueStatusResult.StaleAttempt].
     *
     * [source] is the token of the database the projection originated on. The write applies only while the admitted
     * database shares its backing storage incarnation ([DatabaseSource.sameStorageKey]), otherwise the call returns
     * [OutgoingQueueStatusResult.ForeignStorage] without changing a row or claim.
     */
    suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int? = null,
        expectedAttempt: QueuedSendAttempt? = null,
    ): OutgoingQueueStatusResult

    /**
     * Atomic reaction equivalent of [applyOutgoingQueueStatus], with the same originating-storage admission. Returns
     * [OutgoingReactionQueueStatusResult.Unresolved] when no non-received reaction row carries [packetId] or when
     * [packetId] matches more than one such row.
     */
    suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int? = null,
    ): OutgoingReactionQueueStatusResult

    /** Updates the identifier of a persisted packet. */
    suspend fun updateMessageId(d: DataPacket, id: Int)

    /**
     * Persists the on-device translation of a message and switches it to display the translation, admitted only when
     * [source] is the token of the database the write is admitted against. A null or superseded token writes nothing,
     * even when the active database changed while the request was in flight.
     */
    suspend fun setMessageTranslation(uuid: Long, translatedText: String, source: DatabaseSource?)

    /**
     * Toggles whether a translated message displays the translation or the original text, admitted only when [source]
     * is the token of the database the write is admitted against. A null or superseded token writes nothing.
     */
    suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean, source: DatabaseSource?)

    /**
     * Deletes messages by their database UUIDs, admitted only when [source] is the token of the database the write is
     * admitted against. A null or superseded token deletes nothing, even when the active database changed while the
     * request was in flight.
     */
    suspend fun deleteMessages(uuidList: List<Long>, source: DatabaseSource?)

    /**
     * Opaque token of the database currently supplying paged message rows. Invalidation only — never a row label: rows
     * carry their own token from the mapping inside their generation.
     */
    val currentMessageSource: Flow<DatabaseSource>

    /**
     * Token of the database one-shot writes are admitted against right now. This is admission authority, read fresh at
     * the acting moment — not the published [currentMessageSource], which exists for UI invalidation. A caller that
     * must refuse stale work before an effect runs compares against it and never holds it across a suspended network
     * operation; the effect's own write re-admits through its source-bound operation.
     */
    suspend fun activeSource(): DatabaseSource

    /**
     * Requeues message [uuid] in place: the row keeps its uuid and timestamp and takes the fresh [packetId] with a
     * QUEUED status. Returns the requeued row's stable identity together with the immutable owner token captured from
     * the admitted storage handle, or null when the row no longer exists (or the active database changed meanwhile,
     * since uuids are only unique within one database). Pre-commit failures propagate. The requeue reads and requeues
     * only the database whose token is [source]: a null or superseded token requeues nothing and runs no side effect,
     * so a captured row can never resend a replacement row that reused its uuid.
     */
    suspend fun resendMessage(uuid: Long, packetId: Int, source: DatabaseSource?): PersistedQueuedPacket?

    /** Deletes all messages and settings for the given contacts. */
    suspend fun deleteContacts(contactList: List<String>)

    /** Deletes a waypoint by its ID. */
    suspend fun deleteWaypoint(id: Int)

    /** Reactive flow of all contact settings (e.g., mute status). */
    fun getContactSettings(): Flow<Map<String, ContactSettings>>

    /** Returns the settings for a specific contact. */
    suspend fun getContactSettings(contact: String): ContactSettings

    /** Mutes the given contacts until the specified timestamp. */
    suspend fun setMuteUntil(contacts: List<String>, until: Long)

    /** Reactive flow of the number of filtered messages for a contact. */
    fun getFilteredCountFlow(contactKey: String): Flow<Int>

    /** Returns the total count of filtered messages for a contact. */
    suspend fun getFilteredCount(contactKey: String): Int

    /** Disables or enables message filtering for a specific contact. */
    suspend fun setContactFilteringDisabled(contactKey: String, disabled: Boolean)

    /**
     * Persists unsent composer text for [contactKey] so it survives leaving the screen, and shows in the list. Admitted
     * only when [source] is the token of the database the write is admitted against: a null or superseded token writes
     * nothing, so a debounced flush captured under one database can never enter a replacement database that reuses the
     * contact key — including when the two databases store equal text for it. Returns true when the write was admitted;
     * a refused write reports false.
     */
    suspend fun setDraft(contactKey: String, draft: String, source: DatabaseSource?): Boolean

    /**
     * Reads the stored draft of [contactKey] from the database whose token is [source]. A null or superseded token
     * reads nothing and returns null — the caller must not publish a draft it cannot attribute to the database it
     * captured, because the replacement's stored value would surface under the previous load's identity.
     */
    suspend fun getDraft(contactKey: String, source: DatabaseSource?): String?

    /** Pins or unpins conversations so they sort above their unpinned siblings. */
    suspend fun setPinned(contactKeys: List<String>, pinned: Boolean)

    /** Returns a conversation to unread: flips its newest message back and rewinds the read watermark past it. */
    suspend fun markContactUnread(contactKey: String)

    /** Clears all packet and message history from the database. */
    suspend fun clearPacketDB()

    /** Marks all messages from a specific sender as filtered or unfiltered. */
    suspend fun updateFilteredBySender(senderId: String, filtered: Boolean)

    /** Returns a packet by its mesh-layer packet ID. */
    suspend fun getPacketByPacketId(packetId: Int): DataPacket?

    /** Returns a packet by mesh-layer ID only when exactly one row has that ID in the current node database. */
    suspend fun getPacketByPacketIdIfUnique(packetId: Int): DataPacket?

    /** Returns exactly one persisted packet row by its node-scoped database identity. */
    suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket?

    /** Returns a packet by its internal database ID. */
    suspend fun getPacketById(id: Int): DataPacket?

    /** Inserts a packet into the database. */
    suspend fun insert(
        packet: DataPacket,
        myNodeNum: Int,
        contactKey: String,
        receivedTime: Long,
        read: Boolean = true,
        filtered: Boolean = false,
    )

    /** Updates an existing packet in the database, optionally setting a routing error code. */
    suspend fun update(packet: DataPacket, routingError: Int = -1)

    /** Persists a message reaction (emoji) received over the air, against whichever database is current. */
    suspend fun insertReaction(reaction: Reaction, myNodeNum: Int)

    /**
     * Persists our own reaction, admitted only when [source] is the token of the database the insert is admitted to; a
     * null or superseded token inserts nothing, so a reaction captured on one database can never land on a replacement
     * database's row that reused its packet id. Distinct from [insertReaction]: an incoming reaction carries no
     * captured token and is admitted against whichever database is current.
     */
    suspend fun insertLocalReaction(reaction: Reaction, myNodeNum: Int, source: DatabaseSource?)

    /** Updates an existing reaction. */
    suspend fun updateReaction(reaction: Reaction)

    /** Returns a reaction associated with a specific packet ID. */
    suspend fun getReactionByPacketId(packetId: Int): Reaction?

    /** Finds all packets matching a specific packet ID. */
    suspend fun findPacketsWithId(packetId: Int): List<DataPacket>

    /** Finds all reactions associated with a specific packet ID. */
    suspend fun findReactionsWithId(packetId: Int): List<Reaction>

    /**
     * Updates the Store-and-Forward PlusPlus (SFPP) status for packets.
     *
     * @param packetId The packet ID.
     * @param from The sender node number.
     * @param to The recipient node number.
     * @param hash The SFPP commit hash.
     * @param status The new SFPP-specific message status.
     * @param rxTime The receipt time from the mesh.
     * @param myNodeNum The local node number.
     */
    suspend fun updateSFPPStatus(
        packetId: Int,
        from: Int,
        to: Int,
        hash: ByteArray,
        status: MessageStatus,
        rxTime: Long,
        myNodeNum: Int?,
    )

    /** Updates the SFPP status of packets matching the given commit hash. */
    suspend fun updateSFPPStatusByHash(hash: ByteArray, status: MessageStatus, rxTime: Long)

    /**
     * Searches message history using full-text search.
     *
     * @param query The search text (will be sanitized for FTS5).
     * @param contactKey Optional contact key to scope search to a single conversation.
     * @param getNode Function to resolve node info by userId.
     * @return Flow emitting matching messages.
     */
    fun searchMessages(query: String, contactKey: String? = null, getNode: (String?) -> Node): Flow<List<Message>>
}
