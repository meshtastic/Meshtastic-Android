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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.unknown_username
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.meshtastic.core.model.Channel as MeshChannel

/**
 * Behavioral coverage for conversation-shortcut publishing: recency ranking across DMs and channels, effective channel
 * naming (empty primary → modem-preset name), and stale-shortcut removal.
 */
class ConversationShortcutPublisherTest {

    private val hawk = namedNode(num = 7, id = "!00000007", longName = "Hawk Ridge", shortName = "HAWK")

    private val nodes = FakeNodeRepository().also { it.setNodes(listOf(hawk)) }
    private val packets = ScriptedPacketRepository()
    private val sink = FakeShortcutSink()
    private val radioConfig =
        FakeRadioConfigRepository().also { repository ->
            // Primary channel with an empty name (resolves to the preset name) plus one named secondary channel.
            repository.setChannelSet(
                ChannelSet.Builder()
                    .also { wb ->
                        wb.settings =
                            listOf(
                                MeshChannel.default.settings,
                                ChannelSettings.Builder().also { wb -> wb.name = "Beta" }.build(),
                            )
                        wb.lora_config = MeshChannel.default.loraConfig
                    }
                    .build(),
            )
        }

    private val publisher =
        ConversationShortcutPublisher(
            sink = sink,
            strings = KeyedNotificationText,
            nodeRepository = nodes,
            packetRepository = packets,
            radioConfigRepository = radioConfig,
            dispatchers =
            CoroutineDispatchers(
                io = Dispatchers.Unconfined,
                main = Dispatchers.Unconfined,
                default = Dispatchers.Unconfined,
            ),
        )

    private fun contact(from: String?, time: Long) = DataPacket(bytes = null, dataType = 1, from = from, time = time)

    private fun ranks() = sink.shortcuts.mapValues { it.value.rank }

    @Test
    fun `shortcuts are ranked by recency across dms and channels`() = runTest {
        packets.contacts.value =
            mapOf(
                "0!00000007" to contact(from = "!00000007", time = 3_000), // newest → rank 0
                "0^all" to contact(from = null, time = 2_000), // rank 1; "Beta" never messaged → last
            )

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()

        assertEquals(mapOf("0!00000007" to 0, "0^all" to 1, "1^all" to 2), ranks())
    }

    @Test
    fun `only the most recent conversations fit under the platform's shortcut cap`() = runTest {
        sink.max = 2
        packets.contacts.value =
            mapOf(
                "0!00000007" to contact(from = "!00000007", time = 3_000),
                "0^all" to contact(from = null, time = 2_000),
            )

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()

        assertEquals(mapOf("0!00000007" to 0, "0^all" to 1), ranks())
    }

    @Test
    fun `dm shortcuts are titled by the node long name and the empty primary by its preset name`() = runTest {
        packets.contacts.value = mapOf("0!00000007" to contact(from = "!00000007", time = 1_000))

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()

        val labels = sink.shortcuts.mapValues { it.value.label }
        assertEquals("Hawk Ridge", labels["0!00000007"])
        assertEquals("LongFast", labels["0^all"])
        assertEquals("Beta", labels["1^all"])
    }

    @Test
    fun `a display name change alone republishes the dm shortcut label`() = runTest {
        packets.contacts.value = mapOf("0!00000007" to contact(from = "!00000007", time = 1_000))

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()
        nodes.setNodes(listOf(hawk.copy(displayName = "Ridge Base")))
        advanceUntilIdle()

        assertEquals("Ridge Base", sink.shortcuts.getValue("0!00000007").label)
    }

    @Test
    fun `dm shortcut for a node missing from the node db is titled with the unknown-user name`() = runTest {
        packets.contacts.value = mapOf("0!000000fe" to contact(from = "!000000fe", time = 1_000))

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()

        assertEquals(
            KeyedNotificationText.render(Res.string.unknown_username),
            sink.shortcuts.getValue("0!000000fe").label,
        )
    }

    @Test
    fun `stale shortcuts are removed when no longer part of the conversation set`() = runTest {
        // A leftover from a previous session: the in-memory on-demand protection does not survive a process restart,
        // so the observer owns its cleanup.
        sink.seed("9^all", "Old Channel")

        publisher.startObserving(backgroundScope)
        advanceUntilIdle()

        assertNull(sink.shortcuts["9^all"], "stale shortcut should be pruned")
        assertTrue("0^all" in sink.shortcuts, "current channels are published")
    }

    @Test
    fun `on-demand shortcuts survive pruning until a snapshot includes their conversation and then follow it`() =
        runTest {
            // A brand-new conversation's first notification publishes its shortcut before the contacts flow emits it.
            publisher.ensureConversationShortcut("0!000000ff", "New Peer")

            publisher.startObserving(backgroundScope)
            advanceUntilIdle()

            assertTrue("0^all" in sink.shortcuts, "the observer must have run")
            assertTrue(
                "0!000000ff" in sink.shortcuts,
                "pending on-demand shortcut must not be pruned before the snapshot catches up",
            )

            packets.contacts.value = mapOf("0!000000ff" to contact(from = "!000000ff", time = 1_000))
            advanceUntilIdle()
            assertTrue("0!000000ff" in sink.shortcuts, "a snapshot that includes it keeps it")

            packets.contacts.value = emptyMap()
            advanceUntilIdle()
            assertNull(sink.shortcuts["0!000000ff"], "once a snapshot has included it, the observer owns its pruning")
        }

    @Test
    fun `on-demand shortcut with a blank display name falls back instead of throwing`() = runTest {
        // Regression: a reaction from a node the NodeDB does not know yet supplied an empty name, and the platform's
        // shortcut builder threw "Shortcut must have a non-empty label" out of the caller's coroutine, dropping the
        // notification (2.8.0 build 29321664).
        publisher.ensureConversationShortcut("0!000000fe", "")

        val published = assertNotNull(sink.shortcuts["0!000000fe"], "a blank display name must still publish")
        assertEquals(KeyedNotificationText.render(Res.string.unknown_username), published.label)
    }
}
