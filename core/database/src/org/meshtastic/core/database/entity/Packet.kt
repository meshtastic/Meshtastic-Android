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
package org.meshtastic.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Relation
import okio.ByteString
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.util.getShortDateTime

data class PacketEntity(
    @Embedded val packet: Packet,
    @Relation(entity = ReactionEntity::class, parentColumns = ["packet_id"], entityColumns = ["reply_id"])
    val reactions: List<ReactionEntity>,
) {
    /**
     * Maps this row to the message the UI displays. [source] is the opaque token of the database the row came from; the
     * pager passes the generation's own database so the row's token always names its actual supplier.
     */
    suspend fun toMessage(getNode: suspend (userId: String?) -> Node, source: DatabaseSource? = null) = with(packet) {
        val node = getNode(data.from)
        val isFromLocal = node.user.id == NodeAddress.ID_LOCAL || (myNodeNum != 0 && node.num == myNodeNum)
        Message(
            uuid = uuid,
            receivedTime = received_time,
            node = node,
            fromLocal = isFromLocal,
            text = data.text.orEmpty(),
            meshTime = data.time,
            time = getShortDateTime(data.time.takeIf { it > 0 } ?: received_time),
            snr = snr,
            rssi = rssi,
            hopsAway = hopsAway,
            read = read,
            status = data.status,
            routingError = routingError,
            packetId = packetId,
            emojis =
            reactions
                .filter { it.myNodeNum == myNodeNum || it.myNodeNum == 0 }
                .filter { it.belongsTo(packet) }
                // myNodeNum is part of the reactions primary key, so the legacy 0 bucket can hold the same
                // (user, emoji) as this node's. The UI keys reaction rows on that pair, so keep one — the
                // current node's, which carries the live delivery status.
                .sortedBy { it.myNodeNum == 0 }
                .distinctBy { it.userId to it.emoji }
                .toReaction(getNode),
            replyId = data.replyId,
            viaMqtt = data.viaMqtt,
            relayNode = data.relayNode,
            relays = data.relays,
            filtered = filtered,
            transportMechanism = data.transportMechanism,
            xeddsaSigned = data.xeddsaSigned,
            channelKeyEncrypted =
            !isFromLocal &&
                ContactKey(contact_key).channelOrNull == NodeAddress.PKC_CHANNEL_INDEX &&
                data.channel != NodeAddress.PKC_CHANNEL_INDEX,
            ackProofStatus = data.ackProofStatus,
            translatedText = translatedText,
            showTranslated = showTranslated,
            source = source,
        )
    }
}

/**
 * A reaction references its parent by mesh packet ID, which is only unique per sender. The wire format does not carry
 * the parent's sender, but it does carry enough addressing information to keep reactions scoped to the conversation in
 * which they were sent. Legacy rows without addressing metadata retain the historical ID-only behavior.
 */
@Suppress("ReturnCount")
private fun ReactionEntity.belongsTo(packet: Packet): Boolean {
    if (to == null || userId.isEmpty()) return true

    val sender = NodeAddress.fromString(userId)
    val recipient = NodeAddress.fromString(to)
    val packetContact = ContactKey(packet.contact_key)
    val isLegacyInboundPkiChannel =
        packetContact.channel == NodeAddress.PKC_CHANNEL_INDEX &&
            channel == 0 &&
            status == MessageStatus.RECEIVED &&
            recipient !is NodeAddress.Broadcast
    // A retired conversation has no live slot, so there is no index to compare against; it is frozen and receives no
    // new packets, which leaves the addressing check below as sufficient scoping.
    if (!packetContact.isRetired && packetContact.channel != channel && !isLegacyInboundPkiChannel) return false

    val senderIsLocal =
        status != MessageStatus.RECEIVED ||
            sender is NodeAddress.Local ||
            (myNodeNum != 0 && sender is NodeAddress.ByNum && sender.num == myNodeNum)
    val reactionContact = if (recipient is NodeAddress.Broadcast || senderIsLocal) recipient else sender
    return reactionContact == packetContact.address
}

@Suppress("ConstructorParameterNaming")
@Entity(
    tableName = "packet",
    indices =
    [
        Index(value = ["myNodeNum"]),
        Index(value = ["port_num"]),
        Index(value = ["contact_key"]),
        Index(value = ["contact_key", "port_num", "received_time"]),
        Index(value = ["packet_id"]),
        Index(value = ["received_time"]),
        Index(value = ["filtered"]),
        Index(value = ["read"]),
    ],
)
data class Packet(
    @PrimaryKey(autoGenerate = true) val uuid: Long,
    @ColumnInfo(name = "myNodeNum", defaultValue = "0") val myNodeNum: Int,
    @ColumnInfo(name = "port_num") val port_num: Int,
    @ColumnInfo(name = "contact_key") val contact_key: String,
    @ColumnInfo(name = "received_time") val received_time: Long,
    @ColumnInfo(name = "read", defaultValue = "1") val read: Boolean,
    @ColumnInfo(name = "data") val data: DataPacket,
    @ColumnInfo(name = "packet_id", defaultValue = "0") val packetId: Int = 0,
    @ColumnInfo(name = "routing_error", defaultValue = "-1") var routingError: Int = -1,
    /** Null when the packet carried no snr. Rows written before schema 52 store 0 for both absent and 0 dB. */
    @ColumnInfo(name = "snr") val snr: Float? = null,
    /** Null when the radio reported no rssi. Rows written before schema 51 store 0 for both absent and 0 dBm. */
    @ColumnInfo(name = "rssi") val rssi: Int? = null,
    @ColumnInfo(name = "hopsAway", defaultValue = "-1") val hopsAway: Int = -1,
    @ColumnInfo(name = "sfpp_hash") val sfpp_hash: ByteString? = null,
    @ColumnInfo(name = "filtered", defaultValue = "0") val filtered: Boolean = false,
    @ColumnInfo(name = "message_text", defaultValue = "") val messageText: String = "",
    @ColumnInfo(name = "translated_text") val translatedText: String? = null,
    @ColumnInfo(name = "show_translated", defaultValue = "0") val showTranslated: Boolean = false,
)

