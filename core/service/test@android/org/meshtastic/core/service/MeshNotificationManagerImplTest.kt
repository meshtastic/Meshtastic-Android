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

import android.app.NotificationManager
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.FirmwareUpdateProgress
import org.meshtastic.core.repository.LiveUpdateMode
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.disconnected
import org.meshtastic.core.resources.firmware_update_in_progress
import org.meshtastic.core.resources.live_update_heard_now
import org.meshtastic.core.resources.live_update_nodes_online
import org.meshtastic.core.resources.live_update_stop_action
import org.meshtastic.core.resources.live_update_unread
import org.meshtastic.core.resources.local_stats_nodes
import org.meshtastic.core.testing.support.runWithRenderScope
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.Telemetry
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.DurationUnit

class MeshNotificationManagerImplTest {

    private fun text(resource: org.jetbrains.compose.resources.StringResource, vararg args: Any) =
        KeyedNotificationText.render(resource, *args)

    @Test
    fun `initChannels removes legacy categories and has the service channel ready at once`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)
            NotificationChannels.LEGACY_CATEGORY_IDS.forEach(h.system::seedChannel)

            h.manager.initChannels()

            NotificationChannels.LEGACY_CATEGORY_IDS.forEach { assertFalse(h.system.hasChannel(it), it) }
            // The foreground-service notification is posted right after initChannels returns, and the platform
            // rejects a channel whose group does not exist yet.
            val service = assertNotNull(h.system.channels[NotificationChannels.SERVICE])
            assertEquals(NotificationChannelGroupSpec.Device, service.spec.group)
            assertTrue(NotificationChannelGroupSpec.Device in h.system.groups)
        }

    /**
     * Pins every channel's importance and group. Importance is fixed when a channel is first created, so changing one
     * here only reaches new installs, and lowering one below what shipped also lowers it on unmodified existing
     * installs: an edit to this table is a product decision, not a refactor.
     */
    @Test
    fun `every channel is created with its importance, group and description`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        h.manager.ensureChannels()

        NotificationChannelSpec.entries.forEach { spec ->
            val (importance, group) =
                when (spec) {
                    NotificationChannelSpec.Service ->
                        NotificationManager.IMPORTANCE_LOW to NotificationChannelGroupSpec.Device

                    NotificationChannelSpec.DirectMessages ->
                        NotificationManager.IMPORTANCE_HIGH to NotificationChannelGroupSpec.Messages

                    NotificationChannelSpec.Broadcasts ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Messages

                    NotificationChannelSpec.Waypoints ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Messages

                    NotificationChannelSpec.Reactions ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Messages

                    NotificationChannelSpec.Alerts ->
                        NotificationManager.IMPORTANCE_HIGH to NotificationChannelGroupSpec.Messages

                    NotificationChannelSpec.NewNodes ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Mesh

                    NotificationChannelSpec.MeshBeacon ->
                        NotificationManager.IMPORTANCE_LOW to NotificationChannelGroupSpec.Mesh

                    NotificationChannelSpec.LowBatteryRemote ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Mesh

                    NotificationChannelSpec.LowBattery ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Device

                    NotificationChannelSpec.Client ->
                        NotificationManager.IMPORTANCE_HIGH to NotificationChannelGroupSpec.Device

                    NotificationChannelSpec.DeviceStatus ->
                        NotificationManager.IMPORTANCE_DEFAULT to NotificationChannelGroupSpec.Device

                    NotificationChannelSpec.PublicAlertEmergency ->
                        NotificationManager.IMPORTANCE_HIGH to NotificationChannelGroupSpec.Mesh

                    NotificationChannelSpec.PublicAlertImportant ->
                        NotificationManager.IMPORTANCE_HIGH to NotificationChannelGroupSpec.Mesh

                    NotificationChannelSpec.PublicAlertRoutine ->
                        NotificationManager.IMPORTANCE_LOW to NotificationChannelGroupSpec.Mesh
                }
            val channel = assertNotNull(h.system.channels[spec.id], spec.name)
            assertEquals(importance, spec.importance, spec.name)
            assertEquals(group, spec.group, spec.name)
            assertEquals(text(spec.nameRes), channel.name, spec.name)
            assertEquals(text(spec.descriptionRes), channel.description, spec.name)
        }
        NotificationChannelGroupSpec.entries.forEach { group ->
            assertEquals(text(group.nameRes), assertNotNull(h.system.groups[group], group.name).name, group.name)
        }
    }

    @Test
    fun `initial foreground notification uses an immediate application label fallback`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)

        assertEquals(h.system.applicationLabel, h.manager.serviceNotificationSpec().title)
        assertTrue(h.system.hasChannel(NotificationChannels.SERVICE))
    }

    @Test
    fun `service state rendering is deferred from the caller`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.initChannels()

        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, populatedTelemetry())

        assertNull(h.serviceSpec())
        advanceUntilIdle()
        assertNotNull(h.serviceSpec())
    }

    @Test
    fun `newer service state cancels a pending render`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.initChannels()

        h.manager.updateServiceStateNotification(ConnectionState.Connecting(attempt = 1), populatedTelemetry())
        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, populatedTelemetry())

        advanceUntilIdle()
        assertEquals(text(Res.string.disconnected), h.serviceSpec()?.title)
    }

    @Test
    fun `identical service state can repost after notifications are cleared`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.initChannels()
        val telemetry = populatedTelemetry()

        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, telemetry)
        advanceUntilIdle()
        // Align the replayed snapshot with the now-cached rendered message; the post-clear update is then identical.
        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, telemetry)
        advanceUntilIdle()

        h.manager.clearNotifications()
        assertNull(h.serviceSpec())

        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, telemetry)
        advanceUntilIdle()
        assertNotNull(h.serviceSpec())
    }

    @Test
    fun `a running flash makes the service notification a promotable progress notification`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)
            h.manager.initChannels()
            h.manager.updateServiceStateNotification(ConnectionState.Disconnected, populatedTelemetry())
            advanceUntilIdle()

            h.firmwareUpdateStatus.publishProgress(
                FirmwareUpdateProgress(UiText.DynamicString("Writing firmware"), percent = 42),
            )
            advanceUntilIdle()

            val posted = assertNotNull(h.serviceSpec())
            assertEquals(text(Res.string.firmware_update_in_progress), posted.title)
            assertEquals("Writing firmware", posted.text)
            assertEquals(StyleSpec.Progress(percent = 42), posted.style)
            assertTrue(posted.requestPromotedOngoing)
            assertEquals("42%", posted.shortCriticalText)

            h.firmwareUpdateStatus.publishProgress(null)
            advanceUntilIdle()
            assertFalse(assertNotNull(h.serviceSpec()).requestPromotedOngoing)
            assertEquals(text(Res.string.disconnected), h.serviceSpec()?.title)
        }

    @Test
    fun `service state seeds local stats before the local node row is available`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.nodes.updateLocalStats(
            LocalStats.Builder()
                .also { wb ->
                    wb.uptime_seconds = 1
                    wb.num_online_nodes = 2
                    wb.num_total_nodes = 3
                }
                .build(),
        )
        h.manager.initChannels()

        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, telemetry = null)
        advanceUntilIdle()

        val nodesLine = text(Res.string.local_stats_nodes, 2, 3)
        assertTrue(assertNotNull(h.serviceSpec()?.text).contains(nodesLine))
    }

    @Test
    fun `the service notification is not promoted while the live update is off`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.manager.initChannels()

        h.manager.updateServiceStateNotification(ConnectionState.Connected, populatedTelemetry())
        advanceUntilIdle()

        val posted = assertNotNull(h.serviceSpec())
        assertFalse(posted.requestPromotedOngoing)
        assertNull(posted.shortCriticalText)
    }

    @Test
    fun `mesh status promotes the service notification until it is turned off`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.nodes.setNodeCounts(online = 3, total = 12)
        h.packets.unreadTotal.value = 2
        h.manager.initChannels()
        h.manager.updateServiceStateNotification(ConnectionState.Connected, populatedTelemetry())
        advanceUntilIdle()
        val offTitle = h.serviceSpec()?.title

        h.liveUpdatePrefs.setMode(LiveUpdateMode.MeshStatus)
        settle()

        val posted = assertNotNull(h.serviceSpec())
        assertTrue(posted.requestPromotedOngoing)
        assertEquals("3/12", posted.shortCriticalText)
        assertEquals(text(Res.string.live_update_nodes_online, 3, 12), h.serviceBigText()?.lineSequence()?.first())
        assertTrue(h.serviceBigText().orEmpty().contains(text(Res.string.live_update_unread, 2)))
        assertEquals(offTitle, posted.title)
        val stop = posted.actions.single()
        assertEquals(ActionKind.StopLiveUpdate, stop.kind)
        assertEquals(text(Res.string.live_update_stop_action), stop.label)
        assertEquals(LiveUpdateStopReceiver.ACTION_STOP, stop.intent.action)
        assertEquals(IntentTarget.LiveUpdateStopReceiver, stop.intent.target)

        h.liveUpdatePrefs.setMode(LiveUpdateMode.Off)
        settle()
        val off = assertNotNull(h.serviceSpec())
        assertFalse(off.requestPromotedOngoing)
        assertNull(off.shortCriticalText)
        assertEquals(offTitle, off.title)
        assertTrue(off.actions.isEmpty())
    }

    @Test
    fun `firmware progress outranks a running live update`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        h.nodes.setNodeCounts(online = 1, total = 1)
        h.liveUpdatePrefs.setMode(LiveUpdateMode.MeshStatus)
        h.manager.initChannels()
        h.manager.updateServiceStateNotification(ConnectionState.Connected, populatedTelemetry())
        settle()
        assertEquals("1/1", h.serviceSpec()?.shortCriticalText)

        h.firmwareUpdateStatus.publishProgress(
            FirmwareUpdateProgress(UiText.DynamicString("Writing firmware"), percent = 42),
        )
        settle()

        val flashing = assertNotNull(h.serviceSpec())
        assertEquals(text(Res.string.firmware_update_in_progress), flashing.title)
        assertEquals(StyleSpec.Progress(percent = 42), flashing.style)
        assertEquals("42%", flashing.shortCriticalText)
        assertTrue(flashing.actions.isEmpty())

        h.firmwareUpdateStatus.publishProgress(null)
        settle()
        assertEquals("1/1", h.serviceSpec()?.shortCriticalText)
    }

    @Test
    fun `a tracked node is shown until it is deleted and then the live update turns off`() =
        runWithRenderScope { scope ->
            val h = NotificationHarness(scope)
            val tracked =
                Node(
                    num = TRACKED_NUM,
                    user =
                    User.Builder()
                        .also { wb ->
                            wb.long_name = "Base camp"
                            wb.short_name = "BASE"
                        }
                        .build(),
                    deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = 77 }.build(),
                )
            h.nodes.setNodes(listOf(tracked))
            h.manager.initChannels()
            h.manager.updateServiceStateNotification(ConnectionState.Disconnected, populatedTelemetry())
            settle()

            h.liveUpdatePrefs.setMode(LiveUpdateMode.TrackNode(TRACKED_NUM))
            settle()

            val posted = assertNotNull(h.serviceSpec())
            assertEquals("Base camp", posted.title)
            assertTrue(posted.requestPromotedOngoing)
            assertEquals("77%", posted.shortCriticalText)
            // A dropped link keeps the mode and says so.
            assertEquals(text(Res.string.disconnected), posted.subText)

            h.nodes.setNodes(emptyList())
            settle()
            assertEquals(LiveUpdateMode.Off, h.liveUpdatePrefs.mode.value)
            assertFalse(assertNotNull(h.serviceSpec()).requestPromotedOngoing)
            assertEquals(text(Res.string.disconnected), h.serviceSpec()?.title)
        }

    @Test
    fun `a tracked node's heard time keeps aging while it sends nothing`() = runWithRenderScope { scope ->
        val h = NotificationHarness(scope)
        val heardAt = 1_700_000_000L
        var clock = heardAt + 10
        val tracked =
            Node(
                num = TRACKED_NUM,
                user = User.Builder().also { wb -> wb.long_name = "Base camp" }.build(),
                lastHeard = heardAt.toInt(),
            )
        h.nodes.setNodes(listOf(tracked))
        h.manager.clockSeconds = { clock }
        h.manager.initChannels()
        h.manager.updateServiceStateNotification(ConnectionState.Disconnected, populatedTelemetry())
        h.liveUpdatePrefs.setMode(LiveUpdateMode.TrackNode(TRACKED_NUM))
        runCurrent()

        val heardNow = text(Res.string.live_update_heard_now)
        assertTrue(h.serviceBigText().orEmpty().contains(heardNow))
        assertNull(h.serviceSpec()?.shortCriticalText)

        clock = heardAt + 120
        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals(KeyedNotificationText.durationText(120, DurationUnit.MINUTES), h.serviceSpec()?.shortCriticalText)
        assertFalse(h.serviceBigText().orEmpty().contains(heardNow))
    }

    private fun populatedTelemetry() = Telemetry.Builder()
        .also { wb ->
            wb.local_stats =
                LocalStats.Builder()
                    .also { wb ->
                        wb.uptime_seconds = 1
                        wb.num_online_nodes = 1
                        wb.num_total_nodes = 1
                    }
                    .build()
        }
        .build()

    private companion object {
        const val TRACKED_NUM = 42
    }
}
