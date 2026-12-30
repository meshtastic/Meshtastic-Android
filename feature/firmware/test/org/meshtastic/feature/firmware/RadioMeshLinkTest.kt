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
package org.meshtastic.feature.firmware

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.AdminMessage
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.OTAMode
import org.meshtastic.sdk.AdminResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioMeshLinkTest {

    private val radio = FakeRadioController()
    private val requests = mutableListOf<Int>()

    init {
        radio.onRequestRebootOta = { destNum, _, _ -> requests += destNum }
    }

    private fun otaEvent(mode: OTAMode, hash: ByteString = ByteString.EMPTY) = AdminMessage.OTAEvent.Builder()
        .also {
            it.reboot_ota_mode = mode
            it.ota_hash = hash
        }
        .build()

    @Test
    fun `an OTA request goes to the node the app is connected to with its mode and hash`() = runTest {
        val nodes = FakeNodeRepository().apply { setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = 42)) }
        val sent = mutableListOf<Triple<Int, Int, List<Byte>?>>()
        radio.onRequestRebootOta = { dest, mode, hash -> sent += Triple(dest, mode, hash?.toList()) }
        val hash = byteArrayOf(1, 2, 3).toByteString()

        val result =
            RadioMeshLink(radio, nodes, FirmwareUpdateStatusRepository()).requestOta(otaEvent(OTAMode.OTA_WIFI, hash))

        assertEquals(
            listOf<Triple<Int, Int, List<Byte>?>>(Triple(42, OTAMode.OTA_WIFI.value, listOf<Byte>(1, 2, 3))),
            sent,
        )
        assertEquals(AdminResult.Success(Unit), result)
    }

    @Test
    fun `an unknown node number sends no OTA request`() = runTest {
        RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
            .requestOta(otaEvent(OTAMode.OTA_BLE))

        assertTrue(requests.isEmpty())
    }

    @Test
    fun `an OTA request starts the preflight and releasing the radio ends it`() = runTest {
        val status = FirmwareUpdateStatusRepository()
        val link = RadioMeshLink(radio, FakeNodeRepository(), status)
        val authorization = FirmwareUpdateAuthorization(1)

        link.forAuthorization(authorization).requestOta(otaEvent(OTAMode.OTA_BLE))
        val whileAwaiting = status.status.value
        link.forAuthorization(authorization).release()

        assertTrue(whileAwaiting.isAwaitingOtaStatus)
        assertTrue(whileAwaiting.isOtaUpdateActive)
        assertFalse(status.status.value.isAwaitingOtaStatus)
        assertTrue(status.status.value.isOtaUpdateActive)
    }

    @Test
    fun `a stale release leaves a newer flash OTA preflight awaiting its status`() = runTest {
        val nodes = FakeNodeRepository().apply { setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = 42)) }
        val status = FirmwareUpdateStatusRepository()
        val link = RadioMeshLink(radio, nodes, status)
        val stale = FirmwareUpdateAuthorization(1)
        val fresh = FirmwareUpdateAuthorization(2)

        link.forAuthorization(stale).requestOta(otaEvent(OTAMode.OTA_BLE))
        link.forAuthorization(fresh).requestOta(otaEvent(OTAMode.OTA_BLE))
        link.forAuthorization(stale).release()

        assertTrue(status.status.value.isAwaitingOtaStatus, "the newer flash's preflight stays active")
        link.forAuthorization(fresh).release()
        assertFalse(status.status.value.isAwaitingOtaStatus)
    }

    @Test
    fun `release deselects only the armed flash target and keeps its restore authorization`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val link = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
        radio.setDeviceAddress(target)
        val authorization = radio.beginFirmwareUpdate(target)

        link.forAuthorization(authorization).release()

        assertEquals("n", radio.selectedDeviceAddress, "the release deselects the selected flash target")
        assertTrue(radio.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = false))
        assertEquals(target, radio.selectedDeviceAddress)
    }

    @Test
    fun `a release with no armed flash leaves another radio selected`() = runTest {
        val other = "x11:22:33:44:55:66"
        val link = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
        radio.setDeviceAddress(other)

        link.forAuthorization(FirmwareUpdateAuthorization(1)).release()

        assertEquals(other, radio.selectedDeviceAddress)
    }

    @Test
    fun `a stale release never spends a newer flash authorization`() = runTest {
        val staleTarget = "xAA:BB:CC:DD:EE:FF"
        val selected = "x11:22:33:44:55:66"
        val link = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
        radio.setDeviceAddress(selected)
        val stale = radio.beginFirmwareUpdate(staleTarget)
        val fresh = radio.beginFirmwareUpdate(selected)

        link.forAuthorization(stale).release()

        assertEquals(selected, radio.selectedDeviceAddress, "the newer flash target stays selected")

        // Release the newer authorization through the link while its target is selected: the grant deselects the
        // radio, and the restore afterwards only succeeds while the newer grant survived the stale release.
        link.forAuthorization(fresh).release()
        assertEquals("n", radio.selectedDeviceAddress, "the fresh release deselects its own target")
        assertTrue(radio.restoreAfterFirmwareUpdate(selected, fresh, refreshGattCache = false))
        assertEquals(selected, radio.selectedDeviceAddress, "the restore reselects the flashed radio")
    }

    @Test
    fun `a retry sees an answer identical to the one the previous attempt received`() =
        runTest(UnconfinedTestDispatcher()) {
            val answer = ClientNotification.Builder().also { it.message = "Rebooting to BLE OTA" }.build()
            val link = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
            radio.setClientNotification(answer)
            val received = mutableListOf<ClientNotification>()

            val collecting = launch { link.notifications.collect { received += it } }
            assertTrue(received.isEmpty(), "a notification held before subscribing is not an answer")
            radio.setClientNotification(answer)

            assertEquals(listOf(answer), received)
            collecting.cancel()
        }

    @Test
    fun `an OTA status notification is cleared from the radio once it is delivered`() =
        runTest(UnconfinedTestDispatcher()) {
            val link = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
            val received = mutableListOf<ClientNotification>()
            val collecting = launch { link.notifications.collect { received += it } }

            radio.setClientNotification(
                ClientNotification.Builder().also { it.message = "Rebooting to BLE OTA" }.build(),
            )

            assertEquals(1, received.size)
            assertNull(radio.clientNotification.value)
            collecting.cancel()
        }
}
