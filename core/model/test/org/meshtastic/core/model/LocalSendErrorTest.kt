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

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.error
import org.meshtastic.core.resources.message_delivery_status
import org.meshtastic.core.resources.unrecognized
import org.meshtastic.proto.Routing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LocalSendErrorTest {
    private val localErrors =
        listOf(LocalSendError.RADIO_REJECTED, LocalSendError.CONNECTION_LOST, LocalSendError.NOT_SENT)

    @Test
    fun `a send that failed before the mesh names its cause instead of Unrecognized`() {
        localErrors.forEach { routingError ->
            val (title, text) = getMessageStatusStringRes(MessageStatus.ERROR, routingError)
            assertEquals(Res.string.error, title, "title for $routingError")
            assertNotEquals(Res.string.unrecognized, text, "text for $routingError")
            assertNotNull(getMessageStatusDetailRes(MessageStatus.ERROR, routingError), "detail for $routingError")
            assertTrue(isMessageStatusRetryable(MessageStatus.ERROR, routingError), "retry for $routingError")
        }
        assertEquals(localErrors.size, localErrors.map { getMessageRoutingErrorStringResFrom(it) }.toSet().size)
    }

    @Test
    fun `a failed send later confirmed on the SF++ chain is not titled as an error`() {
        // SF++ confirmation rewrites the status but keeps the stored routing error, local or from the radio.
        listOf(LocalSendError.CONNECTION_LOST, Routing.Error.MAX_RETRANSMIT.value).forEach { routingError ->
            val (title, _) = getMessageStatusStringRes(MessageStatus.SFPP_CONFIRMED, routingError)
            assertEquals(Res.string.message_delivery_status, title, "title for $routingError")
        }
    }
}
