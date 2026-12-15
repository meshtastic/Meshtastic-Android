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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.Notification
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.mqtt.FakeMqttManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager.ClientPost
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.DuplicatedPublicKey
import org.meshtastic.proto.KeyVerificationNumberRequest
import org.meshtastic.proto.LogRecord
import org.meshtastic.proto.User
import org.meshtastic.sdk.MeshEvent
import org.meshtastic.sdk.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioSessionEventHandlerTest {

    private class Harness(scope: CoroutineScope) {
        val radio =
            FakeRadioInterfaceService(scope).apply {
                setDeviceAddress("tcp:events")
                connect()
            }
        val session: RadioSessionContext = checkNotNull(radio.activeSession.value)
        val notifications = FakeMeshNotificationManager()
        val serviceRepository = FakeServiceRepository()
        val firmwareUpdates = FirmwareUpdateStatusRepository()
        val nodeManager = NodeManagerImpl(FakeNodeRepository(), notifications, radio, scope.asServiceScope())
        val handler =
            RadioSessionEventHandler(
                serviceStateWriter = serviceRepository,
                mqttManager = FakeMqttManager(),
                nodeManager = nodeManager,
                serviceNotifications = notifications,
                firmwareUpdateStatusRepository = firmwareUpdates,
                radioInterfaceService = radio,
                scope = scope.asServiceScope(),
            )
                .apply { titleResolver = { resource -> resource.key } }

        fun holdNodeWithKey(key: ByteString) {
            nodeManager.updateNode(REMOTE) {
                Node(num = REMOTE, user = User.Builder().also { u -> u.public_key = key }.build(), publicKey = key)
            }
        }
    }

    @Test
    fun `a refused key flags the node and keeps the offered key for comparison`() = runTest {
        val harness = Harness(backgroundScope)
        harness.holdNodeWithKey(heldKey)

        harness.handler.handle(MeshEvent.SecurityWarning.PublicKeyMismatch(NodeId(REMOTE), offeredKey), harness.session)

        val node = harness.nodeManager.nodeDBbyNodeNum.getValue(REMOTE)
        assertFalse(node.keyMatch)
        assertEquals(offeredKey, node.newPublicKey)
        assertEquals(heldKey, node.publicKey)
    }

    @Test
    fun `a refused announcement without a 32-byte key leaves the node alone`() = runTest {
        val unusable =
            listOf(
                ByteString.EMPTY,
                ByteArray(Node.PUBLIC_KEY_SIZE - 1) { 0x22 }.toByteString(),
                ByteArray(Node.PUBLIC_KEY_SIZE + 1) { 0x22 }.toByteString(),
            )
        for (offered in unusable) {
            val harness = Harness(backgroundScope)
            harness.holdNodeWithKey(heldKey)

            harness.handler.handle(
                MeshEvent.SecurityWarning.PublicKeyMismatch(NodeId(REMOTE), offered),
                harness.session,
            )

            val node = harness.nodeManager.nodeDBbyNodeNum.getValue(REMOTE)
            assertTrue(node.keyMatch, "a ${offered.size}-byte offer flagged the node")
            assertNull(node.newPublicKey, "a ${offered.size}-byte offer was kept for comparison")
        }
    }

    @Test
    fun `platform-suppressed client notification skips modal state`() = runTest {
        val harness = Harness(backgroundScope)
        val notification = protectedPositionAdvisory()
        harness.notifications.suppressClientModal = { it == notification }

        harness.handler.handle(MeshEvent.Notification(notification), harness.session)
        runCurrent()

        assertNull(harness.serviceRepository.clientNotification.value)
    }

    @Test
    fun `default platform policy publishes the client notification modal`() = runTest {
        val harness = Harness(backgroundScope)
        val notification = protectedPositionAdvisory()
        harness.notifications.suppressClientModal = { false }

        harness.handler.handle(MeshEvent.Notification(notification), harness.session)
        runCurrent()

        assertEquals(notification, harness.serviceRepository.clientNotification.value)
    }

    @Test
    fun `a key verification request posts under its own title as information`() = runTest {
        val harness = Harness(backgroundScope)
        val request =
            ClientNotification.Builder()
                .also { it.key_verification_number_request = KeyVerificationNumberRequest.Builder().build() }
                .build()

        harness.handler.handle(MeshEvent.Notification(request), harness.session)
        runCurrent()

        assertTrue(
            ClientPost(request, "key_verification_request_title", Notification.Type.Info) in
                harness.notifications.clientPosts,
        )
    }

    @Test
    fun `a duplicated public key posts as a warning`() = runTest {
        val harness = Harness(backgroundScope)
        val duplicated =
            ClientNotification.Builder()
                .also { it.duplicated_public_key = DuplicatedPublicKey.Builder().build() }
                .build()

        harness.handler.handle(MeshEvent.Notification(duplicated), harness.session)
        runCurrent()

        assertTrue(
            ClientPost(duplicated, "duplicated_public_key_title", Notification.Type.Warning) in
                harness.notifications.clientPosts,
        )
    }

    @Test
    fun `an OTA status notification during an update posts no generic alert`() = runTest {
        val harness = Harness(backgroundScope)
        harness.firmwareUpdates.beginOtaUpdate()

        harness.handler.handle(MeshEvent.Notification(otaRebooting), harness.session)
        runCurrent()

        assertTrue(harness.notifications.clientPosts.isEmpty())
    }

    @Test
    fun `an OTA status notification outside an update is delivered`() = runTest {
        val harness = Harness(backgroundScope)

        harness.handler.handle(MeshEvent.Notification(otaRebooting), harness.session)
        runCurrent()

        val posted = ClientPost(otaRebooting, "client_notification", Notification.Type.Info)
        assertTrue(posted in harness.notifications.clientPosts)
    }

    private fun protectedPositionAdvisory() = ClientNotification.Builder()
        .also { wb ->
            wb.message = "Location sharing is disabled on this channel"
            wb.reply_id = 100
            wb.time = 1_000
            wb.level = LogRecord.Level.WARNING
        }
        .build()

    private companion object {
        const val REMOTE = 0x1234
        val heldKey = ByteArray(Node.PUBLIC_KEY_SIZE) { 0x11 }.toByteString()
        val offeredKey = ByteArray(Node.PUBLIC_KEY_SIZE) { 0x22 }.toByteString()

        // AdminModule sends "Rebooting to %s OTA" before switching to the OTA loader.
        val otaRebooting = ClientNotification.Builder().also { it.message = "Rebooting to WiFi OTA" }.build()
    }
}