@Suppress("ConstructorParameterNaming")
@Entity(tableName = "contact_settings")
data class ContactSettings(
    @PrimaryKey val contact_key: String,
    val muteUntil: Long = 0L,
    @ColumnInfo(name = "last_read_message_uuid") val lastReadMessageUuid: Long? = null,
    @ColumnInfo(name = "last_read_message_timestamp") val lastReadMessageTimestamp: Long? = null,
    @ColumnInfo(name = "filtering_disabled", defaultValue = "0") val filteringDisabled: Boolean = false,
    /** Unsent composer text for this conversation. Empty when there is nothing in progress. */
    @ColumnInfo(name = "draft", defaultValue = "''") val draft: String = "",
    /** Sorts this conversation above its unpinned siblings within its own list section. */
    @ColumnInfo(name = "pinned", defaultValue = "0") val pinned: Boolean = false,
    /**
     * The conversation's own label, set only for a retired channel. A live channel is labelled from the radio's channel
     * set by slot index, which stops working the moment the slot belongs to someone else — so the effective name is
     * captured here when the conversation is retired. Empty for every live conversation.
     */
    @ColumnInfo(name = "display_name", defaultValue = "''") val displayName: String = "",
) {
    @Ignore
    val isMuted
        get() = nowMillis <= muteUntil
}

@Suppress("ConstructorParameterNaming")
@Entity(
    tableName = "reactions",
    primaryKeys = ["myNodeNum", "reply_id", "user_id", "emoji"],
    indices = [Index(value = ["reply_id"]), Index(value = ["packet_id"])],
)
data class ReactionEntity(
    @ColumnInfo(name = "myNodeNum", defaultValue = "0") val myNodeNum: Int = 0,
    @ColumnInfo(name = "reply_id") val replyId: Int,
    @ColumnInfo(name = "user_id") val userId: String,
    val emoji: String,
    val timestamp: Long,
    /** Null when the packet carried no snr. Rows written before schema 52 store 0 for both absent and 0 dB. */
    @ColumnInfo(name = "snr") val snr: Float? = null,
    /** Null when the radio reported no rssi. Rows written before schema 51 store 0 for both absent and 0 dBm. */
    @ColumnInfo(name = "rssi") val rssi: Int? = null,
    @ColumnInfo(name = "hopsAway", defaultValue = "-1") val hopsAway: Int = -1,
    @ColumnInfo(name = "packet_id", defaultValue = "0") val packetId: Int = 0,
    @ColumnInfo(name = "status", defaultValue = "0") val status: MessageStatus = MessageStatus.UNKNOWN,
    @ColumnInfo(name = "routing_error", defaultValue = "0") val routingError: Int = 0,
    @ColumnInfo(name = "relays", defaultValue = "0") val relays: Int = 0,
    @ColumnInfo(name = "relay_node") val relayNode: Int? = null,
    @ColumnInfo(name = "to") val to: String? = null,
    @ColumnInfo(name = "channel", defaultValue = "0") val channel: Int = 0,
    @ColumnInfo(name = "sfpp_hash") val sfpp_hash: ByteString? = null,
    @ColumnInfo(name = "xeddsa_signed", defaultValue = "0") val xeddsaSigned: Boolean = false,
    @ColumnInfo(name = "ack_proof_status", defaultValue = "0") val ackProofStatus: Int = 0,
    /** Rows written before schema 67 read as not via MQTT, with a null transport. */
    @ColumnInfo(name = "via_mqtt", defaultValue = "0") val viaMqtt: Boolean = false,
    @ColumnInfo(name = "transport_mechanism") val transportMechanism: Int? = null,
)

suspend fun ReactionEntity.toReaction(getNode: suspend (userId: String?) -> Node?): Reaction {
    val user = getNode(userId)?.user ?: org.meshtastic.proto.User.Builder().also { wb -> wb.id = userId }.build()
    return Reaction(
        replyId = replyId,
        user = user,
        emoji = emoji,
        timestamp = timestamp,
        snr = snr,
        rssi = rssi,
        hopsAway = hopsAway,
        packetId = packetId,
        status = status,
        routingError = routingError,
        relays = relays,
        relayNode = relayNode,
        to = to,
        channel = channel,
        sfppHash = sfpp_hash,
        xeddsaSigned = xeddsaSigned,
        ackProofStatus = ackProofStatus,
        viaMqtt = viaMqtt,
        transportMechanism = transportMechanism,
    )
}

suspend fun List<ReactionEntity>.toReaction(getNode: suspend (userId: String?) -> Node?) =
    this.map { it.toReaction(getNode) }
