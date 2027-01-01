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

import android.app.Notification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.SERVICE_NOTIFY_ID
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.channel
import org.meshtastic.core.testing.support.runWithRenderScope
import org.meshtastic.proto.ChannelSet
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.meshtastic.core.model.Channel as MeshChannel

/**
 * Behavioral coverage for the conversation-notification pipeline: the historic-vs-new MessagingStyle split, per-type
 * (tag, id) namespacing, group-summary alerting/cleanup, and the post-reply refresh flow.
 */
class MeshNotificationManagerImplConversationTest {

    private val sender = namedNode(num = 7, id = "!00000007", longName = "Hawk Ridge", shortName = "HAWK")
    private val me = namedNode(num = 42, id = "!0000002a", longName = "Me Node", shortName = "ME")

    private fun harness(scope: CoroutineScope, vararg history: org.meshtastic.core.model.Message) =
        NotificationHarness(scope).also { h ->
            h.nodes.setOurNode(me)
            h.nodes.setNodes(listOf(sender, me))
            h.radioConfig.setChannelSet(
                ChannelSet.Builder()
                    .also { wb ->
                        wb.settings = listOf(MeshChannel.default.settings)
                        wb.lora_config = MeshChannel.default.loraConfig
                    }
                    .build(),
            )
            h.packets.history = history.toList()
        }

    private fun NotificationHarness.posted() = system.activeByTag("message").values.single()

    private fun NotificationSpec.messaging() = style as StyleSpec.Messaging

    /**
     * Bubble eligibility is a checklist the platform silently fails: it needs a long-lived conversation shortcut, a
     * Person on the notification itself, and an activity target launched with the platform's own flags, which needs a
     * mutable PendingIntent.
     */
    @Test
    fun `conversation notifications carry bubble metadata the platform will accept`() = runWithRenderScope { scope ->
        val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

        h.manager.updateMessageNotification(
            "0^all",
            "Hawk Ridge",
            "hello",
            isBroadcast = true,
            channelName = "LongFast",
        )
        advanceUntilIdle()

        val posted = h.posted()
        val bubble = assertNotNull(posted.bubble, "conversation notifications must offer a bubble")
        assertEquals(AvatarKind.Adaptive, bubble.icon.kind, "Android 10 rejects a plain bitmap bubble icon")
        assertEquals("0^all", posted.shortcutId, "the bubble needs its long-lived conversation shortcut")
        assertTrue(
            posted.people.isNotEmpty(),
            "eligibility is judged on the notification's own person list, not MessagingStyle's",
        )
        assertEquals(
            "org.meshtastic.app.BubbleActivity",
            bubble.activityClass,
            "bubbles must target the embeddable host, not the launcher activity",
        )
        assertTrue(bubble.mutable, "an immutable PendingIntent stops the platform applying the bubble's launch flags")
    }

    @Test
    fun `conversation actions work from a watch without opening the phone`() = runWithRenderScope { scope ->
        val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

        h.manager.updateMessageNotification(
            "0^all",
            "Hawk Ridge",
            "hello",
            isBroadcast = true,
            channelName = "LongFast",
        )
        advanceUntilIdle()

        val actions = h.posted().actions
        val reply = actions.single { it.kind == ActionKind.Reply }
        assertTrue(reply.allowGeneratedReplies, "Smart Reply suggestions on a watch need generated replies allowed")
        val thumbsUp = actions.single { it.kind == ActionKind.React }
        assertFalse(thumbsUp.showsUserInterface)
        val markAsRead = actions.single { it.kind == ActionKind.MarkAsRead }
        // The platform builder allows generated replies unless told otherwise; only Reply states it.
        assertTrue(markAsRead.allowGeneratedReplies)
        assertTrue(thumbsUp.allowGeneratedReplies)
    }

