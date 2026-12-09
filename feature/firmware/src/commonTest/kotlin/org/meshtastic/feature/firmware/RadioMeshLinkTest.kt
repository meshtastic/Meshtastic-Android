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
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioController
import org.meshtastic.core.testing.TestDataFactory
import org.meshtastic.proto.ClientNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RadioMeshLinkTest {

    private val radio = FakeRadioController()
    private val requests = mutableListOf<Int>()

    init {
        radio.onRequestRebootOta = { destNum, _, _ -> requests += destNum }
    }

    @Test
    fun `an OTA request goes to the node the app is connected to`() = runTest {
        val nodes = FakeNodeRepository().apply { setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = 42)) }

        RadioMeshLink(radio, nodes, FirmwareUpdateStatusRepository()).requestOtaReboot(mode = 1, hash = null)

        assertEquals(listOf(42), requests)
    }

    @Test
    fun `an unknown node number sends no OTA request`() = runTest {
        RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository())
            .requestOtaReboot(mode = 1, hash = null)

        assertTrue(requests.isEmpty())
    }

    @Test
    fun `OTA preflight flags the status while it runs and clears it when it throws`() = runTest {
        val status = FirmwareUpdateStatusRepository()
        val link = RadioMeshLink(radio, FakeNodeRepository(), status)
        var during = false

        assertFailsWith<IllegalStateException> {
            link.withOtaPreflight {
                during = status.status.value.isAwaitingOtaStatus
                error("boom")
            }
        }

        assertTrue(during)
        assertFalse(status.status.value.isAwaitingOtaStatus)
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
