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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.device.FakeDeviceHardwareRepository
import org.meshtastic.core.testing.device.FakeFirmwareReleaseRepository
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.support.TestDataFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Integration-style tests that wire a real [FirmwareUpdateViewModel] to fake/mock collaborators and verify end-to-end
 * state transitions.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirmwareUpdateIntegrationTest {

    private val testDispatcher = StandardTestDispatcher()

    private val firmwareReleaseRepository = FakeFirmwareReleaseRepository()
    private val deviceHardwareRepository = FakeDeviceHardwareRepository()
    private val maintenanceUf2Repository = FakeMaintenanceUf2Repository()
    private val nodeRepository = FakeNodeRepository()
    private val radioController = FakeRadioController()
    private val radioPrefs = FakeRadioPrefs()
    private val bootloaderWarningDataSource = FakeBootloaderWarningSource()
    private val firmwareRecoveryDataSource = FakeFirmwareRecoverySource()
    private val firmwareUpdateManager = FakeFirmwareUpdateManager()
    private val usbManager = FakeFirmwareUsbManager()
    private val fileHandler = FakeFirmwareFileHandler()
    private val firmwareRetriever = FakeFirmwareRetriever()
    private val analytics = FakePlatformAnalytics()

    private val stableRelease = FirmwareRelease(id = "1", title = "2.5.0", zipUrl = "url", releaseNotes = "")
    private val hardware = DeviceHardware(hwModel = 1, architecture = "esp32", platformioTarget = "tbeam")

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        firmwareReleaseRepository.setStableRelease(stableRelease)
        firmwareReleaseRepository.setAlphaRelease(stableRelease)
        radioPrefs.devAddr.value = "!1234abcd"
        deviceHardwareRepository.defaultResult = Result.success(hardware)

        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.4.0", pioEnv = "tbeam"),
        )
        nodeRepository.setOurNode(
            TestDataFactory.createTestNode(
                num = 123,
                userId = "!1234abcd",
                hwModel = org.meshtastic.proto.HardwareModel.TLORA_V2,
            ),
        )
    }

    private fun createViewModel() = FirmwareUpdateViewModel(
        firmwareReleaseRepository,
        deviceHardwareRepository,
        maintenanceUf2Repository,
        nodeRepository,
        radioController,
        radioPrefs,
        bootloaderWarningDataSource,
        firmwareRecoveryDataSource,
        firmwareUpdateManager,
        usbManager,
        fileHandler,
        firmwareRetriever,
        RadioOperationLock(),
        TestApplicationCoroutineScope(testDispatcher),
        analytics,
        NodeRestartTracker(TestApplicationCoroutineScope(testDispatcher)),
        FakeBluetoothRepository(),
        FirmwareUpdateStatusRepository(),
        FakeUiPrefs(),
        FakeRadioConfigRepository(),
        FakeNodeManager(),
    )

    @Test
    fun `ViewModel initialises to Ready with release and device info`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        val state = vm.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertTrue(state.release != null, "Release should be available")
        assertTrue(state.currentFirmwareVersion != null, "Firmware version should be available")
    }

    @Test
    fun `startUpdate transitions through Updating to Success when manager succeeds`() = runTest {
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Updating(ProgressState()))
            updateState(FirmwareUpdateState.Success())
            null
        }

        val vm = createViewModel()
        advanceUntilIdle()
        vm.startUpdate()
        advanceUntilIdle()

        val state = vm.state.value
        assertTrue(
            state is FirmwareUpdateState.Success ||
                state is FirmwareUpdateState.Verifying ||
                state is FirmwareUpdateState.VerificationFailed,
            "Expected post-success state, got: $state",
        )
    }

    @Test
    fun `startUpdate sets Error state when manager reports failure`() = runTest {
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(
                FirmwareUpdateState.Error(org.meshtastic.core.resources.UiText.DynamicString("Transfer failed")),
            )
            null
        }

        val vm = createViewModel()
        advanceUntilIdle()
        vm.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(vm.state.value)
    }

    @Test
    fun `cancelUpdate returns ViewModel to Ready state`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.cancelUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Ready>(vm.state.value)
    }
}
