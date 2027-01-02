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
package org.meshtastic.feature.messaging

import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.Node

/** Defines the various user interactions that can occur on the MessageScreen. */
internal sealed interface MessageScreenEvent {
    /** Translate a message into the device language (the translation is persisted). */
    data class TranslateMessage(val message: Message) : MessageScreenEvent

    /** Toggle a translated message between showing the original and the translated text. */
    data class ToggleShowTranslated(val message: Message) : MessageScreenEvent

    /**
     * Send a new text message. The reply, if any, is resolved from the screen's reply target at action time — the event
     * never carries a bare packet id that a database switch could re-resolve against a replacement row.
     */
    data class SendMessage(val text: String) : MessageScreenEvent

    /**
     * Send a quick chat action immediately as a plain message with no reply parent. This path never resolves or clears
     * the screen's reply target and never consumes or clears the composer draft.
     */
    data class SendQuickChat(val text: String) : MessageScreenEvent

    /**
     * Send an emoji reaction to a specific message. The event carries the row's own database token: the controller
     * refuses a null or superseded token before any radio work, so a captured reaction can neither send against nor
     * persist onto a replacement row that reused its packet id.
     */
    data class SendReaction(val emoji: String, val messageId: Int, val source: DatabaseSource?) : MessageScreenEvent

    /**
     * Mark messages up to a certain message as read. The acknowledgment carries the resolved row's own database token:
     * the repository admits both of its writes against it as one, so a switch mid-flight cannot mark unseen rows read
     * or split the acknowledgment across two databases.
     */
    data class ClearUnreadCount(val messageUuid: Long, val lastReadTimestamp: Long, val source: DatabaseSource?) :
        MessageScreenEvent

    /** Handle an action from a node's context menu. */
    data class NodeDetails(val node: Node) : MessageScreenEvent

    /** Set the title of the screen (typically the contact or channel name). */
    data class SetTitle(val title: String) : MessageScreenEvent

    /** Navigate to the details screen for a specific node. */
    data class NavigateToNodeDetails(val nodeNum: Int) : MessageScreenEvent

    /** Navigate back to the previous screen. */
    data object NavigateBack : MessageScreenEvent
}
