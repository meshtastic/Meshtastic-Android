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
package org.meshtastic.core.model

import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.error
import org.meshtastic.core.resources.message_delivery_status
import org.meshtastic.core.resources.message_routing_error_admin_bad_session_key
import org.meshtastic.core.resources.message_routing_error_admin_bad_session_key_detail
import org.meshtastic.core.resources.message_routing_error_admin_public_key_unauthorized
import org.meshtastic.core.resources.message_routing_error_admin_public_key_unauthorized_detail
import org.meshtastic.core.resources.message_routing_error_bad_request
import org.meshtastic.core.resources.message_routing_error_bad_request_detail
import org.meshtastic.core.resources.message_routing_error_duty_cycle_limit
import org.meshtastic.core.resources.message_routing_error_duty_cycle_limit_detail
import org.meshtastic.core.resources.message_routing_error_got_nak_detail
import org.meshtastic.core.resources.message_routing_error_max_retransmit
import org.meshtastic.core.resources.message_routing_error_max_retransmit_detail
import org.meshtastic.core.resources.message_routing_error_no_channel
import org.meshtastic.core.resources.message_routing_error_no_channel_detail
import org.meshtastic.core.resources.message_routing_error_no_interface
import org.meshtastic.core.resources.message_routing_error_no_interface_detail
import org.meshtastic.core.resources.message_routing_error_no_response
import org.meshtastic.core.resources.message_routing_error_no_response_detail
import org.meshtastic.core.resources.message_routing_error_no_route_detail
import org.meshtastic.core.resources.message_routing_error_not_authorized
import org.meshtastic.core.resources.message_routing_error_not_authorized_detail
import org.meshtastic.core.resources.message_routing_error_pki_failed
import org.meshtastic.core.resources.message_routing_error_pki_failed_detail
import org.meshtastic.core.resources.message_routing_error_pki_send_fail_public_key
import org.meshtastic.core.resources.message_routing_error_pki_send_fail_public_key_detail
import org.meshtastic.core.resources.message_routing_error_pki_unknown_pubkey
import org.meshtastic.core.resources.message_routing_error_pki_unknown_pubkey_detail
import org.meshtastic.core.resources.message_routing_error_rate_limit_exceeded
import org.meshtastic.core.resources.message_routing_error_rate_limit_exceeded_detail
import org.meshtastic.core.resources.message_routing_error_timeout_detail
import org.meshtastic.core.resources.message_routing_error_too_large
import org.meshtastic.core.resources.message_routing_error_too_large_detail
import org.meshtastic.core.resources.message_send_error_connection_lost
import org.meshtastic.core.resources.message_send_error_connection_lost_detail
import org.meshtastic.core.resources.message_send_error_not_sent
import org.meshtastic.core.resources.message_send_error_not_sent_detail
import org.meshtastic.core.resources.message_send_error_radio_rejected
import org.meshtastic.core.resources.message_send_error_radio_rejected_detail
import org.meshtastic.core.resources.message_status_ack_proof_invalid
import org.meshtastic.core.resources.message_status_delivered
import org.meshtastic.core.resources.message_status_enroute
import org.meshtastic.core.resources.message_status_recipient_delivered
import org.meshtastic.core.resources.message_status_recipient_delivered_proven
import org.meshtastic.core.resources.message_status_relayed_not_confirmed
import org.meshtastic.core.resources.message_status_sfpp_confirmed
import org.meshtastic.core.resources.message_status_sfpp_routing
import org.meshtastic.core.resources.message_status_unknown
import org.meshtastic.core.resources.routing_error_admin_bad_session_key
import org.meshtastic.core.resources.routing_error_admin_public_key_unauthorized
import org.meshtastic.core.resources.routing_error_bad_request
import org.meshtastic.core.resources.routing_error_duty_cycle_limit
import org.meshtastic.core.resources.routing_error_got_nak
import org.meshtastic.core.resources.routing_error_max_retransmit
import org.meshtastic.core.resources.routing_error_no_channel
import org.meshtastic.core.resources.routing_error_no_interface
import org.meshtastic.core.resources.routing_error_no_response
import org.meshtastic.core.resources.routing_error_no_route
import org.meshtastic.core.resources.routing_error_none
import org.meshtastic.core.resources.routing_error_not_authorized
import org.meshtastic.core.resources.routing_error_pki_failed
import org.meshtastic.core.resources.routing_error_pki_send_fail_public_key
import org.meshtastic.core.resources.routing_error_pki_unknown_pubkey
import org.meshtastic.core.resources.routing_error_rate_limit_exceeded
import org.meshtastic.core.resources.routing_error_timeout
import org.meshtastic.core.resources.routing_error_too_large
import org.meshtastic.core.resources.security_ack_proof_failed
import org.meshtastic.core.resources.security_ack_proof_failed_info
import org.meshtastic.core.resources.security_ack_proof_no_key
import org.meshtastic.core.resources.security_ack_proof_no_key_info
import org.meshtastic.core.resources.security_ack_proof_verified
import org.meshtastic.core.resources.security_ack_proof_verified_info
import org.meshtastic.core.resources.unrecognized
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Routing

