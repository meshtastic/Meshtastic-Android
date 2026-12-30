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

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase

/** The logic behind a conversation notification's reply, mark-as-read and thumbs-up actions. */
class ConversationActionHandler(
    private val sendMessageUseCase: SendMessageUseCase,
    private val radioController: RadioController,
    private val notifications: MeshNotificationManager,
    private val clearUnreadCount: suspend (contactKey: String, timestamp: Long) -> Unit,
    /** Resolves the database a reaction is admitted against at the moment the notification action runs. */
    private val reactionSource: suspend () -> DatabaseSource?,
) {
    /** [replyText] is the typed reply, [emoji] and [replyId] describe a reaction; each applies to its own action. */
    suspend fun handle(action: String?, contactKey: String?, replyText: String?, emoji: String?, replyId: Int) {
        if (contactKey == null) return
        when (action) {
            ACTION_REPLY -> reply(replyText, contactKey)

            ACTION_MARK_AS_READ -> {
                clearUnreadCount(contactKey, nowMillis)
                notifications.cancelMessageNotification(contactKey)
            }

            ACTION_REACT -> react(emoji, replyId, contactKey)

            else -> Logger.w(tag = TAG) { "Unknown conversation action $action" }
        }
    }

    @Suppress("TooGenericExceptionCaught") // a reply must never crash the service, whatever the radio throws
    private suspend fun reply(message: String?, contactKey: String) {
        if (message.isNullOrBlank()) {
            Logger.w(tag = TAG) { "Reply without text" }
            return
        }
        try {
            // Send first so the reply is never lost to a notification failure.
            when (sendMessageUseCase(message, contactKey)) {
                SendMessageOutcome.Refused -> {
                    Logger.w(tag = TAG) { "Reply refused: the conversation is retired" }
                    safeCatching { notifications.cancelMessageNotification(contactKey) }
                }

                SendMessageOutcome.TransparentMode -> {
                    Logger.w(tag = TAG) { "Reply refused: the connected node is in transparent mode" }
                    safeCatching { notifications.cancelMessageNotification(contactKey) }
                    // The reply box is gone by now, so the reason needs a notification of its own.
                    safeCatching { notifications.showTransparentModeSendBlocked(contactKey) }
                }

                is SendMessageOutcome.Queued -> showReplySent(contactKey)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(tag = TAG, throwable = e) { "Reply send failed" }
            safeCatching { notifications.cancelMessageNotification(contactKey) }
        }
    }

    private suspend fun showReplySent(contactKey: String) {
        // Replying reads the conversation; Android Auto keys dismissal off read state, not just cancel().
        clearUnreadCount(contactKey, nowMillis)
        // Re-post with the reply appended so the RemoteInput spinner resolves with visible feedback; fall back
        // to dismissal so it never hangs.
        safeCatching { notifications.refreshConversationAfterReply(contactKey) }
            .onFailure {
                Logger.e(tag = TAG, throwable = it) { "Refresh after reply failed" }
                safeCatching { notifications.cancelMessageNotification(contactKey) }
            }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun react(emoji: String?, replyId: Int, contactKey: String) {
        if (emoji == null) return
        try {
            // A notification action captures no row token, so the reaction is admitted against the database current
            // at action time — the same scope as this handler's reply and mark-as-read writes.
            radioController.sendReaction(emoji, replyId, contactKey, reactionSource())
            safeCatching { notifications.refreshConversationAfterReply(contactKey) }
                .onFailure { Logger.e(tag = TAG, throwable = it) { "Refresh after reaction failed" } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(tag = TAG, throwable = e) { "Reaction send failed" }
        }
    }

    companion object {
        private const val TAG = "ConversationActionService"
        const val ACTION_REPLY = "org.meshtastic.app.REPLY_ACTION"
        const val ACTION_MARK_AS_READ = "org.meshtastic.app.MARK_AS_READ"
        const val ACTION_REACT = "org.meshtastic.app.REACT_ACTION"
    }
}

/**
 * Builds the handler ConversationActionService runs notification actions with: both database writes resolve against
 * [packetRepository] at the moment each action runs, never against a token captured when the handler was constructed.
 */
fun ConversationActionHandler(
    sendMessageUseCase: SendMessageUseCase,
    radioController: RadioController,
    notifications: MeshNotificationManager,
    packetRepository: PacketRepository,
): ConversationActionHandler = ConversationActionHandler(
    sendMessageUseCase = sendMessageUseCase,
    radioController = radioController,
    notifications = notifications,
    clearUnreadCount = packetRepository::clearUnreadCount,
    reactionSource = packetRepository::activeSource,
)