    /**
     * The contract Android Auto checks before it shows a conversation in the car: a MessagingStyle naming the device
     * user, a reply action with exactly one RemoteInput whose mutable PendingIntent reaches a Service without opening
     * UI, and a mark-as-read action that opens no UI either.
     */
    @Test
    fun `a direct message meets Android Auto's messaging contract`() = runWithRenderScope { scope ->
        val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

        h.manager.updateMessageNotification(
            "0!abcd1234",
            "Hawk Ridge",
            "hello",
            isBroadcast = false,
            channelName = null,
        )
        advanceUntilIdle()

        val posted = h.posted()
        assertEquals(Notification.CATEGORY_MESSAGE, posted.category)
        val style = posted.messaging()
        assertEquals("Me Node", style.user.name, "the device user is named, and read aloud in the car")
        assertNull(style.conversationTitle, "a one-to-one chat has no title; a title marks a group")
        assertFalse(style.isGroup)
        assertEquals("Hawk Ridge", style.messages.single().person?.name)

        val reply = posted.actions.single { it.kind == ActionKind.Reply }
        val markAsRead = posted.actions.single { it.kind == ActionKind.MarkAsRead }
        listOf(reply, markAsRead).forEach { action ->
            assertFalse(action.showsUserInterface)
            assertEquals(
                IntentTarget.ConversationActionService,
                action.intent.target,
                "Android Auto has these actions handled by a Service",
            )
            assertEquals("0!abcd1234", action.intent.contactKey)
        }
        assertEquals(ConversationActionService.ACTION_REPLY, reply.intent.action)
        assertEquals(ConversationActionService.ACTION_MARK_AS_READ, markAsRead.intent.action)
        assertNotNull(reply.remoteInputLabel, "Auto fills the reply in through a RemoteInput")
        assertNull(markAsRead.remoteInputLabel)
        assertTrue(reply.mutable, "Auto fills the reply in")
        assertFalse(markAsRead.mutable)
        assertNotEquals(reply.intent, markAsRead.intent)
    }

    @Test
    fun `a channel message is a titled group conversation`() = runWithRenderScope { scope ->
        val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

        h.manager.updateMessageNotification(
            "0^all",
            "Hawk Ridge",
            "hello",
            isBroadcast = true,
            channelName = "LongFast",
        )
        advanceUntilIdle()

        val style = h.posted().messaging()
        assertEquals("LongFast", style.conversationTitle)
        assertTrue(style.isGroup)
    }

    @Test
    fun `a channel message whose channel did not resolve is still a titled group conversation`() =
        runWithRenderScope { scope ->
            val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

            h.manager.updateMessageNotification("7^all", "Hawk Ridge", "hello", isBroadcast = true, channelName = null)
            advanceUntilIdle()

            val style = h.posted().messaging()
            assertEquals(KeyedNotificationText.render(Res.string.channel), style.conversationTitle)
            assertNotEquals("Hawk Ridge", style.conversationTitle, "never the sender's name")
            assertTrue(style.isGroup)
            assertEquals(style.conversationTitle, h.shortcuts.shortcuts.getValue("7^all").label, "the shortcut matches")
        }

    @Test
    fun `read messages become historic context and unread messages stay alerting`() = runWithRenderScope { scope ->
        val h =
            harness(
                scope,
                message(sender, "new unread", read = false, receivedTime = 3_000),
                message(sender, "older read 2", read = true, receivedTime = 2_000),
                message(sender, "older read 1", read = true, receivedTime = 1_000),
            )

        h.manager.updateMessageNotification(
            "0^all",
            "Hawk Ridge",
            "new unread",
            isBroadcast = true,
            channelName = "LongFast",
        )
        advanceUntilIdle()

        val messages = h.posted().messaging().messages
        assertEquals(listOf("new unread"), messages.filter { !it.historic }.map { it.text }, "only unread is new")
        assertEquals(listOf("older read 1", "older read 2"), messages.filter { it.historic }.map { it.text })
    }

    @Test
    fun `a long conversation is read in part and still shows its newest unread messages`() =
        runWithRenderScope { scope ->
            val conversation =
                (LONG_CONVERSATION downTo 1).map { n ->
                    message(sender, "message $n", read = false, receivedTime = n * 1_000L)
                }
            val h = harness(scope, *conversation.toTypedArray())

            h.manager.updateMessageNotification(
                "0^all",
                "Hawk Ridge",
                "message $LONG_CONVERSATION",
                isBroadcast = true,
                channelName = "LongFast",
            )
            advanceUntilIdle()

            val requested = assertNotNull(h.packets.requestedLimit, "the whole conversation was loaded")
            assertTrue(requested < conversation.size, "asked for $requested of ${conversation.size} messages")
            assertEquals(
                (LONG_CONVERSATION - NEWEST_UNREAD_SHOWN + 1..LONG_CONVERSATION).map { "message $it" },
                h.posted().messaging().messages.map { it.text },
            )
        }

