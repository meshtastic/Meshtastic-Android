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
package org.meshtastic.desktop.notification

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.repository.Notification
import org.meshtastic.core.repository.NotificationPrefs
import org.meshtastic.core.testing.prefs.FakeNotificationPrefs
import org.meshtastic.desktop.DesktopNotificationManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopNotificationManagerTest {

    /** Fake [NativeNotificationSender] that records dispatched notifications and allows controlling success/failure. */
    private class FakeNativeSender(var shouldSucceed: Boolean = true) : NativeNotificationSender {
        val sent = mutableListOf<Notification>()

        override fun send(notification: Notification): Boolean {
            sent.add(notification)
            return shouldSucceed
        }
    }

    @Test
    fun `dispatch sends to native sender and reports success when enabled`() = runTest {
        val sender = FakeNativeSender()
        val manager = DesktopNotificationManager(FakeNotificationPrefs(), sender)

        val dispatched = manager.dispatch(Notification(title = "Test", message = "Hello"))

        assertTrue(dispatched)
        assertEquals(1, sender.sent.size)
        assertEquals("Test", sender.sent[0].title)
    }

    @Test
    fun `dispatch reports false and skips native sender when preference disabled`() = runTest {
        val sender = FakeNativeSender()
        val manager = DesktopNotificationManager(FakeNotificationPrefs().apply { setMessagesEnabled(false) }, sender)

        val dispatched =
            manager.dispatch(Notification(title = "Msg", message = "Hi", category = Notification.Category.Message))

        assertFalse(dispatched)
        assertEquals(0, sender.sent.size, "Message notification should have been suppressed")
    }

    @Test
    fun `reaction notifications are suppressed when reactions are off and messages stay on`() = runTest {
        val sender = FakeNativeSender()
        val manager = DesktopNotificationManager(FakeNotificationPrefs().apply { setReactionsEnabled(false) }, sender)

        val reaction =
            manager.dispatch(Notification(title = "A", message = "x", category = Notification.Category.Reaction))
        val message =
            manager.dispatch(Notification(title = "B", message = "y", category = Notification.Category.Message))

        assertFalse(reaction)
        assertTrue(message)
        assertEquals(listOf("B"), sender.sent.map { it.title })
    }

    @Test
    fun `waypoint notifications are suppressed when new waypoints are off`() = runTest {
        val sender = FakeNativeSender()
        val manager =
            DesktopNotificationManager(FakeNotificationPrefs().apply { setNewWaypointsEnabled(false) }, sender)

        val dispatched =
            manager.dispatch(Notification(title = "W", message = "pin", category = Notification.Category.Waypoint))

        assertFalse(dispatched)
        assertEquals(0, sender.sent.size)
    }

    /** Prefs whose StateFlows still hold the pre-load default (true) while the persisted values are false. */
    private class NotYetLoadedPrefs(private val fake: FakeNotificationPrefs = FakeNotificationPrefs()) :
        NotificationPrefs by fake {
        override suspend fun loadReactionsEnabled() = false

        override suspend fun loadNewWaypointsEnabled() = false
    }

    @Test
    fun `stored false suppresses the first reaction and waypoint dispatch before the StateFlows load`() = runTest {
        val sender = FakeNativeSender()
        val prefs = NotYetLoadedPrefs()
        assertTrue(prefs.reactionsEnabled.value)
        assertTrue(prefs.newWaypointsEnabled.value)
        val manager = DesktopNotificationManager(prefs, sender)

        assertFalse(manager.dispatch(Notification("A", "x", category = Notification.Category.Reaction)))
        assertFalse(manager.dispatch(Notification("B", "y", category = Notification.Category.Waypoint)))
        assertEquals(0, sender.sent.size)
    }

    @Test
    fun `reaction and waypoint notifications dispatch by default`() = runTest {
        val sender = FakeNativeSender()
        val manager = DesktopNotificationManager(FakeNotificationPrefs(), sender)

        assertTrue(manager.dispatch(Notification("A", "x", category = Notification.Category.Reaction)))
        assertTrue(manager.dispatch(Notification("B", "y", category = Notification.Category.Waypoint)))
        assertEquals(2, sender.sent.size)
    }

    @Test
    fun `alerts are always dispatched even when messages disabled`() = runTest {
        val sender = FakeNativeSender()
        val manager = DesktopNotificationManager(FakeNotificationPrefs().apply { setMessagesEnabled(false) }, sender)

        val dispatched =
            manager.dispatch(
                Notification(title = "Alert", message = "Important", category = Notification.Category.Alert),
            )

        assertTrue(dispatched)
        assertEquals(1, sender.sent.size)
    }

    @Test
    fun `fallback emitted and dispatch still reports accepted when native sender fails`() = runTest {
        val sender = FakeNativeSender(shouldSucceed = false)
        val manager = DesktopNotificationManager(FakeNotificationPrefs(), sender)
        var fallback: androidx.compose.ui.window.Notification? = null

        // UNDISPATCHED guarantees the collector subscribes before dispatch runs.
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { fallback = manager.fallbackNotifications.first() }

        val dispatched = manager.dispatch(Notification(title = "Fallback", message = "Test"))
        collector.join()

        assertTrue(dispatched, "Tray fallback acceptance should count as delivery-accepted")
        assertNotNull(fallback, "Expected fallback notification to be emitted")
        assertEquals("Fallback", fallback.title)
        assertEquals("Test", fallback.message)
    }

    @Test
    fun `no fallback when native sender succeeds`() = runTest {
        val sender = FakeNativeSender(shouldSucceed = true)
        val manager = DesktopNotificationManager(FakeNotificationPrefs(), sender)
        var fallback: androidx.compose.ui.window.Notification? = null

        val collector = launch(start = CoroutineStart.UNDISPATCHED) { fallback = manager.fallbackNotifications.first() }

        val dispatched = manager.dispatch(Notification(title = "Success", message = "Test"))

        assertTrue(dispatched)
        assertNull(fallback, "Should not emit fallback when native sender succeeds")
        collector.cancel()
    }
}
