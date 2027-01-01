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
package org.meshtastic.core.data.manager

import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.util.appClock
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.alert.AlertLevel
import org.meshtastic.core.model.alert.AlertSenderDecision
import org.meshtastic.core.model.alert.WEATHER_AND_ALERTS_PORT
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.public_alerts_request_body_many
import org.meshtastic.core.testing.alert.FakePublicAlertStore
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakeStringResolver
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.proto.MeshPacket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class PublicAlertManagerTest {

    private val nodeManager = FakeNodeManager()
    private val notifications = FakeMeshNotificationManager()
    private val radio = FakeRadioInterfaceService()
    private val session = RadioSessionContext(generation = 1L, address = "tcp:test")

    @Test
    fun undecided_sender_alert_is_held_but_never_shown() = virtualTest {
        val manager = newManager(FakePublicAlertStore(), this)

        receive(manager, from = SENDER)
        runCurrent()

        assertTrue(manager.alerts.value.isEmpty())
        assertEquals(listOf(SENDER), manager.requests.value.map { it.sender.nodeNum })
        assertTrue(notifications.publicAlertPosts.isEmpty())
    }

    @Test
    fun accept_shows_the_active_alert_and_notifies_once() = virtualTest {
        val manager = newManager(FakePublicAlertStore(), this)
        receive(manager, from = SENDER)
        runCurrent()

        manager.accept(SENDER, allowUnverifiedEmergency = false)
        runCurrent()

        val notice = notifications.publicAlertPosts.single()
        assertEquals(manager.alerts.value.single().key, notice.key)
        assertEquals(AlertLevel.Important, notice.level)
        assertEquals(false, notice.silent)
    }

    @Test
    fun decisions_and_ended_alerts_survive_a_new_manager_over_the_same_store() = virtualTest {
        val store = FakePublicAlertStore()
        val first = newManager(store, this)
        receive(first, from = SENDER, revision = 2)
        runCurrent()
        first.accept(SENDER, allowUnverifiedEmergency = false)
        runCurrent()
        advanceTimeBy(ENDED_AFTER_MS)
        runCurrent()

        val second = newManager(store, this)
        runCurrent()
        receive(second, from = SENDER, revision = 1)
        runCurrent()

        assertEquals(AlertSenderDecision.Accepted, second.senders.value.single().decision)
        assertTrue(second.alerts.value.isEmpty())
        assertEquals(1, notifications.publicAlertPosts.size)
    }

    @Test
    fun expiring_alert_leaves_the_list_at_its_end_time() = virtualTest {
        val manager = newManager(FakePublicAlertStore(), this)
        receive(manager, from = SENDER)
        runCurrent()
        manager.accept(SENDER, allowUnverifiedEmergency = false)
        runCurrent()
        val key = manager.alerts.value.single().key

        advanceTimeBy(ENDED_AFTER_MS)
        runCurrent()

        assertTrue(manager.alerts.value.isEmpty())
        assertTrue(key in notifications.cancelledPublicAlerts)
    }

    @Test
    fun several_undecided_senders_leave_one_request_with_the_several_nodes_text() = virtualTest {
        val manager = newManager(FakePublicAlertStore(), this)

        receive(manager, from = SENDER)
        receive(manager, from = OTHER_SENDER)
        runCurrent()

        assertEquals(2, manager.requests.value.size)
        val several = FakeStringResolver().resolve(Res.string.public_alerts_request_body_many)
        assertEquals(several, notifications.senderRequests.last().second)
        assertEquals(1, notifications.audibleSenderRequestCount)
    }

    private fun newManager(store: FakePublicAlertStore, testScope: TestScope): PublicAlertManager {
        radio.sessionScopeResolver = { testScope }
        return PublicAlertManager(
            store = store,
            nodeManager = nodeManager,
            packetRepository = lazy { FakePacketRepository() },
            radioConfigRepository = FakeRadioConfigRepository(),
            serviceNotifications = notifications,
            radioInterfaceService = radio,
            scope = testScope.backgroundScope.asServiceScope(),
            strings = FakeStringResolver(),
        )
    }

    private fun receive(manager: PublicAlertManager, from: Int, revision: Int = 1) {
        val packet = MeshPacket.Builder().also { wb -> wb.from = from }.build()
        val dataPacket =
            DataPacket(
                to = NodeAddress.ID_BROADCAST,
                bytes = alertPayload(revision = revision),
                dataType = WEATHER_AND_ALERTS_PORT,
                from = NodeAddress.numToDefaultId(from),
            )
        manager.handlePublicAlert(packet, dataPacket, MY_NODE, session)
    }

    /** Runs [block] with the app clock following the test's virtual time, so expiry happens without waiting. */
    private fun virtualTest(block: suspend TestScope.() -> Unit) = runTest {
        val previous = appClock
        appClock = VirtualClock(testScheduler)
        try {
            block()
        } finally {
            appClock = previous
        }
    }

    private class VirtualClock(private val scheduler: TestCoroutineScheduler) : Clock {
        override fun now(): Instant =
            Instant.fromEpochMilliseconds(BASE_SECONDS * MILLIS_PER_SECOND + scheduler.currentTime)
    }

    private companion object {
        const val MY_NODE = 0x11111111
        const val SENDER = 0x22222222
        const val OTHER_SENDER = 0x33333333
        const val BASE_SECONDS = 1_800_000_000L
        const val MILLIS_PER_SECOND = 1000L
        const val LIFETIME_SECONDS = 600
        const val ENDED_AFTER_MS = (LIFETIME_SECONDS + 1) * MILLIS_PER_SECOND
        const val ALERT_ID = 7
        const val SEVERITY_EXTREME = 1
        const val STATUS_ACTUAL = 1

        /** A WeatherAndAlerts message with one PublicAlert, encoded by hand from the wire format. */
        fun alertPayload(revision: Int): ByteString {
            val alert = Buffer()
            alert.writeByte(FIELD_ALERT_ID_TAG).writeIntLe(ALERT_ID)
            alert.writeByte(FIELD_REVISION_TAG).writeVarint(revision.toLong())
            alert.writeByte(FIELD_STATUS_TAG).writeVarint(STATUS_ACTUAL.toLong())
            alert.writeByte(FIELD_SEVERITY_TAG).writeVarint(SEVERITY_EXTREME.toLong())
            alert.writeByte(FIELD_ISSUED_TAG).writeIntLe(BASE_SECONDS.toInt())
            alert.writeByte(FIELD_EXPIRES_AFTER_TAG).writeVarint(LIFETIME_SECONDS.toLong())
            val outer = Buffer()
            outer.writeByte(FIELD_ALERT_MESSAGE_TAG).writeVarint(alert.size)
            outer.write(alert.readByteString())
            return outer.readByteString()
        }

        fun Buffer.writeVarint(value: Long): Buffer {
            var rest = value
            while (rest >= VARINT_CONTINUE) {
                writeByte(((rest and VARINT_PAYLOAD) or VARINT_CONTINUE).toInt())
                rest = rest ushr VARINT_BITS
            }
            return writeByte(rest.toInt())
        }

        const val VARINT_BITS = 7
        const val VARINT_PAYLOAD = 0x7FL
        const val VARINT_CONTINUE = 0x80L
        const val FIELD_ALERT_MESSAGE_TAG = 0x0A
        const val FIELD_ALERT_ID_TAG = 0x0D
        const val FIELD_REVISION_TAG = 0x10
        const val FIELD_STATUS_TAG = 0x18
        const val FIELD_SEVERITY_TAG = 0x38
        const val FIELD_ISSUED_TAG = 0x45
        const val FIELD_EXPIRES_AFTER_TAG = 0x48
    }
}