@Suppress("CyclomaticComplexMethod")
fun getStringResFrom(routingError: Int): StringResource = when (routingError) {
    Routing.Error.NONE.value -> Res.string.routing_error_none
    Routing.Error.NO_ROUTE.value -> Res.string.routing_error_no_route
    Routing.Error.GOT_NAK.value -> Res.string.routing_error_got_nak
    Routing.Error.TIMEOUT.value -> Res.string.routing_error_timeout
    Routing.Error.NO_INTERFACE.value -> Res.string.routing_error_no_interface
    Routing.Error.MAX_RETRANSMIT.value -> Res.string.routing_error_max_retransmit
    Routing.Error.NO_CHANNEL.value -> Res.string.routing_error_no_channel
    Routing.Error.TOO_LARGE.value -> Res.string.routing_error_too_large
    Routing.Error.NO_RESPONSE.value -> Res.string.routing_error_no_response
    Routing.Error.DUTY_CYCLE_LIMIT.value -> Res.string.routing_error_duty_cycle_limit
    Routing.Error.BAD_REQUEST.value -> Res.string.routing_error_bad_request
    Routing.Error.NOT_AUTHORIZED.value -> Res.string.routing_error_not_authorized
    Routing.Error.PKI_FAILED.value -> Res.string.routing_error_pki_failed
    Routing.Error.PKI_UNKNOWN_PUBKEY.value -> Res.string.routing_error_pki_unknown_pubkey
    Routing.Error.ADMIN_BAD_SESSION_KEY.value -> Res.string.routing_error_admin_bad_session_key
    Routing.Error.ADMIN_PUBLIC_KEY_UNAUTHORIZED.value -> Res.string.routing_error_admin_public_key_unauthorized
    Routing.Error.RATE_LIMIT_EXCEEDED.value -> Res.string.routing_error_rate_limit_exceeded
    Routing.Error.PKI_SEND_FAIL_PUBLIC_KEY.value -> Res.string.routing_error_pki_send_fail_public_key
    else -> Res.string.unrecognized
}

@Suppress("CyclomaticComplexMethod")
fun getMessageRoutingErrorStringResFrom(routingError: Int): StringResource = when (routingError) {
    Routing.Error.GOT_NAK.value,
    Routing.Error.TIMEOUT.value,
    Routing.Error.MAX_RETRANSMIT.value,
    -> Res.string.message_routing_error_max_retransmit

    Routing.Error.NO_CHANNEL.value -> Res.string.message_routing_error_no_channel

    Routing.Error.NO_INTERFACE.value -> Res.string.message_routing_error_no_interface

    Routing.Error.DUTY_CYCLE_LIMIT.value -> Res.string.message_routing_error_duty_cycle_limit

    Routing.Error.RATE_LIMIT_EXCEEDED.value -> Res.string.message_routing_error_rate_limit_exceeded

    Routing.Error.TOO_LARGE.value -> Res.string.message_routing_error_too_large

    Routing.Error.NO_RESPONSE.value -> Res.string.message_routing_error_no_response

    Routing.Error.BAD_REQUEST.value -> Res.string.message_routing_error_bad_request

    Routing.Error.NOT_AUTHORIZED.value -> Res.string.message_routing_error_not_authorized

    Routing.Error.PKI_FAILED.value -> Res.string.message_routing_error_pki_failed

    Routing.Error.PKI_UNKNOWN_PUBKEY.value -> Res.string.message_routing_error_pki_unknown_pubkey

    Routing.Error.PKI_SEND_FAIL_PUBLIC_KEY.value -> Res.string.message_routing_error_pki_send_fail_public_key

    Routing.Error.ADMIN_BAD_SESSION_KEY.value -> Res.string.message_routing_error_admin_bad_session_key

    Routing.Error.ADMIN_PUBLIC_KEY_UNAUTHORIZED.value ->
        Res.string.message_routing_error_admin_public_key_unauthorized

    LocalSendError.RADIO_REJECTED -> Res.string.message_send_error_radio_rejected

    LocalSendError.CONNECTION_LOST -> Res.string.message_send_error_connection_lost

    LocalSendError.NOT_SENT -> Res.string.message_send_error_not_sent

    else -> getStringResFrom(routingError)
}

