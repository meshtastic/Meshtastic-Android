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
package org.meshtastic.core.domain.usecase.settings

import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.Node
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.proto.HardwareModel
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IsOtaCapableUseCaseTest {

    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var radioController: FakeRadioController
    private lateinit var deviceHardwareRepository: FakeDeviceHardwareRepository
    private lateinit var radioPrefs: FakeRadioPrefs
    private lateinit var useCase: IsOtaCapableUseCase

    @BeforeTest
    fun setUp() {
        nodeRepository = FakeNodeRepository()
        radioController = FakeRadioController()
        deviceHardwareRepository = FakeDeviceHardwareRepository()
        radioPrefs = FakeRadioPrefs()

        useCase =
            IsOtaCapableUseCaseImpl(
                nodeRepository = nodeRepository,
                radioController = radioController,
                radioPrefs = radioPrefs,
                deviceHardwareRepository = deviceHardwareRepository,
            )
    }

    @Test
    fun `invoke returns true when ota capable`() = runTest {
        // Arrange
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.TBEAM }.build())
        nodeRepository.setOurNode(node)
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.devAddr.value = "x12345678" // x for BLE

        val hw =
            DeviceHardware(
                activelySupported = true,
                architecture = "esp32",
                hwModel = HardwareModel.TBEAM.value,
                requiresDfu = false,
            )
        deviceHardwareRepository.setHardwareForModel(HardwareModel.TBEAM.value, hw)

        useCase().test {
            assertTrue(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns false when ota not capable`() = runTest {
        // Arrange
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.TBEAM }.build())
        nodeRepository.setOurNode(node)
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.devAddr.value = "x12345678" // x for BLE

        val hw = DeviceHardware(activelySupported = false, hwModel = HardwareModel.TBEAM.value)
        deviceHardwareRepository.setHardwareForModel(HardwareModel.TBEAM.value, hw)

        useCase().test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns true when requires Dfu and actively supported`() = runTest {
        // Arrange
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.TBEAM }.build())
        nodeRepository.setOurNode(node)
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.devAddr.value = "x12345678" // x for BLE

        val hw =
            DeviceHardware(
                activelySupported = true,
                architecture = "nrf52840",
                hwModel = HardwareModel.TBEAM.value,
                requiresDfu = true,
            )
        deviceHardwareRepository.setHardwareForModel(HardwareModel.TBEAM.value, hw)

        useCase().test {
            assertTrue(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns false when hardware model is UNSET`() = runTest {
        // Arrange
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.UNSET }.build())
        nodeRepository.setOurNode(node)
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.devAddr.value = "x12345678" // x for BLE

        useCase().test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns false when disconnected`() = runTest {
        nodeRepository.setOurNode(Node(num = 123))
        radioController.setConnectionState(ConnectionState.Disconnected)

        useCase().test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns false when node is null`() = runTest {
        nodeRepository.setOurNode(null)
        radioController.setConnectionState(ConnectionState.Connected)

        useCase().test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `invoke returns false when address is not ota capable`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.hw_model = HardwareModel.TBEAM }.build())
        nodeRepository.setOurNode(node)
        radioController.setConnectionState(ConnectionState.Connected)
        radioPrefs.devAddr.value = "mqtt://example.com"

        useCase().test {
            assertFalse(awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
