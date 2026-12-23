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
package org.meshtastic.core.service

import org.meshtastic.proto.Constants

/**
 * Public intent contract for sending text messages from permitted Android automation apps (e.g. Tasker, MacroDroid,
 * Automate).
 *
 * Callers must hold `<applicationId>.permission.SEND_TEXT` and the user must opt in via Settings before sends are
 * accepted.
 */
object SendTextContract {
    /** Broadcast action accepted by [SendTextBroadcastReceiver]. */
    const val ACTION_SEND_TEXT = "org.meshtastic.action.SEND_TEXT"

    /**
     * Runtime (`dangerous`) permission suffix gating [ACTION_SEND_TEXT], declared as
     * `<applicationId>.permission.SEND_TEXT` so debug and release builds can coexist on the same device.
     */
    const val PERMISSION_SEND_TEXT_SUFFIX = ".permission.SEND_TEXT"

    /** Supported intent contract version (v1). */
    const val PROTOCOL_VERSION = 1

    // Input extras
    const val EXTRA_TEXT = "text"
    const val EXTRA_CHANNEL = "channel"
    const val EXTRA_TO = "to"
    const val EXTRA_WANT_ACK = "want_ack"
    const val EXTRA_VERSION = "version"
    const val EXTRA_PENDING_INTENT = "pending_intent"

    // Result extras delivered via EXTRA_PENDING_INTENT
    const val EXTRA_RESULT_STATUS = "status"
    const val EXTRA_RESULT_PACKET_ID = "packet_id"
    const val EXTRA_RESULT_ERROR = "error"
    const val EXTRA_RESULT_RETRY_AFTER_SECONDS = "retry_after_seconds"

    // Result statuses
    const val STATUS_QUEUED = "queued"
    const val STATUS_ACKED = "acked"
    const val STATUS_FAILED = "failed"

    // Failure error codes
    const val ERROR_DISABLED = "disabled"
    const val ERROR_UNSUPPORTED_VERSION = "unsupported_version"
    const val ERROR_INVALID_TEXT = "invalid_text"
    const val ERROR_MESSAGE_TOO_LONG = "message_too_long"
    const val ERROR_INVALID_DESTINATION = "invalid_destination"
    const val ERROR_NOT_CONNECTED = "not_connected"
    const val ERROR_RATE_LIMITED = "rate_limited"
    const val ERROR_TRANSPARENT_MODE = "transparent_mode"
    const val ERROR_REFUSED = "refused"
    const val ERROR_DELIVERY_FAILED = "delivery_failed"
    const val ERROR_ACK_PROOF_INVALID = "ack_proof_invalid"
    const val ERROR_QUEUE_TIMEOUT = "queue_timeout"
    const val ERROR_TIMEOUT = "timeout"
    const val ERROR_SEND_FAILED = "send_failed"

    /** Same UTF-8 byte ceiling as the send path (233-byte Data payload minus 5-byte text Data framing). */
    private const val TEXT_DATA_ENVELOPE_BYTES = 5
    val MAX_MESSAGE_BYTES = Constants.DATA_PAYLOAD_LEN.value - TEXT_DATA_ENVELOPE_BYTES

    const val MIN_CHANNEL_INDEX = 0
    const val MAX_CHANNEL_INDEX = 7
}

/** Parsed fields from a [SendTextContract.ACTION_SEND_TEXT] broadcast. */
data class SendTextRequest(
    val text: String?,
    val channel: Int? = null,
    val to: String? = null,
    val wantAck: Boolean = true,
    val version: Int = SendTextContract.PROTOCOL_VERSION,
)

/** Outcome events delivered back to an optional caller-supplied callback. */
sealed interface SendTextCallbackEvent {
    data class Queued(val packetId: Int) : SendTextCallbackEvent

    data class Acked(val packetId: Int) : SendTextCallbackEvent

    data class Failed(val error: String, val packetId: Int? = null, val retryAfterSeconds: Int? = null) :
        SendTextCallbackEvent
}