@Suppress("CyclomaticComplexMethod")
fun getMessageRoutingErrorDetailResFrom(routingError: Int): StringResource? = when (routingError) {
    Routing.Error.NO_ROUTE.value -> Res.string.message_routing_error_no_route_detail

    Routing.Error.GOT_NAK.value -> Res.string.message_routing_error_got_nak_detail

    Routing.Error.TIMEOUT.value -> Res.string.message_routing_error_timeout_detail

    Routing.Error.MAX_RETRANSMIT.value -> Res.string.message_routing_error_max_retransmit_detail

    Routing.Error.NO_CHANNEL.value -> Res.string.message_routing_error_no_channel_detail

    Routing.Error.NO_INTERFACE.value -> Res.string.message_routing_error_no_interface_detail

    Routing.Error.DUTY_CYCLE_LIMIT.value -> Res.string.message_routing_error_duty_cycle_limit_detail

    Routing.Error.RATE_LIMIT_EXCEEDED.value -> Res.string.message_routing_error_rate_limit_exceeded_detail

    Routing.Error.TOO_LARGE.value -> Res.string.message_routing_error_too_large_detail

    Routing.Error.NO_RESPONSE.value -> Res.string.message_routing_error_no_response_detail

    Routing.Error.BAD_REQUEST.value -> Res.string.message_routing_error_bad_request_detail

    Routing.Error.NOT_AUTHORIZED.value -> Res.string.message_routing_error_not_authorized_detail

    Routing.Error.PKI_FAILED.value -> Res.string.message_routing_error_pki_failed_detail

    Routing.Error.PKI_UNKNOWN_PUBKEY.value -> Res.string.message_routing_error_pki_unknown_pubkey_detail

    Routing.Error.PKI_SEND_FAIL_PUBLIC_KEY.value -> Res.string.message_routing_error_pki_send_fail_public_key_detail

    Routing.Error.ADMIN_BAD_SESSION_KEY.value -> Res.string.message_routing_error_admin_bad_session_key_detail

    Routing.Error.ADMIN_PUBLIC_KEY_UNAUTHORIZED.value ->
        Res.string.message_routing_error_admin_public_key_unauthorized_detail

    LocalSendError.RADIO_REJECTED -> Res.string.message_send_error_radio_rejected_detail

    LocalSendError.CONNECTION_LOST -> Res.string.message_send_error_connection_lost_detail

    LocalSendError.NOT_SENT -> Res.string.message_send_error_not_sent_detail

    else -> null
}

fun getMessageStatusDetailRes(status: MessageStatus?, routingError: Int): StringResource? =
    if (status == MessageStatus.ERROR) getMessageRoutingErrorDetailResFrom(routingError) else null

/**
 * The ack proof rows the message detail sheet shows, or null when no proof was carried - the ordinary case, and every
 * ack from firmware that predates [MeshPacket.AckProofStatus].
 */
fun getAckProofStatusRes(ackProofStatus: Int): Pair<StringResource, StringResource>? =
    when (MeshPacket.AckProofStatus.fromValue(ackProofStatus)) {
        MeshPacket.AckProofStatus.ACK_PROOF_VALID ->
            Res.string.security_ack_proof_verified to Res.string.security_ack_proof_verified_info

        MeshPacket.AckProofStatus.ACK_PROOF_INVALID ->
            Res.string.security_ack_proof_failed to Res.string.security_ack_proof_failed_info

        MeshPacket.AckProofStatus.ACK_PROOF_NO_KEY ->
            Res.string.security_ack_proof_no_key to Res.string.security_ack_proof_no_key_info

        MeshPacket.AckProofStatus.ACK_PROOF_ABSENT,
        null,
        -> null
    }

/**
 * True when an ack carried a proof and it did not verify, which is an attempted forgery rather than a quiet absence.
 */
fun isAckProofForged(ackProofStatus: Int): Boolean =
    MeshPacket.AckProofStatus.fromValue(ackProofStatus) == MeshPacket.AckProofStatus.ACK_PROOF_INVALID

fun getMessageStatusStringRes(
    status: MessageStatus?,
    routingError: Int,
    isDirectMessage: Boolean = false,
    ackProofStatus: Int = 0,
): Pair<StringResource, StringResource> {
    val title =
        if (status == MessageStatus.ERROR && (routingError > 0 || LocalSendError.isLocal(routingError))) {
            Res.string.error
        } else {
            Res.string.message_delivery_status
        }
    val proven = MeshPacket.AckProofStatus.fromValue(ackProofStatus) == MeshPacket.AckProofStatus.ACK_PROOF_VALID
    val text =
        when {
            isAckProofForged(ackProofStatus) -> Res.string.message_status_ack_proof_invalid
            else -> messageStatusText(status, routingError, isDirectMessage, proven)
        }
    return title to text
}

