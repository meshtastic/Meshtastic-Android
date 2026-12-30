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
package org.meshtastic.core.testing.message

import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.core.testing.packet.FakePacketRepository

/**
 * Records each send and answers with [outcome], or throws [failure] when set. When [packetRepository] is supplied, a
 * composer-bound queued send performs the repository's admitted queued save with its draft clear, so acceptance settles
 * against the persisted row and stored draft instead of a fake-only token transition.
 */
class FakeSendMessageUseCase(private val packetRepository: FakePacketRepository? = null) : SendMessageUseCase {
    data class Sent(val text: String, val contactKey: String, val replyId: Int?)

    val sent = mutableListOf<Sent>()
    val sentSources = mutableListOf<DatabaseSource?>()

    /** The submitted draft text each [invoke] carried, aligned with [sent]: null when no live token was passed. */
    val sentDrafts = mutableListOf<String?>()
    var outcome: SendMessageOutcome = SendMessageOutcome.Queued(1)
    var failure: Throwable? = null

    /** Every [resend] call as the uuid, contact key and the row's database token. */
    val resent = mutableListOf<Resent>()
    var resendFailure: Throwable? = null

    data class Resent(val uuid: Long, val contactKey: String, val source: DatabaseSource?)

    override suspend fun invoke(
        text: String,
        contactKey: String,
        replyId: Int?,
        expectedSource: DatabaseSource?,
        clearDraftMatching: DraftClear?,
    ): SendMessageOutcome {
        sent += Sent(text, contactKey, replyId)
        sentSources += expectedSource
        sentDrafts += clearDraftMatching?.text
        failure?.let { throw it }
        if (expectedSource != null) {
            admitExpectedSourceSend(text, contactKey, replyId, expectedSource, clearDraftMatching)?.let {
                return it
            }
        }
        return outcome
    }

    private suspend fun admitExpectedSourceSend(
        text: String,
        contactKey: String,
        replyId: Int?,
        expectedSource: DatabaseSource,
        clearDraftMatching: DraftClear?,
    ): SendMessageOutcome? {
        val repository = packetRepository
        val clear = clearDraftMatching
        if (repository == null || clear == null) {
            // A bound send marks its token here, where the admitted save starts: a cancellation delivered before this
            // point reads as pre-save and past it as possibly committed, matching the production repository's admitted
            // save boundary. A queued outcome models an admitted transaction that committed.
            clear?.markSaveStarted()
            if (outcome is SendMessageOutcome.Queued) {
                clear?.let { draft ->
                    if (draft.admitInsert()) draft.markSaveCommitted()
                }
            }
            return null
        }
        return if (outcome is SendMessageOutcome.Queued) {
            val queued =
                DataPacket(
                    to = contactKey,
                    channel = ContactKey(contactKey).channelOrNull ?: 0,
                    text = text,
                    replyId = replyId,
                )
                    .apply {
                        id = 1
                        status = MessageStatus.QUEUED
                    }
            val saved =
                repository.saveQueuedPacketAdmitted(
                    myNodeNum = 0,
                    contactKey = contactKey,
                    packet = queued,
                    receivedTime = 0L,
                    source = expectedSource,
                    clearDraftMatching = clear,
                )
            if (saved == null) SendMessageOutcome.Refused else null
        } else {
            null
        }
    }

    override suspend fun resend(uuid: Long, contactKey: String, source: DatabaseSource?): SendMessageOutcome {
        resent += Resent(uuid, contactKey, source)
        resendFailure?.let { throw it }
        return outcome
    }
}
