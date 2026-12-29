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
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.FirmwareUpdateDestination
import org.meshtastic.core.model.FirmwareUpdateNotice
import org.meshtastic.core.model.MeshBeaconOffer
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.alert.AlertLevel
import org.meshtastic.core.repository.PublicAlertNotice
import org.meshtastic.core.repository.notificationId
import org.meshtastic.core.testing.support.runWithRenderScope
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.DuplicatedPublicKey
import org.meshtastic.proto.KeyVerificationFinal
import org.meshtastic.proto.KeyVerificationNumberInform
import org.meshtastic.proto.KeyVerificationNumberRequest
import org.meshtastic.proto.LogRecord
import org.meshtastic.proto.LowEntropyKey
import org.meshtastic.proto.MeshBeacon
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.meshtastic.core.repository.Notification as MeshNotification

/** Every notification that is not a conversation: its channel, tray slot, tap target and alerting flags. */
class MeshNotificationManagerImplRoutingTest {

    /**
     * Android Auto treats a MessagingStyle notification as a conversation it can read aloud and answer, and requires
     * reply and mark-as-read on it. Only conversations carry those, so nothing else may be MessagingStyle.
     */
    @Test
    fun `nothing but a conversation looks like one to Android Auto`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val manager = h.manager
        manager.updateWaypointNotification("0^all", "Hawk Ridge", "Camp", waypointId = 42)
        manager.showAlertNotification("0!abcd1234", "Hawk Ridge", "Fire at camp")
        manager.showMeshBeaconNotification(
            MeshBeaconOffer(fromNodeNum = 7, beacon = MeshBeacon.Builder().also { wb -> wb.message = "Join" }.build()),
        )
        manager.showNewNodeSeenNotification(Node(num = 101), "New node seen: N101")
        manager.notifyLowBattery(Node(num = 2), isRemote = true)
        manager.showClientNotification(
            ClientNotification.Builder().also { wb -> wb.message = "Duplicate key" }.build(),
            "Radio notice",
            MeshNotification.Type.Warning,
        )
        manager.showFirmwareUpdateNotice(FirmwareUpdateDestination.AndroidUpdate)
        manager.showReconnectBlockedNotification("Meshtastic can't reconnect", "Bluetooth is off")

