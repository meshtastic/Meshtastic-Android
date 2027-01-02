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

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCaseImpl
import org.meshtastic.core.testing.message.FakeMessageQueue
import org.meshtastic.core.testing.message.FakeSendMessageUseCase
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeHomoglyphPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeServiceRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConversationActionHandlerTest {
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val radioController = FakeRadioController()
    private val notifications = FakeMeshNotificationManager()
    private val markedRead = mutableListOf<String>()
    private val contactKey = "0!12345678"

    /** Stands in for the database current at action time; a notification action captures no row token. */
    private var reactionSource: DatabaseSource? = DatabaseSource()

    private val handler =
        ConversationActionHandler(
            sendMessageUseCase = sendMessageUseCase,
            radioController = radioController,
            notifications = notifications,
            clearUnreadCount = { key, _ -> markedRead += key },
            reactionSource = { reactionSource },
        )

    private suspend fun reply(text: String?) = handler.handle(
        action = ConversationActionHandler.ACTION_REPLY,
        contactKey = contactKey,
        replyText = text,
        emoji = null,
        replyId = 0,
    )

    private suspend fun react(emoji: String?) = handler.handle(
        action = ConversationActionHandler.ACTION_REACT,
        contactKey = contactKey,
        replyText = null,
        emoji = emoji,
        replyId = 42,
    )

    @Test
    fun `a reply is sent and marks the conversation read and refreshes it in place`() = runTest {
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(1)

        reply("hello back")

        assertEquals(listOf(FakeSendMessageUseCase.Sent("hello back", contactKey, null)), sendMessageUseCase.sent)
        assertEquals(listOf(contactKey), markedRead)
        assertEquals(listOf(contactKey), notifications.refreshedConversations)
        assertTrue(notifications.cancelledMessages.isEmpty())
    }

    @Test
    fun `a refused reply dismisses without marking read or showing it as sent`() = runTest {
        sendMessageUseCase.outcome = SendMessageOutcome.Refused

        reply("hi")

        assertTrue(markedRead.isEmpty())
        assertTrue(notifications.refreshedConversations.isEmpty())
        assertEquals(listOf(contactKey), notifications.cancelledMessages)
    }

    @Test
    fun `a reply refused for transparent mode says why in a notification and is not marked sent`() = runTest {
        sendMessageUseCase.outcome = SendMessageOutcome.TransparentMode

        reply("hi")

        assertEquals(listOf(contactKey), notifications.transparentModeBlocked)
        assertEquals(listOf(contactKey), notifications.cancelledMessages)
        assertTrue(markedRead.isEmpty())
        assertTrue(notifications.refreshedConversations.isEmpty())
    }

    @Test
    fun `a failed reply still dismisses so the reply spinner resolves`() = runTest {
        sendMessageUseCase.failure = RuntimeException("radio down")

        reply("hi")

        assertTrue(markedRead.isEmpty())
        assertEquals(listOf(contactKey), notifications.cancelledMessages)
    }

    @Test
    fun `a reply whose durable save succeeded but queue scheduling failed is treated as sent`() = runTest {
        val packetRepository = FakePacketRepository()
        val queue = FakeMessageQueue().apply { failure = IllegalStateException("queue refused") }
        val analytics = FakePlatformAnalytics()
        val notifications = FakeMeshNotificationManager()
        val markedRead = mutableListOf<String>()
        val radioController = FakeRadioController()
        val useCase =
            SendMessageUseCaseImpl(
                nodeRepository = FakeNodeRepository(),
                packetRepository = packetRepository,
                radioController = radioController,
                homoglyphEncodingPrefs = FakeHomoglyphPrefs(),
                messageQueue = queue,
                analytics = analytics,
                transparentMode =
                TransparentModeController(
                    FakeRadioConfigRepository(),
                    FakeServiceRepository(),
                    FakeRadioController(),
                    FakeNodeManager(),
                    TestScope(),
                ),
            )
        val wired =
            ConversationActionHandler(
                sendMessageUseCase = useCase,
                radioController = radioController,
                notifications = notifications,
                clearUnreadCount = { key, _ -> markedRead += key },
                reactionSource = { packetRepository.currentSource },
            )

        wired.handle(ConversationActionHandler.ACTION_REPLY, contactKey, "hello back", null, 0)

        assertEquals(1, packetRepository.savedPackets.size)
        assertEquals(1, queue.enqueued.size, "the failed handoff is attempted once")
        assertTrue(analytics.named("message_send").isEmpty(), "a refused handoff reports no send action")
        assertEquals(listOf(contactKey), markedRead)
        assertEquals(listOf(contactKey), notifications.refreshedConversations)
        assertTrue(notifications.cancelledMessages.isEmpty())
    }

    @Test
    fun `a reply without text sends nothing`() = runTest {
        reply(null)
        reply("   ")

        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun `mark as read clears the unread count and dismisses the conversation`() = runTest {
        handler.handle(ConversationActionHandler.ACTION_MARK_AS_READ, contactKey, null, null, 0)

        assertEquals(listOf(contactKey), markedRead)
        assertEquals(listOf(contactKey), notifications.cancelledMessages)
    }

    @Test
    fun `a thumbs-up is sent and shown in the conversation`() = runTest {
        react("\uD83D\uDC4D")

        assertEquals(
            listOf(FakeRadioController.ReactionSend("\uD83D\uDC4D", 42, contactKey, reactionSource)),
            radioController.reactions,
        )
        assertEquals(listOf(contactKey), notifications.refreshedConversations)
    }

    @Test
    fun `a failed thumbs-up leaves the conversation in the tray`() = runTest {
        radioController.sendReactionFailure = IllegalStateException("reaction refused")

        react("\uD83D\uDC4D")

        assertTrue(notifications.cancelledMessages.isEmpty())
        assertTrue(notifications.refreshedConversations.isEmpty())
    }

    @Test
    fun `an action without a contact key does nothing`() = runTest {
        handler.handle(ConversationActionHandler.ACTION_MARK_AS_READ, null, null, null, 0)

        assertTrue(markedRead.isEmpty())
        assertTrue(notifications.cancelledMessages.isEmpty())
    }

    @Test
    fun `successive taps resolve the reaction against the database current at each tap`() = runTest {
        val database = FakePacketRepository()
        val firstDatabase = DatabaseSource()
        val secondDatabase = DatabaseSource()
        database.publishMessageSource(firstDatabase)
        // Built once, the way ConversationActionService wires it: the reaction source must come from the repository
        // at tap time, so a token captured at construction would keep sending with the first database.
        val wired =
            ConversationActionHandler(
                sendMessageUseCase = sendMessageUseCase,
                radioController = radioController,
                notifications = notifications,
                packetRepository = database,
            )

        wired.handle(ConversationActionHandler.ACTION_REACT, contactKey, null, "\uD83D\uDC4D", 42)
        database.publishMessageSource(secondDatabase)
        wired.handle(ConversationActionHandler.ACTION_REACT, contactKey, null, "\uD83D\uDC4D", 42)

        assertEquals(listOf(firstDatabase, secondDatabase), radioController.reactions.map { it.source })
    }
}