private fun messageStatusText(
    status: MessageStatus?,
    routingError: Int,
    isDirectMessage: Boolean,
    proven: Boolean,
): StringResource = when (status) {
    MessageStatus.RECEIVED ->
        if (proven) {
            Res.string.message_status_recipient_delivered_proven
        } else {
            Res.string.message_status_recipient_delivered
        }

    MessageStatus.QUEUED -> Res.string.message_status_enroute

    MessageStatus.ENROUTE -> Res.string.message_status_enroute

    MessageStatus.SFPP_ROUTING -> Res.string.message_status_sfpp_routing

    MessageStatus.SFPP_CONFIRMED -> Res.string.message_status_sfpp_confirmed

    MessageStatus.DELIVERED ->
        if (isDirectMessage) {
            Res.string.message_status_relayed_not_confirmed
        } else {
            Res.string.message_status_delivered
        }

    MessageStatus.ERROR -> getMessageRoutingErrorStringResFrom(routingError)

    MessageStatus.UNKNOWN,
    null,
    -> Res.string.message_status_unknown
}

fun isMessageStatusRetryable(status: MessageStatus?, routingError: Int, isDirectMessage: Boolean = false): Boolean =
    when {
        status == MessageStatus.DELIVERED && isDirectMessage -> true
        status != MessageStatus.ERROR -> false
        routingError in nonRetryableMessageRoutingErrors -> false
        else -> true
    }

private val nonRetryableMessageRoutingErrors = setOf(Routing.Error.NO_CHANNEL.value, Routing.Error.TOO_LARGE.value)

data class Message(
    val uuid: Long,
    val receivedTime: Long,
    val node: Node,
    val text: String,
    val fromLocal: Boolean,
    val time: String,
    /**
     * Mesh time in epoch millis (the packet's `rx_time`) — the instant [time] renders. 0 when the radio never stamped
     * one (the packet carried no arrival time, or an old-firmware 0); read [displayTime] instead of this field so that
     * case falls back to [receivedTime].
     */
    val meshTime: Long = 0L,
    val read: Boolean,
    val status: MessageStatus?,
    val routingError: Int,
    val packetId: Int,
    val emojis: List<Reaction>,
    /** Signal-to-noise ratio in dB, or null when the packet carried no measurement. 0 dB is a valid reading. */
    val snr: Float?,
    /** Received signal strength, or null when the radio did not report one. 0 dBm is a valid reading. */
    val rssi: Int?,
    val hopsAway: Int,
    val replyId: Int?,
    val originalMessage: Message? = null,
    val viaMqtt: Boolean = false,
    val relayNode: Int? = null,
    val relays: Int = 0,
    val filtered: Boolean = false,
    /** The transport mechanism this packet arrived over (see [MeshPacket.TransportMechanism]). */
    val transportMechanism: Int = 0,
    /** True when the radio verified this broadcast's XEdDSA signature ([MeshPacket.xeddsa_signed]). */
    val xeddsaSigned: Boolean = false,
    /** A received message in a public-key conversation that arrived encrypted with a channel key instead. */
    val channelKeyEncrypted: Boolean = false,
    /** The radio's verdict on the ack that delivered this message (see [MeshPacket.AckProofStatus]). */
    val ackProofStatus: Int = 0,
    /** On-device translation of [text], persisted so the user can toggle back to it without re-translating. */
    val translatedText: String? = null,
    /** Whether the bubble currently displays [translatedText] instead of [text]. */
    val showTranslated: Boolean = false,
    /**
     * Opaque token of the loaded database that supplied this row, stamped by the message pager inside the generation it
     * mapped. It scopes selection, copy, and delete actions to the database the acting composition displayed and is
     * never persisted or saved; null on rows that did not come from the pager.
     */
    val source: DatabaseSource? = null,
) {
    /**
     * Epoch millis behind the displayed [time]: mesh time when the radio stamped one, otherwise the local
     * [receivedTime]. Use this for anything time-based the user can see, so an offline backlog sync — where every
     * packet shares one receipt instant — still reads as the conversation actually happened.
     */
    val displayTime: Long
        get() = meshTime.takeIf { it > 0 } ?: receivedTime

    /**
     * The text the UI displays (and copies): the persisted translation when [showTranslated] is set, except while
     * [searching] — search matches and highlights apply to the original [text].
     */
    fun displayedText(searching: Boolean = false): String =
        if (showTranslated && translatedText != null && !searching) translatedText else text

    fun getStatusStringRes(isDirectMessage: Boolean = false): Pair<StringResource, StringResource> =
        getMessageStatusStringRes(status, routingError, isDirectMessage, ackProofStatus)

    fun getStatusDetailRes(): StringResource? = getMessageStatusDetailRes(status, routingError)

    fun isStatusRetryable(isDirectMessage: Boolean = false): Boolean =
        isMessageStatusRetryable(status, routingError, isDirectMessage)
}
