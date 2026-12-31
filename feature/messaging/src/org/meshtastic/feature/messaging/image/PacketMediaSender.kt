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

package org.meshtastic.feature.messaging.image

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn

/** Sends an im4 image as a `PacketMedia` message. Bound to [UnavailablePacketMediaSender] until protobufs has it. */
interface PacketMediaSender {
    /** Whether images can be sent. False hides the image composer. */
    val isAvailable: Boolean

    /** Sends [im4] to the conversation [contactKey], as a reply to [replyId] when that is not null. */
    suspend fun sendIm4(im4: ByteArray, contactKey: String, replyId: Int?)
}

/** The sender of a build whose protobufs have no `PacketMedia`. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class UnavailablePacketMediaSender : PacketMediaSender {
    override val isAvailable: Boolean = false

    override suspend fun sendIm4(im4: ByteArray, contactKey: String, replyId: Int?): Unit =
        error("This build cannot send images")
}