        assertEquals(8, h.system.active.size)
        h.system.active.forEach { (slot, spec) ->
            assertFalse(spec.style is StyleSpec.Messaging, "${slot.tag} must not be MessagingStyle")
        }
    }

    @Test
    fun `a received waypoint posts on the waypoint channel and opens the map at it`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.updateWaypointNotification("0^all", "Hawk Ridge", "Camp", waypointId = 42)

        val posted = h.system.activeByTag("waypoint").values.single()
        assertEquals(NotificationChannels.WAYPOINTS, posted.channel.id)
        assertNull(posted.group, "a waypoint is not a conversation and must stay out of the messages summary")
        assertEquals("meshtastic://meshtastic/map?waypointId=42", tapUri(posted))
    }

    @Test
    fun `a reaction posts on the reaction channel and is cleared with its conversation`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)

            h.manager.updateReactionNotification("0!abcd1234", "Hawk Ridge", "👍", false, null, false)

            val posted = h.system.activeByTag("reaction").values.single()
            assertEquals(NotificationChannels.REACTIONS, posted.channel.id)
            assertEquals("👍", posted.text)
            assertNull(posted.group, "a reaction is not a conversation and must stay out of the messages summary")
            assertEquals("meshtastic://meshtastic/messages/0!abcd1234", tapUri(posted))

            h.manager.cancelMessageNotification("0!abcd1234")
            assertTrue(h.system.activeByTag("reaction").isEmpty())
        }

    @Test
    fun `a critical alert posts as an alarm that opens its conversation`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.showAlertNotification("0!abcd1234", "Hawk Ridge", "Fire at camp")

        val posted = h.system.activeByTag("alert").values.single()
        assertEquals(NotificationChannels.ALERTS, posted.channel.id)
        assertEquals(Notification.CATEGORY_ALARM, posted.category)
        assertEquals("meshtastic://meshtastic/messages/0!abcd1234", tapUri(posted))
    }

    @Test
    fun `an emergency alert posts as an alarm on the emergency channel and opens its alert`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)

            h.manager.showPublicAlertNotification(
                PublicAlertNotice("i:7:0", "Tornado Warning", "Take cover", AlertLevel.Emergency, silent = false, 60),
            )

            val posted = h.system.activeByTag("public_alert:i:7:0").values.single()
            assertEquals(NotificationChannels.PUBLIC_ALERT_EMERGENCY, posted.channel.id)
            assertEquals(Notification.CATEGORY_ALARM, posted.category)
            assertTrue(tapUri(posted).startsWith("meshtastic://meshtastic/map/alerts?key="), tapUri(posted))
        }

    @Test
    fun `a silent refresh of a public alert makes no sound even after it was dismissed`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)

            h.manager.showPublicAlertNotification(
                PublicAlertNotice("i:7:0", "Flood Watch", "Rising water", AlertLevel.Important, silent = true, 60),
            )

            val posted = h.system.activeByTag("public_alert:i:7:0").values.single()
            assertEquals(NotificationChannels.PUBLIC_ALERT_IMPORTANT, posted.channel.id)
            assertTrue(posted.silent)
            assertEquals(60_000L, posted.timeoutAfterMillis)
        }

    @Test
    fun `cancelling a public alert removes only its own notification`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.showPublicAlertNotification(
            PublicAlertNotice("i:7:0", "Flood Watch", "Rising water", AlertLevel.Important, silent = false, 60),
        )
        h.manager.showPublicAlertNotification(
            PublicAlertNotice("i:8:0", "Fog", "Low visibility", AlertLevel.Routine, silent = false, 60),
        )

        h.manager.cancelPublicAlertNotification("i:7:0")

        assertTrue(h.system.activeByTag("public_alert:i:7:0").isEmpty())
        assertEquals(1, h.system.activeByTag("public_alert:i:8:0").size)
    }

    @Test
    fun `a sender request posts on the important channel and opens the senders`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.showAlertSenderRequestNotification("New alert sender", "Node sent an alert", silent = false)

        val posted = h.system.activeByTag("alert_sender_request").values.single()
        assertEquals(NotificationChannels.PUBLIC_ALERT_IMPORTANT, posted.channel.id)
        assertTrue(tapUri(posted).endsWith("/map/alerts/senders"), tapUri(posted))
    }

    @Test
    fun `a mesh invitation posts on its own channel and opens discovery`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val offer =
            MeshBeaconOffer(fromNodeNum = 7, beacon = MeshBeacon.Builder().also { wb -> wb.message = "Join" }.build())

        h.manager.showMeshBeaconNotification(offer)

        val posted = h.system.activeByTag("mesh_beacon")
        assertEquals(setOf(7), posted.keys)
        val spec = posted.getValue(7)
        assertEquals(NotificationChannels.MESH_BEACON, spec.channel.id)
        assertEquals("meshtastic://meshtastic/discovery", tapUri(spec))
    }

    @Test
    fun `a new node posts under its own tag and is cancelled by node number`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.showNewNodeSeenNotification(Node(num = 101), "New node seen: N101")

        val spec = h.system.activeByTag("new_node").values.single()
        assertEquals(NotificationChannels.NEW_NODES, spec.channel.id)
        assertEquals("New node seen: N101", spec.title)
        assertEquals("meshtastic://meshtastic/nodes/101", tapUri(spec))

        h.manager.cancelNewNodeNotification(101)
        runCurrent()
        assertTrue(h.system.activeByTag("new_node").isEmpty())
    }

    @Test
    fun `low battery posts on the channel for whose battery it is`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.notifyLowBattery(Node(num = 1), isRemote = false)
        h.manager.notifyLowBattery(Node(num = 2), isRemote = true)

        val byNode = h.system.activeByTag("low_battery")
        assertEquals(NotificationChannels.LOW_BATTERY, byNode.getValue(1).channel.id)
        assertEquals(NotificationChannels.LOW_BATTERY_REMOTE, byNode.getValue(2).channel.id)
        assertEquals("meshtastic://meshtastic/nodes/2", tapUri(byNode.getValue(2)))
        // Ongoing notifications never bridge to a watch.
        assertFalse(byNode.getValue(1).ongoing)
    }

    @Test
    fun `a dismissed warning stays dismissed for the rest of its episode`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val node = Node(num = 3)

        h.manager.notifyLowBattery(node, isRemote = false)
        h.system.dismiss("low_battery", node.num)
        h.manager.notifyLowBattery(node, isRemote = false)

        assertTrue(h.system.activeByTag("low_battery").isEmpty())
    }

    @Test
    fun `a low battery warns again once recovery ends its episode`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val node = Node(num = 5)

        h.manager.notifyLowBattery(node, isRemote = false)
        h.system.dismiss("low_battery", node.num)
        h.manager.cancelLowBatteryNotification(node.num)
        h.manager.notifyLowBattery(node, isRemote = false)

        assertEquals(listOf(node.num), h.system.activeByTag("low_battery").keys.toList())
    }

    @Test
    fun `a battery still low after a device switch warns again`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val node = Node(num = 6)

        h.manager.notifyLowBattery(node, isRemote = false)
        h.manager.clearNotifications()
        h.manager.notifyLowBattery(node, isRemote = false)

        assertEquals(listOf(node.num), h.system.activeByTag("low_battery").keys.toList())
    }

    @Test
    fun `a warning still building when the battery recovers is never posted`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val node = Node(num = 4)
        h.manager.beforeLowBatteryPost = { h.manager.cancelLowBatteryNotification(node.num) }

        h.manager.notifyLowBattery(node, isRemote = false)

        assertTrue(h.system.activeByTag("low_battery").isEmpty())
    }

    @Test
    fun `a warning still building across a device switch is never posted`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.beforeLowBatteryPost = { h.manager.clearNotifications() }

        h.manager.notifyLowBattery(Node(num = 7), isRemote = false)

        assertTrue(h.system.activeByTag("low_battery").isEmpty())
    }

    @Test
    fun `a first warning that fails to post lets the next low reading warn`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val node = Node(num = 8)
        h.manager.beforeLowBatteryPost = { error("post failed") }
        val _ = runCatching { h.manager.notifyLowBattery(node, isRemote = false) }

        h.manager.beforeLowBatteryPost = null
        h.manager.notifyLowBattery(node, isRemote = false)

        assertEquals(listOf(node.num), h.system.activeByTag("low_battery").keys.toList())
    }

    @Test
    fun `radio notices post on their own channel and clear by identity`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val notice = ClientNotification.Builder().also { wb -> wb.message = "Generic warning" }.build()

        h.manager.showClientNotification(notice, "Radio notice", MeshNotification.Type.Warning)

        val posted = h.system.activeByTag("client")
        assertEquals(setOf(notice.notificationId()), posted.keys)
        val spec = posted.getValue(notice.notificationId())
        assertEquals(NotificationChannels.CLIENT, spec.channel.id)
        assertFalse(spec.onlyAlertOnce)

        h.manager.clearClientNotification(notice)
        assertTrue(h.system.activeByTag("client").isEmpty())
    }

    @Test
    fun `repeated position advisories share one tray slot and alert once`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val first = protectedPositionAdvisory(replyId = 123, time = 1_000)
        val second = protectedPositionAdvisory(replyId = 456, time = 2_000)

        listOf(first, second).forEach {
            h.manager.showClientNotification(it, "Radio notice", MeshNotification.Type.Info)
        }

        val posted = h.system.activeByTag("client").values.single()
        assertTrue(posted.onlyAlertOnce)
        assertTrue(h.manager.suppressClientNotificationModal(first))
    }

    @Test
    fun `only the exact position advisory skips the in-app modal`() = runWithRenderScope { scope ->
        val manager = NotificationHarness(scope).manager
        val advisory = protectedPositionAdvisory(replyId = 123, time = 1_000)
        val nearMisses =
            listOf(
                advisory.newBuilder().also { wb -> wb.message = "Location sharing is disabled" }.build(),
                advisory.newBuilder().also { wb -> wb.level = LogRecord.Level.INFO }.build(),
                advisory.newBuilder().also { wb -> wb.reply_id = 0 }.build(),
                advisory.newBuilder().also { wb -> wb.reply_id = null }.build(),
                advisory
                    .newBuilder()
                    .also { wb -> wb.key_verification_number_inform = KeyVerificationNumberInform.Builder().build() }
                    .build(),
                advisory
                    .newBuilder()
                    .also { wb -> wb.key_verification_number_request = KeyVerificationNumberRequest.Builder().build() }
                    .build(),
                advisory
                    .newBuilder()
                    .also { wb -> wb.key_verification_final = KeyVerificationFinal.Builder().build() }
                    .build(),
                advisory
                    .newBuilder()
                    .also { wb -> wb.duplicated_public_key = DuplicatedPublicKey.Builder().build() }
                    .build(),
                advisory.newBuilder().also { wb -> wb.low_entropy_key = LowEntropyKey.Builder().build() }.build(),
                advisory.newBuilder().also { wb -> wb.message = "Rebooting to WiFi OTA" }.build(),
            )

        assertTrue(manager.suppressClientNotificationModal(advisory))
        nearMisses.forEach { assertFalse(manager.suppressClientNotificationModal(it), it.toString()) }
    }

    @Test
    fun `a firmware update opens in-app firmware updates whatever its destination`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        val accepted = h.manager.showFirmwareUpdateNotice(FirmwareUpdateDestination.MeshtasticFlasher)

        assertTrue(accepted)
        val posted = h.system.activeByTag("firmware_update").values.single()
        assertEquals(NotificationChannels.DEVICE_STATUS, posted.channel.id)
        assertEquals("meshtastic://meshtastic/firmware/update", tapUri(posted))
    }

    @Test
    fun `a firmware update on a blocked channel reports that it was not shown`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.ensureChannels()
        h.system.block(NotificationChannels.DEVICE_STATUS)

        assertFalse(h.manager.showFirmwareUpdateNotice(FirmwareUpdateDestination.AndroidUpdate))
        assertTrue(h.system.activeByTag("firmware_update").isEmpty())
    }

    @Test
    fun `the reconnect-blocked warning replaces itself and opens connections`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        repeat(2) { h.manager.showReconnectBlockedNotification("Meshtastic can't reconnect", "Bluetooth is off") }

        val posted = h.system.activeByTag("reconnect_blocked").values.single()
        assertEquals(NotificationChannels.DEVICE_STATUS, posted.channel.id)
        assertEquals("meshtastic://meshtastic/connections", tapUri(posted))
    }

    private suspend fun MeshNotificationManagerImpl.showFirmwareUpdateNotice(destination: FirmwareUpdateDestination) =
        showFirmwareUpdateNotification(
            FirmwareUpdateNotice(
                notificationKey = "node|2.8.0",
                currentVersion = "2.7.0",
                stableVersion = "2.8.0",
                destination = destination,
            ),
        )

    private fun tapUri(spec: NotificationSpec): String = (spec.tap as TapTarget.DeepLink).uri

    private fun protectedPositionAdvisory(replyId: Int, time: Int) = ClientNotification.Builder()
        .also { wb ->
            wb.message = PROTECTED_POSITION_ADVISORY_MESSAGE
            wb.reply_id = replyId
            wb.time = time
            wb.level = LogRecord.Level.WARNING
        }
        .build()
}
