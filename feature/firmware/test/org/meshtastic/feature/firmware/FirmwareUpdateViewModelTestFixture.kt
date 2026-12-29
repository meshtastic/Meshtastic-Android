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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.model.OtafixBleDfuEntry
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioController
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
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.LocalConfig
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
abstract class FirmwareUpdateViewModelTestFixture {

    internal val testDispatcher = StandardTestDispatcher()

    internal val firmwareReleaseRepository = FakeFirmwareReleaseRepository()
    internal val deviceHardwareRepository = FakeDeviceHardwareRepository()
    internal val maintenanceUf2Repository = FakeMaintenanceUf2Repository()
    internal val nodeRepository = FakeNodeRepository()
    internal val nodeManager = FakeNodeManager()
    internal val radioController = FakeRadioController()
    internal val radioPrefs = FakeRadioPrefs()
    internal val bootloaderWarningDataSource = FakeBootloaderWarningSource()
    internal val firmwareRecoveryDataSource = FakeFirmwareRecoverySource()
    internal val firmwareUpdateManager = FakeFirmwareUpdateManager()
    internal val usbManager = FakeFirmwareUsbManager()
    internal val fileHandler = FakeFirmwareFileHandler()
    internal val firmwareRetriever = FakeFirmwareRetriever()
    internal val analytics = FakePlatformAnalytics()
    internal val bluetoothRepository = FakeBluetoothRepository()
    internal val radioOperationLock = RadioOperationLock()
    internal val radioConfigRepository = FakeRadioConfigRepository()

    internal lateinit var viewModel: FirmwareUpdateViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        // Setup default mocks
        val release = FirmwareRelease(id = "1", title = "1.0.0", zipUrl = "url", releaseNotes = "notes")
        firmwareReleaseRepository.setStableRelease(release)
        firmwareReleaseRepository.setAlphaRelease(release)

        radioPrefs.devAddr.value = "!1234abcd"

        val hardware = DeviceHardware(hwModel = 1, architecture = "esp32", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)

        bootloaderWarningDataSource.dismissed = false
        maintenanceUf2Repository.snapshot = MaintenanceUf2Manifest()

        // No stranded-device recovery record by default; recovery tests override this.
        firmwareRecoveryDataSource.pending.value = null

        // Setup node info
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )
        val node =
            TestDataFactory.createTestNode(
                num = 123,
                userId = "!1234abcd",
                hwModel = org.meshtastic.proto.HardwareModel.TLORA_V2,
            )
        nodeRepository.setOurNode(node)
        radioController.localNodeNum = 123
        // Simulate the SDK handshake publishing a fresh session report when a session arrives or fresh metadata lands.
        radioController.onActiveSessionAdmitted = { session ->
            val info = nodeRepository.myNodeInfo.value
            nodeManager.publishConnectionIdentity(
                sessionGeneration = session.generation,
                address = session.address,
                nodeNum = info?.myNodeNum ?: 123,
                deviceId = info?.deviceId,
                firmwareVersion = info?.firmwareVersion,
            )
        }
        nodeRepository.onMyNodeInfoSet = { info ->
            radioController.activeSession.value?.let { session ->
                nodeManager.publishConnectionIdentity(
                    sessionGeneration = session.generation,
                    address = session.address,
                    nodeNum = info?.myNodeNum ?: 123,
                    deviceId = info?.deviceId,
                    firmwareVersion = info?.firmwareVersion,
                )
            }
        }

        // Setup file handler

        viewModel = createViewModel()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    internal fun createViewModel(
        analytics: PlatformAnalytics = this.analytics,
        controller: RadioController = radioController,
    ) = FirmwareUpdateViewModel(
        firmwareReleaseRepository,
        deviceHardwareRepository,
        maintenanceUf2Repository,
        nodeRepository,
        controller,
        radioPrefs,
        bootloaderWarningDataSource,
        firmwareRecoveryDataSource,
        firmwareUpdateManager,
        usbManager,
        fileHandler,
        firmwareRetriever,
        radioOperationLock,
        TestApplicationCoroutineScope(testDispatcher),
        analytics,
        nodeRestartTracker,
        bluetoothRepository,
        firmwareUpdateStatusRepository,
        FakeUiPrefs(),
        radioConfigRepository,
        nodeManager,
    )

    internal val firmwareUpdateStatusRepository = FirmwareUpdateStatusRepository()

    /** The restart window the view model arms; tests assert on it directly. */
    internal val nodeRestartTracker = NodeRestartTracker(TestApplicationCoroutineScope(testDispatcher))

    /** An nRF52 on BLE with a Meshtastic bootloader build, whose firmware reports [packedBootloader] (0 for none). */
    internal fun TestScope.useBleNrf52WithBootloaderBuild(packedBootloader: Int, notInUpdateMode: Boolean = true) {
        val hardware = DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "x1234abcd"
        radioPrefs.devName.value = null
        maintenanceUf2Repository.snapshot =
            MaintenanceUf2Manifest(otafixReleaseTag = "2.6.0", otafixSupportedTargets = listOf("tbeam"))
        val node = TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")
        nodeRepository.setOurNode(
            node.copy(metadata = DeviceMetadata.Builder().bootloader_version(packedBootloader).build()),
        )
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(
                UpdateEvent.Failed(UpdateFailure.Other("device not found"), notInUpdateMode = notInUpdateMode)
                    .toErrorState(),
            )
            null
        }
    }

    /** An nRF52 node over BLE, whose normal update persists a recovery record. */
    internal fun TestScope.useRecoverableBleNode() {
        val hardware = DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "x1234abcd"
        radioPrefs.devName.value = null
        viewModel = createViewModel()
        advanceUntilIdle()
    }

    internal fun TestScope.assertFailureRetiresRecord(failure: FirmwareUpdateState.Error) {
        useRecoverableBleNode()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(failure)
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertTrue(firmwareRecoveryDataSource.clearCount > 0)
    }

    /** A RAK4631 over BLE on bootloader 0.9.2, which the 2.6.0 BLE bootloader package covers. */
    internal fun useRak4631WithBleBootloaderPackage() {
        val hardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52840",
                platformioTarget = "rak4631",
                softDeviceVariant = SoftDeviceVariant.S140_6_1_1,
            )
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "x1234abcd"
        radioPrefs.devName.value = "RAK4631"
        maintenanceUf2Repository.snapshot =
            MaintenanceUf2Manifest(
                otafixReleaseTag = "2.6.0",
                otafixBase = "https://github.com/meshtastic/nRF52_Bootloader/releases/download/2.6.0",
                otafixBleDfuByTarget =
                mapOf(
                    "rak4631" to
                        OtafixBleDfuEntry(
                            otafixBoardSlug = "wiscore_rak4631_board",
                            softDevice = "6.1.1",
                            bleModel = "WisBlock RAK4631",
                            sha256 = "00",
                        ),
                ),
            )
        nodeRepository.setOurNode(
            TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")
                .copy(metadata = DeviceMetadata.Builder().bootloader_version(0x000902).build()),
        )
    }

    internal fun pairing(mode: Config.BluetoothConfig.PairingMode) = radioConfigRepository.setLocalConfigDirect(
        LocalConfig.Builder().bluetooth(Config.BluetoothConfig.Builder().enabled(true).mode(mode).build()).build(),
    )
}