    /**
     * MessagingStyle wants no sender on the device user's own messages: a named sender is someone else to Auto, Wear
     * and glasses read-out, and the platform titles the notification after the latest named sender.
     */
    @Test
    fun `our own reply and reaction are attributed to the device user`() = runWithRenderScope { scope ->
        val ownReaction =
            Reaction(
                replyId = 1_000,
                user = me.user,
                emoji = "👍",
                timestamp = 1_500,
                snr = null,
                rssi = null,
                hopsAway = 0,
            )
        val incoming = message(sender, "where are you", read = true, receivedTime = 1_000)
        val reply = message(me, "at the summit", read = true, receivedTime = 2_000).copy(fromLocal = true)
        val h = harness(scope, reply, incoming.copy(emojis = listOf(ownReaction)))

        h.manager.refreshConversationAfterReply("0!00000007")
        advanceUntilIdle()

        val senders = h.posted().messaging().messages.associate { it.timestamp to it.person?.name }
        assertEquals(mapOf(1_000L to "Hawk Ridge", 1_500L to null, 2_000L to null), senders)
    }

    @Test
    fun `group summary alerts via children only and is dropped with the last conversation`() =
        runWithRenderScope { scope ->
            val h = harness(scope, message(sender, "hello", read = false, receivedTime = 1_000))

            h.manager.updateMessageNotification(
                "0^all",
                "Hawk Ridge",
                "hello",
                isBroadcast = true,
                channelName = "LongFast",
            )
            advanceUntilIdle()

            val summary = h.system.activeByTag("message_summary").values.single()
            assertTrue(summary.groupAlertChildrenOnly)
            assertEquals("meshtastic://meshtastic/messages", (summary.tap as TapTarget.DeepLink).uri)
            // The summary line is rebuilt from the child's real MessagingStyle, so it carries the actual sender, but
            // the
            // summary itself is not a conversation Android Auto could try to answer.
            assertFalse(summary.style is StyleSpec.Messaging)
            assertEquals(listOf("Hawk Ridge: hello"), (summary.style as StyleSpec.Inbox).lines)

            // The tray read right after a cancel can still list the cancelled conversation.
            h.system.staleReadAfterCancel = true
            h.manager.cancelMessageNotification("0^all")

            assertTrue(h.system.activeByTag("message").isEmpty(), "conversation should be cancelled")
            assertTrue(
                h.system.activeByTag("message_summary").isEmpty(),
                "summary must not outlive the last conversation",
            )
        }

    @Test
    fun `notification ids are namespaced per type so a node num cannot clobber the service notification`() =
        runWithRenderScope { scope ->
            val h = harness(scope)
            h.manager.initChannels()
            // A node whose num equals the foreground notification's id used to overwrite it.
            h.manager.updateServiceStateNotification(ConnectionState.Connected, telemetry = null)
            h.manager.notifyLowBattery(Node(num = SERVICE_NOTIFY_ID), isRemote = false)
            advanceUntilIdle()

            assertNotNull(h.serviceSpec(), "service notification should survive")
            assertTrue(
                SERVICE_NOTIFY_ID in h.system.activeByTag("low_battery"),
                "low-battery notification should coexist under its own tag",
            )
        }

    @Test
    fun `refreshConversationAfterReply reposts the conversation with the effective channel name`() =
        runWithRenderScope { scope ->
            val h = harness(scope, message(sender, "original", read = true, receivedTime = 1_000))

            h.manager.refreshConversationAfterReply("0^all")
            advanceUntilIdle()

            val style = h.posted().messaging()
            // Empty primary channel resolves to its modem-preset display name, matching the in-app conversation list.
            assertEquals("LongFast", style.conversationTitle)
            assertTrue(style.messages.isNotEmpty())
        }

    @Test
    fun `refreshConversationAfterReply resolves a dm peer name for the shortcut label`() = runWithRenderScope { scope ->
        val h = harness(scope, message(sender, "dm text", read = true, receivedTime = 1_000))

        h.manager.refreshConversationAfterReply("0!00000007")
        advanceUntilIdle()

        // A DM is not a group conversation, so no conversation title is set.
        assertNull(h.posted().messaging().conversationTitle)
        // The on-demand shortcut published for the notification carries the peer's resolved name.
        assertEquals("Hawk Ridge", h.shortcuts.shortcuts.getValue("0!00000007").label)
    }

    private companion object {
        const val LONG_CONVERSATION = 200

        /** A notification shows at most this many unread messages. */
        const val NEWEST_UNREAD_SHOWN = 10
    }
}
