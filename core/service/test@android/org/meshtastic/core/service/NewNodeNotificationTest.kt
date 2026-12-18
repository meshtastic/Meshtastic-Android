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

import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.testing.support.runWithRenderScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** New nodes coalesce into one notification, so a busy mesh does not sound (or speak, on audio glasses) per node. */
class NewNodeNotificationTest {

    @Test
    fun `a burst of new nodes shows one notification that alerts once`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        (1..3).forEach { h.see(it) }

        assertEquals(1, h.system.activeByTag(TAG).size)
        assertEquals(listOf(false, true, true), h.newNodePosts().map { it.silent }, "only the first post may alert")
    }

    @Test
    fun `a new node alerts again only once the alert window has passed`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val window = NewNodeDigest.ALERT_WINDOW

        h.see(1)
        h.newNodeClock += window - 1.seconds
        h.see(2)
        h.newNodeClock += 1.seconds
        h.see(3)
        h.newNodeClock += 1.seconds
        h.see(4)

        assertEquals(listOf(false, true, false, true), h.newNodePosts().map { it.silent })
    }

    @Test
    fun `many new nodes show their count and the newest names and open the node list`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        (1..7).forEach { h.see(it) }

        val shown = h.shown()
        val title = "new_nodes_seen_count[7](7)"
        assertEquals(title, shown.title)
        val newest = listOf("Long 7", "Long 6", "Long 5", "Long 4", "Long 3")
        assertEquals(StyleSpec.Inbox(title, newest), shown.style)
        assertEquals("meshtastic://meshtastic/nodes", tapUri(shown))
    }

    @Test
    fun `a node after the user cleared the notification starts a new one that stays quiet in the window`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)
            h.see(1)
            h.see(2)

            h.system.dismiss(TAG, h.system.activeByTag(TAG).keys.single())
            h.newNodeClock += NewNodeDigest.SHOWING_GRACE
            h.see(3)

            val shown = h.shown()
            assertEquals("New node seen: S3", shown.title)
            assertEquals(StyleSpec.BigText("Long 3"), shown.style)
            assertEquals("meshtastic://meshtastic/nodes/3", tapUri(shown))
            assertTrue(shown.silent, "dismissing must not let the next node alert inside the window")
        }

    @Test
    fun `retiring a node takes only that node out of the notification`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.see(1)
        h.see(2)

        h.manager.cancelNewNodeNotification(2)
        runCurrent()

        val shown = h.shown()
        assertEquals("New node seen: S1", shown.title)
        assertEquals("meshtastic://meshtastic/nodes/1", tapUri(shown))
        assertTrue(shown.silent, "taking a node out must not alert")

        h.manager.cancelNewNodeNotification(1)
        runCurrent()
        assertTrue(h.system.activeByTag(TAG).isEmpty())
    }

    @Test
    fun `retiring a node the notification does not list leaves it untouched`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.see(1)

        h.manager.cancelNewNodeNotification(99)
        runCurrent()

        assertEquals(1, h.newNodePosts().size, "a node it never listed must not repost it")
        assertEquals("New node seen: S1", h.shown().title)
    }

    private suspend fun NotificationHarness.see(num: Int) =
        manager.showNewNodeSeenNotification(namedNode(num, "!$num", "Long $num", "S$num"), "New node seen: S$num")

    private fun NotificationHarness.newNodePosts() = system.posts.filter { it.first.tag == TAG }.map { it.second }

    private fun NotificationHarness.shown() = system.activeByTag(TAG).values.single()

    private fun tapUri(spec: NotificationSpec): String = (spec.tap as TapTarget.DeepLink).uri

    private companion object {
        const val TAG = "new_node"
    }
}
