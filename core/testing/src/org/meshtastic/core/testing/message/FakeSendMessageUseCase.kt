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

import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase

/** Records each send and answers with [outcome], or throws [failure] when set. */
class FakeSendMessageUseCase : SendMessageUseCase {
    data class Sent(val text: String, val contactKey: String, val replyId: Int?)

    val sent = mutableListOf<Sent>()
    val sentSources = mutableListOf<DatabaseSource?>()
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
    ): SendMessageOutcome {
        sent += Sent(text, contactKey, replyId)
        sentSources += expectedSource
        failure?.let { throw it }
        return outcome
    }

    override suspend fun resend(uuid: Long, contactKey: String, source: DatabaseSource?): SendMessageOutcome {
        resent += Resent(uuid, contactKey, source)
        resendFailure?.let { throw it }
        return outcome
    }
}
