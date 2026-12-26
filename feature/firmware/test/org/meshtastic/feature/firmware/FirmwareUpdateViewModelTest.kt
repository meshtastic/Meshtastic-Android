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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.repository.FirmwareUpdateProgress
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_recovery_ble_usb
import org.meshtastic.core.resources.firmware_update_battery_low
import org.meshtastic.core.resources.firmware_update_no_device
import org.meshtastic.core.resources.firmware_update_stage_sending
import org.meshtastic.core.resources.firmware_update_unknown_hardware
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.firmwareupdate.FirmwareImageException
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [FirmwareUpdateViewModel] covering initialization, update methods, error paths, and bootloader warnings.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirmwareUpdateViewModelTest : FirmwareUpdateViewModelTestFixture() {

    @Test
    fun `initialization checks for updates and transitions to Ready`() = runTest {
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state is FirmwareUpdateState.Ready)
        assertEquals("1.0.0", state.release?.title)
        assertEquals("1234abcd", state.address) // drop(1)
        assertEquals("0.9.0", state.currentFirmwareVersion)
    }

    @Test
    fun `setReleaseType updates release flow`() = runTest {
        advanceUntilIdle() // let init finish

        val alphaRelease = FirmwareRelease(id = "2", title = "2.0.0-alpha", zipUrl = "url", releaseNotes = "notes")
        firmwareReleaseRepository.setAlphaRelease(alphaRelease)

        viewModel.setReleaseType(FirmwareReleaseType.ALPHA)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state is FirmwareUpdateState.Ready)
        assertEquals("2.0.0-alpha", state.release?.title)
    }

    @Test
    fun `startUpdate sets error if battery is too low`() = runTest {
        val node =
            TestDataFactory.createTestNode(
                num = 123,
                userId = "!1234abcd",
                hwModel = org.meshtastic.proto.HardwareModel.TLORA_V2,
                batteryLevel = 5,
            )
        nodeRepository.setOurNode(node)
        advanceUntilIdle()

        val currentState = viewModel.state.value
        assertTrue(currentState is FirmwareUpdateState.Ready, "Expected Ready state but was $currentState")

        viewModel.startUpdate()
        advanceUntilIdle()

        val errorState = viewModel.state.value
        assertTrue(errorState is FirmwareUpdateState.Error, "Expected Error state but was $errorState")
        val error = errorState.error
        assertTrue(error is UiText.Resource)
        assertEquals(Res.string.firmware_update_battery_low, error.res)
    }

    @Test
    fun `a refused update drive fails the attempt and the next pick starts another`() = runTest {
        val hardware = DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "s/dev/ttyUSB0"
        fileHandler.removable = false
        val recorded = FakePlatformAnalytics()
        viewModel = createViewModel(recorded)
        advanceUntilIdle()
        val artifact = FirmwareArtifact(uri = CommonUri.parse("file:///tmp/firmware.uf2"), fileName = "firmware.uf2")
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.AwaitingFileSave(uf2Artifact = artifact, fileName = "firmware.uf2"))
            artifact
        }
        viewModel.startUpdate()
        advanceUntilIdle()

        viewModel.writeToVolume(CommonUri.parse("content://downloads/tree"))
        advanceUntilIdle()
        viewModel.writeToVolume(CommonUri.parse("content://downloads/tree"))
        advanceUntilIdle()

        assertEquals(
            listOf("flash_start", "flash_error", "flash_start", "flash_error"),
            recorded.named("flash_start", "flash_error", "flash_success"),
        )
        val firstError = recorded.actions.first { it.first == "flash_error" }.second
        assertEquals("uf2", firstError["method"])
        assertEquals("flash_failed", firstError["error_kind"])
        // The drive is a content URI: a refused write reports its class and never a message.
        assertEquals("", firstError["error_message"])
    }

    @Test
    fun `startUpdate transitions to Success if manager returns Success`() = runTest {
        advanceUntilIdle()

        // Mock with 4 arguments
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        // Wait for verifyUpdateResult to hit its timeout and go to VerificationFailed
        val state = viewModel.state.value
        assertTrue(
            state is FirmwareUpdateState.Success ||
                state is FirmwareUpdateState.Verifying ||
                state is FirmwareUpdateState.VerificationFailed,
            "Final state was $state",
        )
    }

    @Test
    fun `a running flash publishes its progress for the service notification`() = runTest {
        advanceUntilIdle()
        val transferring = CompletableDeferred<Unit>()
        val message = UiText.DynamicString("Writing firmware")
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Updating(ProgressState(message = message, progress = 0.42f)))
            transferring.await()
            null
        }

        viewModel.startUpdate()
        runCurrent()

        assertEquals(
            FirmwareUpdateProgress(UiText.Resource(Res.string.firmware_update_stage_sending), percent = 42),
            firmwareUpdateStatusRepository.progress.value,
        )

        transferring.complete(Unit)
        advanceUntilIdle()
        assertNotEquals(42, firmwareUpdateStatusRepository.progress.value?.percent)
    }

    @Test
    fun `startUpdate with wipe factory-resets only after verification succeeds`() = runTest {
        advanceUntilIdle()

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }
        // Start while disconnected: verification blocks on reconnect, and the reset must not have fired yet.
        viewModel.startUpdate(wipeDevice = true)
        runCurrent()

        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "no reset before the device is back and verified")

        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(state.deviceWasWiped, "Success must report the wipe it performed")
        assertTrue(
            analytics.actions.any { (name, attributes) ->
                name == "firmware_update_start" && attributes["wipe_device"] == true
            },
            "the start action reports the wipe the user opted into",
        )
        assertTrue(state.verified, "The Success published after reconnecting is the final, verified one")
        assertEquals(listOf(123), radioController.factoryResetCalls)
    }

    @Test
    fun `startUpdate with wipe never factory-resets when verification fails`() = runTest {
        advanceUntilIdle()

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }
        // Never reconnects → verification times out. A device we cannot confirm updated is never wiped.

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "no factory reset without a verified update")
    }

    @Test
    fun `a failed bootloader check after the firmware was put back shows only once the device is verified`() = runTest {
        advanceUntilIdle()
        val notUpgraded =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(notUpgraded)
            null
        }

        viewModel.startUpdate()
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        assertEquals(notUpgraded, viewModel.state.value)
    }

    @Test
    fun `a failed bootloader check still shows when the device is verified on a retry`() = runTest {
        advanceUntilIdle()
        val notUpgraded =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(notUpgraded)
            null
        }
        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)

        viewModel.retryVerification()
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertEquals(notUpgraded, viewModel.state.value)
    }

    @Test
    fun `a failure shown as the plain message still reports the library failure class`() = runTest {
        // Wi-Fi, because the web app has no Bluetooth update and so would start no attempt to report.
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "esp32", platformioTarget = "tbeam"))
        radioPrefs.devAddr.value = "t192.168.1.1"
        val analytics = FakePlatformAnalytics()
        viewModel = createViewModel(analytics)
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(UpdateEvent.Failed(UpdateFailure.Other("link lost"), writeStarted = true).toErrorState())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        val error = analytics.action("flash_error")
        assertEquals("firmware_update_ota_failed", error["error_class"])
        // A library message can carry addresses, so this class never sends one.
        assertEquals("", error["error_message"])
    }

    @Test
    fun `a radio on an outdated bootloader that never reaches update mode gets the bootloader advice`() = runTest {
        useBleNrf52WithBootloaderBuild(packedBootloader = 0x020509)

        viewModel.startUpdate()
        advanceUntilIdle()

        // The web app has no Bluetooth update, so it never gives Bluetooth advice.
        assertEquals(
            bluetoothFirmwareUpdateSupported,
            assertIs<FirmwareUpdateState.Error>(viewModel.state.value).bootloaderAdvice,
        )
    }

    @Test
    fun `a radio on an outdated bootloader that failed for another reason gets no bootloader advice`() = runTest {
        useBleNrf52WithBootloaderBuild(packedBootloader = 0x020509, notInUpdateMode = false)

        viewModel.startUpdate()
        advanceUntilIdle()

        assertFalse(assertIs<FirmwareUpdateState.Error>(viewModel.state.value).bootloaderAdvice)
    }

    @Test
    fun `a radio on a current bootloader that never reaches update mode gets no bootloader advice`() = runTest {
        useBleNrf52WithBootloaderBuild(packedBootloader = 0x020600)

        viewModel.startUpdate()
        advanceUntilIdle()

        assertFalse(assertIs<FirmwareUpdateState.Error>(viewModel.state.value).bootloaderAdvice)
    }

    @Test
    fun `retrying verification waits for the device again without flashing it again`() = runTest {
        advanceUntilIdle()
        var flashes = 0
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            flashes++
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)

        viewModel.retryVerification()
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertEquals(1, flashes)
    }

    @Test
    fun `verification waits for the device to report the installed release`() = runTest {
        val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
        firmwareReleaseRepository.setStableRelease(release)
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "the old firmware is still reporting")

        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.3.771efca", pioEnv = "tbeam"),
        )
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
    }

    @Test
    fun `a verified update shows the version the radio now reports`() = runTest {
        val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
        firmwareReleaseRepository.setStableRelease(release)
        viewModel = createViewModel()
        advanceUntilIdle()
        val before = viewModel.currentFirmwareVersion.value
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        radioController.setConnectionState(ConnectionState.Connected)
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.3.771efca", pioEnv = "tbeam"),
        )
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertNotEquals("2.8.3.771efca", before)
        assertEquals("2.8.3.771efca", viewModel.currentFirmwareVersion.value)
    }

    @Test
    fun `release ids map to the version the device reports`() {
        assertEquals("2.8.3.771efca", FirmwareRelease(id = "v2.8.3.771efca").reportedVersion())
        assertEquals(null, FirmwareRelease(id = "1").reportedVersion())
        assertEquals(null, FirmwareRelease(id = "v2.7.17").reportedVersion())
    }

    @Test
    fun `cancelling a recovery re-flash during its download keeps the recovery record`() = runTest {
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        val parked = CompletableDeferred<Unit>()
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            updateState(FirmwareUpdateState.Downloading(ProgressState(UiText.DynamicString("downloading"))))
            parked.await()
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.startUpdate()
        runCurrent()
        viewModel.cancelUpdate()
        advanceUntilIdle()

        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a screen opened while a stopped flash still holds the radio waits for it before offering anything`() =
        runTest {
            // Stop leaves the screen, so the next one can open while the old run is still resetting the bootloader.
            val oldRun = radioOperationLock.acquire(RadioOperation.FirmwareUpdate)
            viewModel = createViewModel()
            advanceUntilIdle()
            assertIs<FirmwareUpdateState.Processing>(viewModel.state.value)

            radioOperationLock.release(oldRun)
            advanceUntilIdle()
            assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        }

    @Test
    fun `cancelling a download that persisted no record leaves another device's record alone`() = runTest {
        advanceUntilIdle() // the default node has a non-BLE address, so it persists no recovery record
        val parked = CompletableDeferred<Unit>()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Downloading(ProgressState(UiText.DynamicString("downloading"))))
            parked.await()
            null
        }

        viewModel.startUpdate()
        runCurrent()
        viewModel.cancelUpdate()
        advanceUntilIdle()

        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `cancelling after the device entered its bootloader keeps the recovery record`() = runTest {
        advanceUntilIdle()
        val parked = CompletableDeferred<Unit>()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Updating(ProgressState(UiText.DynamicString("flashing"))))
            parked.await()
            null
        }

        viewModel.startUpdate()
        runCurrent()
        viewModel.cancelUpdate()
        advanceUntilIdle()

        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a recovery re-flash with an unreadable package keeps the USB recovery guidance and the record`() = runTest {
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            updateState(FirmwareImageException("manifest.json not found").toErrorState())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.startUpdate()
        advanceUntilIdle()

        assertEquals(
            UiText.Resource(Res.string.firmware_recovery_ble_usb),
            (viewModel.state.value as FirmwareUpdateState.Error).error,
        )
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a failed run that persisted no record leaves another device's record alone`() = runTest {
        advanceUntilIdle() // the default node has a non-BLE address, so it persists no recovery record
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Error(UiText.DynamicString("offline"), nothingWritten = true))
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a maintenance run on another device does not inherit an earlier run's record`() = runTest {
        // A BLE run persists a record and fails after writing, so the record stays and the run still owns it.
        useRecoverableBleNode()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Error(UiText.DynamicString("link lost"), nothingWritten = false))
            null
        }
        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)

        // A USB bootloader upgrade on another device parks in its download, then the user cancels.
        val usbHardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52840",
                platformioTarget = "rak4631",
                softDeviceVariant = SoftDeviceVariant.S140_6_1_1,
            )
        deviceHardwareRepository.defaultResult = Result.success(usbHardware)
        maintenanceUf2Repository.snapshot =
            MaintenanceUf2Manifest(otafixReleaseTag = "2.6.0", otafixSupportedTargets = listOf("rak4631"))
        usbManager.supportsUf2Maintenance = true
        radioPrefs.devAddr.value = "s/dev/ttyUSB0"
        val parked = CompletableDeferred<FirmwareArtifact?>()
        firmwareRetriever.usbFirmwareHandler = { parked.await() }
        viewModel.checkForUpdates()
        advanceUntilIdle()

        viewModel.startBootloaderUpgrade()
        runCurrent()
        assertIs<FirmwareUpdateState.Downloading>(viewModel.state.value)
        viewModel.cancelUpdate()
        advanceUntilIdle()

        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `startUpdate without wipe never factory-resets`() = runTest {
        advanceUntilIdle()

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }
        radioController.setConnectionState(ConnectionState.Connected)

        viewModel.startUpdate()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertFalse(state.deviceWasWiped)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "default update path must not wipe")
        // The USB permission preflight is serial-only; a BLE verify must not touch the USB stack.
        assertTrue(usbManager.ensureSerialPermissionCalls.isEmpty())
    }

    @Test
    fun `cancelUpdate goes back to Ready`() = runTest {
        advanceUntilIdle()
        viewModel.cancelUpdate()
        advanceUntilIdle()

        assertTrue(viewModel.state.value is FirmwareUpdateState.Ready)
    }

    @Test
    fun `dismissBootloaderWarningForCurrentDevice updates state`() = runTest {
        val hardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52",
                platformioTarget = "tbeam",
                requiresBootloaderUpgradeForOta = true,
            )
        deviceHardwareRepository.defaultResult = Result.success(hardware)

        // isBle() checks devAddr.value?.startsWith("x"), so use BLE-prefixed address
        radioPrefs.devAddr.value = "x1234abcd"

        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )

        bootloaderWarningDataSource.dismissed = false

        viewModel = createViewModel()
        advanceUntilIdle()

        val readyState = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(readyState)
        assertTrue(readyState.showBootloaderWarning, "Bootloader warning should be shown for nrf52 over BLE")

        viewModel.dismissBootloaderWarningForCurrentDevice()
        advanceUntilIdle()

        val dismissedState = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(dismissedState)
        assertFalse(dismissedState.showBootloaderWarning, "Bootloader warning should be dismissed")
    }

    @Test
    fun `bootloader warning hidden when the device reports the latest bootloader`() = runTest {
        val hardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52",
                platformioTarget = "tbeam",
                requiresBootloaderUpgradeForOta = true,
            )
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "x1234abcd"
        maintenanceUf2Repository.snapshot = MaintenanceUf2Manifest(otafixReleaseTag = "2.6.0")
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.3", pioEnv = "tbeam"),
        )
        nodeRepository.setOurNode(
            Node(num = 123, metadata = DeviceMetadata.Builder().bootloader_version(0x020600).build()),
        )
        bootloaderWarningDataSource.dismissed = false

        viewModel = createViewModel()
        advanceUntilIdle()

        val readyState = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(readyState)
        assertFalse(readyState.showBootloaderWarning)
    }

    @Test
    fun `bootloader warning not shown for non-BLE connections`() = runTest {
        val hardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52",
                platformioTarget = "tbeam",
                requiresBootloaderUpgradeForOta = true,
            )
        deviceHardwareRepository.defaultResult = Result.success(hardware)

        // TCP prefix: isBle() returns false
        radioPrefs.devAddr.value = "t192.168.1.1"

        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )

        bootloaderWarningDataSource.dismissed = false

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertFalse(state.showBootloaderWarning, "Bootloader warning should not show over TCP")
    }

    @Test
    fun `checkForUpdates sets error when address is null`() = runTest {
        radioPrefs.devAddr.value = null

        viewModel = createViewModel()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
    }

    @Test
    fun `checkForUpdates sets error when myNodeInfo is null`() = runTest {
        nodeRepository.setMyNodeInfo(null)
        nodeRepository.setOurNode(null)

        viewModel = createViewModel()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
    }

    @Test
    fun `checkForUpdates sets error when hardware lookup fails`() = runTest {
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        assertEquals("1.0.0", viewModel.selectedRelease.value?.title)
        assertIs<DeviceHardware>(viewModel.deviceHardware.value)
        assertEquals("0.9.0", viewModel.currentFirmwareVersion.value)

        firmwareReleaseRepository.stableReleaseFailure = IllegalStateException("cache read failed")
        deviceHardwareRepository.defaultResult = Result.failure(IllegalStateException("Unknown hardware"))

        viewModel.checkForUpdates()
        advanceUntilIdle()

        assertEquals(null, viewModel.selectedRelease.value)
        assertEquals(null, viewModel.deviceHardware.value)
        assertEquals(null, viewModel.currentFirmwareVersion.value)
        val errorState = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        val error = assertIs<UiText.Resource>(errorState.error)
        assertEquals(Res.string.firmware_update_unknown_hardware, error.res)
    }

    @Test
    fun `update method is Unknown for a BLE address on hardware without Bluetooth`() = runTest {
        radioPrefs.devAddr.value = "x1234abcd"
        bluetoothRepository.isSupported = false

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Unknown>(state.updateMethod)
    }

    @Test
    fun `update method is Wifi for TCP-prefixed address`() = runTest {
        val hardware = DeviceHardware(hwModel = 1, architecture = "esp32", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "t192.168.1.1"

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Wifi>(state.updateMethod)
    }

    @Test
    fun `update method is Usb for serial-prefixed nrf52 address`() = runTest {
        val hardware = DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "s/dev/ttyUSB0"

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Usb>(state.updateMethod)
    }

    @Test
    fun `bootloader metadata that arrives after the check withdraws the usb upgrade`() = runTest {
        val hardware =
            DeviceHardware(
                hwModel = 1,
                architecture = "nrf52840",
                platformioTarget = "rak4631",
                softDeviceVariant = SoftDeviceVariant.S140_6_1_1,
            )
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        maintenanceUf2Repository.snapshot =
            MaintenanceUf2Manifest(otafixReleaseTag = "2.6.0", otafixSupportedTargets = listOf("rak4631"))
        usbManager.supportsUf2Maintenance = true
        radioPrefs.devAddr.value = "s/dev/ttyUSB0"

        viewModel = createViewModel()
        advanceUntilIdle()

        val before = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(before)
        assertNull(before.bootloader)
        assertTrue(before.maintenance.showBootloaderUpgrade)

        val node = nodeRepository.ourNodeInfo.value!!
        val metadata = DeviceMetadata.Builder().also { it.bootloader_version = (2 shl 16) or (6 shl 8) }.build()
        nodeRepository.setOurNode(node.copy(metadata = metadata))
        advanceUntilIdle()

        val after = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(after)
        assertEquals(InstalledBootloader.Known(KotlinVersion(2, 6, 0)), after.bootloader?.installed)
        assertFalse(after.maintenance.showBootloaderUpgrade)
    }

    @Test
    fun `an ESP32 paired with No PIN still updates over BLE`() = runTest {
        radioPrefs.devAddr.value = "x1234abcd"
        pairing(Config.BluetoothConfig.PairingMode.NO_PIN)
        viewModel = createViewModel()
        advanceUntilIdle()

        assertFalse(assertIs<FirmwareUpdateState.Ready>(viewModel.state.value).blePairingNeedsPin)
    }

    @Test
    fun `update method is Unknown for serial ESP32`() = runTest {
        // ESP32 over serial is not supported — should yield Unknown
        val hardware = DeviceHardware(hwModel = 1, architecture = "esp32", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "s/dev/ttyUSB0"

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Unknown>(state.updateMethod)
    }

    @Test
    fun `update method is Unknown for TCP nrf52`() = runTest {
        // WiFi OTA is ESP32-only — nRF52 over TCP has no update path, so the method must be Unknown (the screen then
        // shows an unsupported message instead of an Update button that would only throw on press).
        val hardware = DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam")
        deviceHardwareRepository.defaultResult = Result.success(hardware)
        radioPrefs.devAddr.value = "t192.168.1.1"

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Unknown>(state.updateMethod)
    }

    @Test
    fun `setReleaseType LOCAL produces null release in Ready`() = runTest {
        advanceUntilIdle()

        viewModel.setReleaseType(FirmwareReleaseType.LOCAL)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertEquals(null, state.release)
    }

    @Test
    fun `checkForUpdates enters recovery mode when disconnected with a saved record`() = runTest {
        // Disconnected (no live device) but a stranded-bootloader record exists → recovery Ready, not "no device".
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertTrue(state.isRecovery, "Expected recovery Ready but was $state")
        assertEquals("1234abcd", state.address) // fullAddress.drop(1)
        assertIs<FirmwareUpdateMethod.Ble>(state.updateMethod)
    }

    @Test
    fun `a recovery re-flash that wrote nothing keeps the record for the still stranded device`() = runTest {
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            updateState(FirmwareUpdateState.Error(UiText.DynamicString("offline"), nothingWritten = true))
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
        assertNull(radioController.lastSetDeviceAddress, "a stranded device is not rebound")
    }

    @Test
    fun `recovery is not offered on hardware without Bluetooth`() = runTest {
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        bluetoothRepository.isSupported = false

        viewModel = createViewModel()
        advanceUntilIdle()

        val errorState = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        val error = assertIs<UiText.Resource>(errorState.error)
        assertEquals(Res.string.firmware_update_no_device, error.res)
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `nightly recovery record resumes on the nightly channel`() = runTest {
        radioPrefs.devAddr.value = null
        firmwareReleaseRepository.setNightlyRelease(
            FirmwareRelease(id = "v2.8.0.f52e2ea", title = "2.8.0 nightly", zipUrl = ""),
        )
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "NIGHTLY",
                deviceName = "My Node",
            )

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertTrue(state.isRecovery, "Expected recovery Ready but was $state")
        assertEquals(FirmwareReleaseType.NIGHTLY, viewModel.selectedReleaseType.value)
    }

    @Test
    fun `recovery hardware lookup failure clears stale device metadata`() = runTest {
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        assertEquals("1.0.0", viewModel.selectedRelease.value?.title)
        assertIs<DeviceHardware>(viewModel.deviceHardware.value)
        assertEquals("0.9.0", viewModel.currentFirmwareVersion.value)

        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = "x1234abcd",
                hwModel = 999,
                pioEnv = "unknown",
                releaseType = "STABLE",
                deviceName = "Stale Node",
            )
        deviceHardwareRepository.defaultResult = Result.failure(IllegalStateException("Unknown hardware"))

        viewModel.checkForUpdates()
        advanceUntilIdle()

        assertEquals(null, viewModel.selectedRelease.value)
        assertEquals(null, viewModel.deviceHardware.value)
        assertEquals(null, viewModel.currentFirmwareVersion.value)
        val errorState = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        val error = assertIs<UiText.Resource>(errorState.error)
        assertEquals(Res.string.firmware_update_unknown_hardware, error.res)
    }

    @Test
    fun `BLE post-update reconnect requests GATT cache invalidation`() = runTest {
        advanceUntilIdle()

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertTrue(
            radioController.gattCacheInvalidationRequested,
            "BLE post-update reconnect should request GATT cache invalidation",
        )
        assertEquals(
            radioController.lastSetDeviceAddress,
            radioController.gattCacheInvalidationRequestedFor,
            "the request arms the explicit target address the reconnect re-selects",
        )
    }

    @Test
    fun `TCP post-update reconnect does not request GATT cache invalidation`() = runTest {
        advanceUntilIdle()

        radioPrefs.devAddr.value = "t192.168.1.100"

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertFalse(
            radioController.gattCacheInvalidationRequested,
            "TCP post-update reconnect should not request GATT cache invalidation",
        )
    }

    @Test
    fun `BLE-prefixed post-update reconnect requests GATT cache invalidation`() = runTest {
        advanceUntilIdle()

        radioPrefs.devAddr.value = "xAA:BB:CC:DD:EE:FF"

        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertTrue(
            radioController.gattCacheInvalidationRequested,
            "BLE-prefixed (x) post-update reconnect should request GATT cache invalidation",
        )
    }
}
