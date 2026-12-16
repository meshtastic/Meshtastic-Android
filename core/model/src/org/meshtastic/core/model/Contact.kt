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

data class Contact(
    val contactKey: String,
    val shortName: String,
    val longName: String,
    val lastMessageTime: Long?,
    val lastMessageText: String?,
    val unreadCount: Int,
    val messageCount: Int,
    /** The phone's own mute for this conversation; mute and unmute actions change only this. */
    val isMuted: Boolean,
    val isUnmessageable: Boolean,
    val nodeColors: Pair<Int, Int>? = null,
    /** Unsent composer text for this conversation; empty when there is nothing in progress. */
    val draft: String = "",
    /** Sorts above unpinned conversations within the same list section. */
    val isPinned: Boolean = false,
    /** True when this channel is no longer configured on the radio: history is kept, but nothing can be sent. */
    val isRetired: Boolean = false,
    /** True when the radio mutes this channel, which also silences it on the phone. */
    val isRadioMuted: Boolean = false,
)

data class ContactSettings(
    val contactKey: String,
    val muteUntil: Long = 0L,
    val lastReadMessageUuid: Long? = null,
    val lastReadMessageTimestamp: Long? = null,
    val filteringDisabled: Boolean = false,
    val isMuted: Boolean = false,
    val draft: String = "",
    val pinned: Boolean = false,
    /** The conversation's own label, set only for a retired channel whose slot no longer names it. */
    val displayName: String = "",
)
