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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.FirmwareUpdateProgress
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_recovery_ble_usb
import org.meshtastic.core.resources.firmware_update_battery_low
import org.meshtastic.core.resources.firmware_update_failed
import org.meshtastic.core.resources.firmware_update_no_device
import org.meshtastic.core.resources.firmware_update_stage_sending
import org.meshtastic.core.resources.firmware_update_unknown_hardware
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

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
        assertFalse(state.factoryResetNotApplied, "a sent reset is never reported as not applied")
        assertFalse(state.factoryResetUnconfirmed, "a sent reset is never reported as unconfirmed")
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
    fun `a radio back three minutes after a low-speed update is still verified`() = runTest {
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success(wasLowSpeedTransfer = true))
            null
        }
        viewModel.startUpdate()
        advanceTimeBy(3.minutes)
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertTrue(assertIs<FirmwareUpdateState.Success>(viewModel.state.value).verified)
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
    fun `a refused wipe restore retries to success as not applied without a factory reset`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(other)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(failed.restoreRefused)
        assertTrue(failed.factoryResetNotApplied, "the opted-in reset was not dispatched and must be reported")
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a refused restore never resets")

        radioController.setDeviceAddress(target)
        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(state.verified)
        assertFalse(state.deviceWasWiped)
        assertTrue(state.factoryResetNotApplied, "a retry success must not silently drop the opted-in reset")
        assertFalse(state.factoryResetUnconfirmed)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a retry never re-arms a destructive reset")
        assertTrue(radioController.factoryResetResolvedSessions.isEmpty())
    }

    @Test
    fun `a wipe opt-in verification timeout stays not applied across repeated retries`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()
        val first = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertFalse(first.restoreRefused)
        assertTrue(first.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())

        viewModel.retryVerification()
        advanceUntilIdle()
        val second = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertFalse(second.restoreRefused)
        assertTrue(second.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a retry never re-arms the reset")

        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()
        val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(state.verified)
        assertFalse(state.deviceWasWiped)
        assertTrue(state.factoryResetNotApplied)
        assertFalse(state.factoryResetUnconfirmed)
        assertTrue(radioController.factoryResetCalls.isEmpty())
    }

    @Test
    fun `a new wipe attempt after an unapplied reset clears the outcome and resets once`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()
        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(failed.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())

        viewModel.checkForUpdates()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(4.seconds)
        runCurrent()
        val wiped = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(wiped.verified)
        assertTrue(wiped.deviceWasWiped, "the new attempt's accepted dispatch is reported")
        assertFalse(wiped.factoryResetNotApplied, "the earlier attempt's outcome is cleared")
        assertFalse(wiped.factoryResetUnconfirmed)
        assertEquals(listOf(123), radioController.factoryResetCalls)

        viewModel.checkForUpdates()
        advanceUntilIdle()
        viewModel.startUpdate()
        runCurrent()
        advanceTimeBy(3.seconds)
        runCurrent()
        val plain = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(plain.verified)
        assertFalse(plain.deviceWasWiped)
        assertFalse(plain.factoryResetNotApplied, "a plain update after a wipe attempt starts clean")
        assertFalse(plain.factoryResetUnconfirmed)
        assertEquals(listOf(123), radioController.factoryResetCalls, "the plain update never dispatches a reset")
    }

    @Test
    fun `a superseded verification attempt cannot overwrite the newer check`() = runTest {
        val serialAddress = "s/dev/ttyUSB0"
        radioPrefs.devAddr.value = serialAddress
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        viewModel = createViewModel()
        advanceUntilIdle()
        val artifact = FirmwareArtifact(uri = CommonUri.parse("file:///tmp/firmware.uf2"), fileName = "firmware.uf2")
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.AwaitingFileSave(uf2Artifact = artifact, fileName = "firmware.uf2"))
            artifact
        }
        val states = mutableListOf<FirmwareUpdateState>()
        val collector =
            backgroundScope.launch(
                UnconfinedTestDispatcher(testScheduler),
                start = CoroutineStart.UNDISPATCHED,
            ) {
                viewModel.state.collect { states += it }
            }

        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.AwaitingFileSave>(viewModel.state.value)
        radioController.setDeviceAddress(serialAddress)
        radioController.setConnectionState(ConnectionState.Connected)
        usbManager.deviceDetachFlow = flowOf(Unit)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        firmwareRecoveryDataSource.clearGate = {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
        }
        viewModel.saveDfuFile(CommonUri.parse("file:///tmp/out.uf2"))
        runCurrent()
        advanceTimeBy(3.seconds)
        runCurrent()
        entered.await()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        viewModel.cancelUpdate()
        runCurrent()
        val statesAfterCancel = states.size
        release.complete(Unit)
        advanceUntilIdle()

        assertTrue(
            states.drop(statesAfterCancel).none { it is FirmwareUpdateState.Success },
            "the cancelled verification must not publish its success over the newer check",
        )
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        collector.cancel()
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
        assertFalse(state.factoryResetNotApplied, "an update without a wipe opt-in has no reset to report")
        assertFalse(state.factoryResetUnconfirmed, "an update without a wipe opt-in has no reset to report")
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

    @Test
    fun `cancelling during the post-flash restore still reselects and arms the original radio`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val restoring = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        radioController.beforeGattCacheInvalidation = {
            restoring.complete(Unit)
            release.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        assertTrue(restoring.isCompleted)
        assertNull(radioController.lastSetDeviceAddress, "the reselect waits for the GATT arm")

        viewModel.cancelUpdate()
        runCurrent()
        release.complete(Unit)
        advanceUntilIdle()

        assertEquals(target, radioController.gattCacheInvalidationRequestedFor)
        assertEquals(target, radioController.lastSetDeviceAddress, "cancelling restore still reselects the radio")
        assertEquals(1, radioController.firmwareRestoreCalls.size, "the gated restore was the real restore call")
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
    }

    @Test
    fun `cancelling the post-flash restore does not override a radio the user selected meanwhile`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val restoring = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val armed = mutableListOf<String>()
        radioController.beforeGattCacheInvalidation = { address ->
            armed += address
            restoring.complete(Unit)
            release.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioPrefs.devAddr.value = null
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()
        assertTrue(restoring.isCompleted)

        viewModel.cancelUpdate()
        runCurrent()
        val selecting = launch { radioController.setDeviceAddress(other) }
        runCurrent()
        radioPrefs.devAddr.value = other
        assertFalse(selecting.isCompleted, "the user selection waits for the restore switch")
        release.complete(Unit)
        advanceUntilIdle()
        selecting.join()

        assertEquals(listOf(target), armed, "the restore armed the refresh before the user selected another radio")
        assertNull(radioController.gattCacheInvalidationRequestedFor, "the later selection clears the pending refresh")
        assertEquals(other, radioController.lastSetDeviceAddress)
        assertEquals(other, radioController.selectedDeviceAddress)
        assertEquals(other, radioPrefs.devAddr.value)
    }

    @Test
    fun `post-flash restore leaves a radio the user selected before verification alone`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.setDeviceAddress(other)
            radioPrefs.devAddr.value = other
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertEquals(other, radioController.lastSetDeviceAddress, "a later user selection must not be overridden")
        assertFalse(radioController.gattCacheInvalidationRequested, "no refresh is armed for a moved selection")
    }

    @Test
    fun `a failed update that wrote nothing does not override a radio the user selected meanwhile`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.setDeviceAddress(other)
            radioPrefs.devAddr.value = other
            updateState(FirmwareUpdateState.Error(UiText.DynamicString("download failed"), nothingWritten = true))
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(
            other,
            radioController.lastSetDeviceAddress,
            "cleanup must not override the user's newer selection",
        )
    }

    @Test
    fun `post-flash restore follows the live selection when prefs still name the target`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            // The user moved the live transport to another radio while the async prefs mirror still shows target.
            radioController.setDeviceAddress(other)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertEquals(other, radioController.lastSetDeviceAddress, "live selection wins over stale prefs")
        assertFalse(radioController.gattCacheInvalidationRequested, "no refresh is armed for the newer live selection")
    }

    @Test
    fun `post-flash restore restores a live deselected radio despite stale prefs naming another`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            // The flash left the live transport deselected; the prefs mirror still carries an older selection.
            radioPrefs.devAddr.value = other
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()

        assertEquals(target, radioController.lastSetDeviceAddress)
        assertEquals(target, radioController.gattCacheInvalidationRequestedFor)
    }

    @Test
    fun `a radio with the same release selected during verification is not verified or wiped`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
        firmwareReleaseRepository.setStableRelease(release)
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        radioPrefs.devAddr.value = target
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )
        nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        // The user selects another radio running the same release while A is waiting to reconnect.
        radioController.setDeviceAddress(other)
        radioPrefs.devAddr.value = other
        radioController.setConnectionState(ConnectionState.Connected)
        nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 456, userId = "!4567"))
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 456, firmwareVersion = "2.8.3.771efca", pioEnv = "tbeam"),
        )
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "the other radio must not be factory reset")
        assertEquals(0, firmwareRecoveryDataSource.clearCount, "the target's recovery record stays intact")
    }

    @Test
    fun `a radio change during the verification settle delay aborts success and the wipe`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        radioController.setDeviceAddress(other)
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a factory reset in flight keeps the verified target while a newer selection waits`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val resetStarted = CompletableDeferred<Unit>()
        val releaseReset = CompletableDeferred<Unit>()
        radioController.beforeFactoryReset = {
            resetStarted.complete(Unit)
            releaseReset.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        assertTrue(resetStarted.isCompleted)
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        val selecting = launch { radioController.setDeviceAddress(other) }
        runCurrent()
        assertFalse(selecting.isCompleted, "switching radios waits for the target's reset")

        releaseReset.complete(Unit)
        advanceUntilIdle()
        selecting.join()

        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertEquals(listOf(target), radioController.factoryResetResolvedSessions.map { it?.address })
        assertEquals(other, radioController.selectedDeviceAddress)
    }

    @Test
    fun `a factory reset that is not applied closes the restart window it armed`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.writeResult = AdminResult.Unauthorized
        var windowAtDispatch = false
        radioController.beforeFactoryReset = { windowAtDispatch = nodeRestartTracker.restartExpected.value }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        // Drive verification to its end without running the window's own 90-second expiry; the settle
        // delay the verification waits on is 2 seconds, well inside the armed window's 90 seconds.
        advanceTimeBy(4.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertFalse(state.deviceWasWiped, "a reset that was not applied is never reported as a wipe")
        assertTrue(state.factoryResetNotApplied, "a refused reset is reported as not applied")
        assertFalse(state.factoryResetUnconfirmed, "a refused reset is not reported as unconfirmed")
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertTrue(
            windowAtDispatch,
            "the window is armed before the dispatch so the reboot's disconnect reads as a restart",
        )
        assertFalse(
            nodeRestartTracker.restartExpected.value,
            "a reset that was not applied reboots nothing, so a later disconnect still reads as one",
        )
    }

    @Test
    fun `a refused factory reset leaves an earlier settings restart expectation armed`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        // A settings action armed its own local reboot before the update flow ran, the way
        // RadioConfigViewModel arms any local save that reboots the node. The update arms a second,
        // independent window for its own opted-in reset.
        val settingsWindow = nodeRestartTracker.expectRestart()
        // Park the completion inside the recovery-record clear and replace the session at the same
        // address, so factoryResetOn refuses with NodeUnreachable without dispatching: the verified
        // session can no longer own the reset, the proven pre-dispatch refusal.
        val parkedInClear = CompletableDeferred<Unit>()
        val releaseClear = CompletableDeferred<Unit>()
        firmwareRecoveryDataSource.clearGate = {
            parkedInClear.complete(Unit)
            releaseClear.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        // Well inside both windows' 90 seconds; the verification settle delay is 2 seconds.
        advanceTimeBy(10.seconds)
        runCurrent()
        assertTrue(parkedInClear.isCompleted, "the completion is parked in the recovery clear")
        radioController.replaceSessionAtSameAddress()
        releaseClear.complete(Unit)
        advanceTimeBy(10.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(
            radioController.factoryResetCalls.isEmpty(),
            "the reset never dispatches on a session that cannot own it",
        )
        assertFalse(state.deviceWasWiped, "a refused reset is never reported as a wipe")
        assertTrue(
            nodeRestartTracker.restartExpected.value,
            "the refused firmware window closed, but the settings reboot's own window stays armed",
        )
        settingsWindow.cancel()
        assertFalse(
            nodeRestartTracker.restartExpected.value,
            "only the settings window's own cancellation settles the shared state",
        )
    }

    @Test
    fun `a dispatched factory reset keeps the restart window open over the reboot`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(4.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(state.deviceWasWiped, "Success must report the wipe it performed")
        assertFalse(state.factoryResetNotApplied, "a sent reset is never reported as not applied")
        assertFalse(state.factoryResetUnconfirmed, "a sent reset is never reported as unconfirmed")
        assertTrue(
            nodeRestartTracker.restartExpected.value,
            "the dispatched reset reboots the device, so its disconnect stays expected",
        )
    }

    @Test
    fun `the post-update factory reset never dispatches on a replacement session`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        // The gate parks the verification block inside the suspending recovery clear: the ownership check has
        // passed, the admin lookup has not run, and the world can move exactly as the service can move it.
        val parkedInClear = CompletableDeferred<Unit>()
        val releaseClear = CompletableDeferred<Unit>()
        firmwareRecoveryDataSource.clearGate = {
            parkedInClear.complete(Unit)
            releaseClear.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        assertTrue(parkedInClear.isCompleted, "the block is parked in the recovery clear")
        val verifiedSession = radioController.activeSession.value

        // Keep the live selection at the target: revoke the verified session and admit a replacement at the
        // same address, as the service can without the device-switch mutex.
        radioController.replaceSessionAtSameAddress()
        val replacementSession = radioController.activeSession.value

        releaseClear.complete(Unit)
        advanceUntilIdle()

        assertEquals(replacementSession, radioController.activeSession.value, "the replacement owns the radio")
        assertTrue(
            radioController.factoryResetCalls.isEmpty(),
            "a reset never dispatches on a session the update did not verify",
        )
        assertNotEquals(verifiedSession, replacementSession)
        assertTrue(radioController.factoryResetResolvedSessions.isEmpty())
        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertFalse(state.deviceWasWiped, "a reset that did not happen is never reported as a wipe")
        assertTrue(state.factoryResetNotApplied, "the requested reset was not applied on the replacement session")
        assertFalse(state.factoryResetUnconfirmed, "the replacement refusal is not reported as unconfirmed")
        assertFalse(
            nodeRestartTracker.restartExpected.value,
            "the proven refusal reboots nothing, so the window it armed closes again",
        )
    }

    @Test
    fun `an unconfirmed factory reset outcome keeps the reboot expected`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.writeResult = AdminResult.Timeout
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(4.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertFalse(state.deviceWasWiped, "an unconfirmed reset is never reported as a wipe")
        assertFalse(
            state.factoryResetNotApplied,
            "a timed-out dispatch may have reached the device, so it is not reported as not applied",
        )
        assertTrue(
            state.factoryResetUnconfirmed,
            "a timed-out dispatch is reported as unconfirmed",
        )
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertTrue(
            nodeRestartTracker.restartExpected.value,
            "a timed-out dispatch may have rebooted the device, so its restart stays expected",
        )
    }

    @Test
    fun `a post-update factory reset for a non-local node is refused without dispatch`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.localNodeNum = 456
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(4.seconds)
        runCurrent()

        val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertFalse(state.deviceWasWiped)
        assertTrue(state.factoryResetNotApplied)
        assertFalse(state.factoryResetUnconfirmed)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertTrue(radioController.factoryResetResolvedSessions.isEmpty())
        assertFalse(nodeRestartTracker.restartExpected.value)
    }

    @Test
    fun `a post-dispatch factory reset link loss keeps the reboot expected`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.factoryResetFailure = MeshtasticException.Transport("reset link dropped after write")
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(4.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertFalse(state.deviceWasWiped, "a post-dispatch link loss is never reported as a wipe")
        assertFalse(state.factoryResetNotApplied, "a post-dispatch link loss may have applied the reset")
        assertTrue(state.factoryResetUnconfirmed, "a post-dispatch link loss is reported as unconfirmed")
        assertEquals(listOf(123), radioController.factoryResetCalls, "the reset is never retried")
        assertTrue(
            nodeRestartTracker.restartExpected.value,
            "a post-dispatch link loss may be the reset rebooting, so its restart stays expected",
        )
    }

    @Test
    fun `verification waits for the target session's fresh node report and never resets using cached node data`() =
        runTest {
            val target = "xAA:BB:CC:DD:EE:FF"
            val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
            firmwareReleaseRepository.setStableRelease(release)
            deviceHardwareRepository.defaultResult =
                Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
            radioPrefs.devAddr.value = target
            nodeRepository.setMyNodeInfo(
                TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
            )
            nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
            viewModel = createViewModel()
            advanceUntilIdle()
            firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
                updateState(FirmwareUpdateState.Success())
                null
            }

            viewModel.startUpdate(wipeDevice = true)
            runCurrent()
            assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
            // Connect the target while the repository still holds another radio's matching firmware and node number.
            radioController.onActiveSessionAdmitted = null
            nodeRepository.onMyNodeInfoSet = null
            nodeRepository.setCachedMyNodeInfo(
                TestDataFactory.createMyNodeInfo(
                    myNodeNum = 456,
                    firmwareVersion = "2.8.3.771efca",
                    pioEnv = "tbeam",
                ),
            )
            nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 456, userId = "!4567abcd"))
            radioController.setConnectionState(ConnectionState.Connected)
            advanceTimeBy(3.seconds)
            runCurrent()
            val session = checkNotNull(radioController.activeSession.value)
            assertIs<FirmwareUpdateState.Verifying>(
                viewModel.state.value,
                "cached matching data from another radio must not verify the update",
            )
            assertTrue(radioController.factoryResetCalls.isEmpty(), "cached data must not dispatch a reset")

            // A report belonging to a different session is refused the same way.
            nodeManager.publishConnectionIdentity(
                sessionGeneration = session.generation + 1,
                address = session.address,
                nodeNum = 123,
                deviceId = "device",
                firmwareVersion = "2.8.3.771efca",
            )
            advanceTimeBy(1.seconds)
            runCurrent()
            assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
            assertTrue(radioController.factoryResetCalls.isEmpty())

            // The verified session's fresh report and node identity complete verification and reset that node.
            nodeRepository.setCachedMyNodeInfo(
                TestDataFactory.createMyNodeInfo(
                    myNodeNum = 123,
                    firmwareVersion = "2.8.3.771efca",
                    pioEnv = "tbeam",
                ),
            )
            nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
            nodeManager.publishConnectionIdentity(
                sessionGeneration = session.generation,
                address = session.address,
                nodeNum = 123,
                deviceId = "device",
                firmwareVersion = "2.8.3.771efca",
            )
            advanceUntilIdle()

            val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
            assertTrue(state.verified)
            assertTrue(state.deviceWasWiped)
            assertEquals(listOf(123), radioController.factoryResetCalls)
            assertEquals(listOf<RadioSessionContext?>(session), radioController.factoryResetResolvedSessions)
        }

    @Test
    fun `a mid-verification disconnect and reconnect on the same radio verifies the replacement session`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
        firmwareReleaseRepository.setStableRelease(release)
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        radioPrefs.devAddr.value = target
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )
        nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        val firstSession = checkNotNull(radioController.activeSession.value)
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "the old firmware is still reporting")

        radioController.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        val replacementSession = checkNotNull(radioController.activeSession.value)
        assertNotEquals(firstSession, replacementSession)
        assertIs<FirmwareUpdateState.Verifying>(
            viewModel.state.value,
            "a same-radio reconnect keeps verification waiting for the installed release",
        )

        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.3.771efca", pioEnv = "tbeam"),
        )
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(state.verified)
        assertTrue(state.deviceWasWiped)
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertEquals(listOf<RadioSessionContext?>(replacementSession), radioController.factoryResetResolvedSessions)
    }

    @Test
    fun `a disconnect and reconnect during the verification settle wait verifies the replacement session`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        val firstSession = checkNotNull(radioController.activeSession.value)
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        radioController.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        val replacementSession = checkNotNull(radioController.activeSession.value)
        assertNotEquals(firstSession, replacementSession)
        assertIs<FirmwareUpdateState.Verifying>(
            viewModel.state.value,
            "a same-radio reconnect restarts the settle wait inside the same timeout",
        )

        advanceTimeBy(3.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(state.deviceWasWiped)
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertEquals(listOf<RadioSessionContext?>(replacementSession), radioController.factoryResetResolvedSessions)
    }

    @Test
    fun `a same-radio session replacement without a disconnect during the settle wait verifies the replacement`() =
        runTest {
            val target = "xAA:BB:CC:DD:EE:FF"
            radioPrefs.devAddr.value = target
            viewModel = createViewModel()
            advanceUntilIdle()
            firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
                updateState(FirmwareUpdateState.Success())
                null
            }

            viewModel.startUpdate(wipeDevice = true)
            runCurrent()
            radioController.setConnectionState(ConnectionState.Connected)
            runCurrent()
            val firstSession = checkNotNull(radioController.activeSession.value)
            assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

            radioController.replaceSessionAtSameAddress()
            val replacementSession = checkNotNull(radioController.activeSession.value)
            runCurrent()
            assertNotEquals(firstSession, replacementSession)
            assertIs<FirmwareUpdateState.Verifying>(
                viewModel.state.value,
                "replacing the session without a disconnect keeps verification on the new session",
            )

            advanceTimeBy(3.seconds)
            runCurrent()

            val state = viewModel.state.value
            assertIs<FirmwareUpdateState.Success>(state)
            assertTrue(state.deviceWasWiped)
            assertEquals(listOf(123), radioController.factoryResetCalls)
            assertEquals(listOf<RadioSessionContext?>(replacementSession), radioController.factoryResetResolvedSessions)
        }

    @Test
    fun `same-radio reconnect churn does not extend the verification timeout`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
        firmwareReleaseRepository.setStableRelease(release)
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        radioPrefs.devAddr.value = target
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
        )
        nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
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
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        advanceTimeBy(60.seconds)
        radioController.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "the same-radio reconnect resumes verification")

        advanceTimeBy(30.seconds)
        radioController.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "a second reconnect resumes the same wait")

        advanceTimeBy(29.seconds)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "the original timeout has not expired yet")

        advanceTimeBy(2.seconds)
        runCurrent()
        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertFalse(failed.restoreRefused, "a genuine deadline expiry keeps the timeout message")
    }

    @Test
    fun `clearing the radio selection while waiting for the installed release fails promptly without wiping`() =
        runTest {
            val target = "xAA:BB:CC:DD:EE:FF"
            val deselected = "n"
            val release = FirmwareRelease(id = "v2.8.3.771efca", title = "2.8.3", zipUrl = "url", releaseNotes = "")
            firmwareReleaseRepository.setStableRelease(release)
            deviceHardwareRepository.defaultResult =
                Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
            radioPrefs.devAddr.value = target
            nodeRepository.setMyNodeInfo(
                TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "0.9.0", pioEnv = "tbeam"),
            )
            nodeRepository.setOurNode(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd"))
            viewModel = createViewModel()
            advanceUntilIdle()
            firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
                updateState(FirmwareUpdateState.Success())
                null
            }

            viewModel.startUpdate(wipeDevice = true)
            runCurrent()
            radioController.setConnectionState(ConnectionState.Connected)
            runCurrent()
            assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value, "the old firmware is still reporting")

            radioController.setDeviceAddress(deselected)
            radioPrefs.devAddr.value = deselected
            runCurrent()

            val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
            assertTrue(failed.restoreRefused, "a selection lost during verification shows the selection instruction")
            assertTrue(failed.factoryResetNotApplied, "the opted-in reset was never dispatched and is reported")
            assertTrue(radioController.factoryResetCalls.isEmpty(), "a deselected radio must not be factory reset")
            assertEquals(0, firmwareRecoveryDataSource.clearCount, "the target's recovery record stays intact")
        }

    @Test
    fun `a connected same-address reselect during verification keeps the session owned`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        // The user re-selects the radio they are already connected to: the transport reports a no-op and the live
        // session stays owned, so verification and the opted-in reset still run against it.
        radioController.setDeviceAddress(target)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(
            viewModel.state.value,
            "the no-op reselect does not end verification",
        )

        advanceTimeBy(3.seconds)
        runCurrent()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Success>(state)
        assertTrue(state.deviceWasWiped)
        assertEquals(listOf(123), radioController.factoryResetCalls)
    }

    @Test
    fun `cancelling verification while a same-radio reconnect is pending leaves verification cancelled`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Disconnected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(
            viewModel.state.value,
            "a dropped same-radio session keeps waiting for reconnect",
        )

        viewModel.cancelUpdate()
        runCurrent()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty())
    }

    @Test
    fun `a cancellation before the restore leaves a later deliberate reselection in place`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        // Parks the flashed update after the flash released and deselected the radio but before the restore can start.
        // RadioOperationLock.acquire records a lease without suspending, so it cannot serve as this gate; the handler's
        // own suspension is the only spot the test owns between the flash and the restore. Never released: only a
        // cancellation moves the job past it.
        val beforeRestore = CompletableDeferred<Unit>()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(other)
            radioController.setDeviceAddress("n")
            updateState(FirmwareUpdateState.Success())
            beforeRestore.await()
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        assertTrue(radioController.firmwareRestoreCalls.isEmpty(), "the update parks before the restore starts")

        viewModel.cancelUpdate()
        runCurrent()
        advanceUntilIdle()

        assertEquals("n", radioController.selectedDeviceAddress)
        assertTrue(
            radioController.firmwareRestoreCalls.isEmpty(),
            "a cancellation before the restore never attempts one, so it cannot reselect the radio",
        )
        assertFalse(radioController.gattCacheInvalidationRequested)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a cancelled update must not wipe")
        assertEquals(0, firmwareRecoveryDataSource.clearCount, "the flashed device's recovery record stays")
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
    }

    @Test
    fun `a cancellation before the restore leaves an explicit disconnect deselection in place`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val beforeRestore = CompletableDeferred<Unit>()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress("n")
            updateState(FirmwareUpdateState.Success())
            beforeRestore.await()
            null
        }

        viewModel.startUpdate()
        runCurrent()
        assertTrue(radioController.firmwareRestoreCalls.isEmpty(), "the update parks before the restore starts")

        viewModel.cancelUpdate()
        runCurrent()
        advanceUntilIdle()

        assertEquals("n", radioController.selectedDeviceAddress)
        assertTrue(radioController.firmwareRestoreCalls.isEmpty())
        assertFalse(radioController.gattCacheInvalidationRequested)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
    }

    @Test
    fun `a deliberate reselection after the flash refuses the wireless restore`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(other)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        val restore = radioController.firmwareRestoreCalls.single()
        assertEquals(target, restore.address, "the post-flash restore targeted the flashed radio")
        assertTrue(restore.refreshGattCache, "the wireless restore requested the Bluetooth refresh")
        assertEquals(other, radioController.selectedDeviceAddress, "the later selection stays in place")
        assertFalse(radioController.gattCacheInvalidationRequested, "no refresh is armed for the moved selection")
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a refused restore must not wipe")
        assertEquals(0, firmwareRecoveryDataSource.clearCount, "the flashed device's recovery record stays")
    }

    @Test
    fun `an explicit disconnect after the flash refuses the wireless restore`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress("n")
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        val restore = radioController.firmwareRestoreCalls.single()
        assertEquals(target, restore.address, "the post-flash restore targeted the flashed radio")
        assertEquals("n", radioController.selectedDeviceAddress, "the explicit disconnect deselection stays in place")
        assertFalse(radioController.gattCacheInvalidationRequested, "no refresh is armed after an explicit disconnect")
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a refused restore must not wipe")
        assertEquals(0, firmwareRecoveryDataSource.clearCount, "the flashed device's recovery record stays")
    }

    @Test
    fun `a wireless flash release restores its target when the user has not intervened`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()

        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        assertEquals(target, radioController.selectedDeviceAddress)
        assertTrue(radioController.gattCacheInvalidationRequested)
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(3.seconds)
        runCurrent()
        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
    }

    @Test
    fun `a recovery re-flash restores its target from the disconnected recovery state`() = runTest {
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
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.startUpdate()
        runCurrent()

        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        assertEquals("x1234abcd", radioController.selectedDeviceAddress)
        assertTrue(radioController.gattCacheInvalidationRequested)
    }

    @Test
    fun `a recovery re-flash reselects its target when the pre-recovery selection is untouched`() = runTest {
        val saved = "x1234abcd"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = saved,
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            // The SDK-owned release fires before the buttonless trigger, stale against the still-selected radio.
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        // Another radio the user chose earlier stays selected but disconnected while the recovery is offered.
        radioController.setDeviceAddress(other)

        viewModel.startUpdate()
        runCurrent()

        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        assertEquals(
            saved,
            radioController.selectedDeviceAddress,
            "the selection the recovery started under is replaced, as the merge base did",
        )
        assertTrue(radioController.gattCacheInvalidationRequested, "the recovered radio gets its GATT refresh armed")
    }

    @Test
    fun `a recovery re-flash still defers to a selection the user makes during the recovery`() = runTest {
        val saved = "x1234abcd"
        val before = "x11:22:33:44:55:66"
        val during = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = saved,
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(during)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.setDeviceAddress(before)

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertEquals(during, radioController.selectedDeviceAddress, "a selection made during the recovery stays")
        assertFalse(radioController.gattCacheInvalidationRequested, "no refresh is armed for the moved selection")
        assertEquals(0, firmwareRecoveryDataSource.clearCount, "the record stays so a deliberate retry can re-verify")
    }

    @Test
    fun `a restore refused by a selection made during the flash reports the radio needs selecting`() = runTest {
        val saved = "x1234abcd"
        val before = "x11:22:33:44:55:66"
        val during = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = saved,
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(during)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.setDeviceAddress(before)

        viewModel.startUpdate()
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(
            failed.restoreRefused,
            "a selection made during the flash is why verification was skipped, so the screen says the updated " +
                "radio must be selected to reconnect",
        )
        assertEquals(during, radioController.selectedDeviceAddress, "the mid-flash selection stays")
    }

    @Test
    fun `a verification timeout after a successful restore reports no selection disclosure`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertFalse(
            failed.restoreRefused,
            "the restore ran, so the plain reconnection timeout carries no select-to-reconnect disclosure",
        )
    }

    @Test
    fun `a restore refused with no radio selected still reports the neutral selection guidance`() = runTest {
        val saved = "x1234abcd"
        val before = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = saved,
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(NO_DEVICE_SELECTED)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.setDeviceAddress(before)

        viewModel.startUpdate()
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(
            failed.restoreRefused,
            "a refusal with nothing selected is still not a timeout: the neutral guidance names the updated " +
                "radio as the one to select, without claiming another radio is selected",
        )
    }

    @Test
    fun `a recovery re-flash defers when the pre-recovery selection is moved and put back`() = runTest {
        val saved = "x1234abcd"
        val before = "x11:22:33:44:55:66"
        val moved = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = null
        firmwareRecoveryDataSource.pending.value =
            PendingFirmwareRecovery(
                fullAddress = saved,
                hwModel = 1,
                pioEnv = "tbeam",
                releaseType = "STABLE",
                deviceName = "My Node",
            )
        firmwareUpdateManager.recoverDfuDeviceHandler = { _, _, _, updateState ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(moved)
            radioController.setDeviceAddress(before)
            updateState(FirmwareUpdateState.Success())
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        radioController.setDeviceAddress(before)

        viewModel.startUpdate()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertEquals(before, radioController.selectedDeviceAddress, "the reverted selection stays selected")
        assertFalse(radioController.gattCacheInvalidationRequested)
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a same-address replacement between settle and admission is re-verified and resets once`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        var replacementSession: RadioSessionContext? = null
        var replaced = false
        radioController.beforeAdmitRadioOwnership = {
            if (!replaced) {
                replaced = true
                radioController.replaceSessionAtSameAddress()
                replacementSession = radioController.activeSession.value
            }
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertTrue(replaced, "the session was replaced between settle and admission")
        assertIs<FirmwareUpdateState.Verifying>(
            viewModel.state.value,
            "the replacement session is re-verified before completion",
        )
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(state.deviceWasWiped)
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertEquals(listOf<RadioSessionContext?>(replacementSession), radioController.factoryResetResolvedSessions)
        assertEquals(1, firmwareRecoveryDataSource.clearCount, "cleanup and reset happen once")
    }

    @Test
    fun `a selection change between settle and admission fails verification without wiping`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        var changed = false
        radioController.beforeAdmitRadioOwnership = {
            if (!changed) {
                changed = true
                radioController.selectedDeviceAddress = other
            }
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        runCurrent()
        advanceTimeBy(2.seconds)
        runCurrent()
        advanceUntilIdle()

        assertTrue(changed)
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(0, firmwareRecoveryDataSource.clearCount)
        assertEquals(other, radioController.selectedDeviceAddress)
    }

    @Test
    fun `same-address churn between settle and admission ends at the original deadline without side effects`() =
        runTest {
            val target = "xAA:BB:CC:DD:EE:FF"
            radioPrefs.devAddr.value = target
            viewModel = createViewModel()
            advanceUntilIdle()
            radioController.beforeAdmitRadioOwnership = { radioController.replaceSessionAtSameAddress() }
            firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
                updateState(FirmwareUpdateState.Success())
                null
            }

            viewModel.startUpdate(wipeDevice = true)
            runCurrent()
            radioController.setConnectionState(ConnectionState.Connected)
            runCurrent()
            advanceTimeBy(119.seconds)
            runCurrent()
            assertIs<FirmwareUpdateState.Verifying>(
                viewModel.state.value,
                "admission retries share the original verification deadline",
            )
            assertTrue(radioController.factoryResetCalls.isEmpty())
            assertEquals(0, firmwareRecoveryDataSource.clearCount)

            advanceTimeBy(2.seconds)
            runCurrent()
            assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
            assertTrue(radioController.factoryResetCalls.isEmpty())
            assertEquals(0, firmwareRecoveryDataSource.clearCount)
        }

    @Test
    fun `a factory reset in flight is not cancelled by the verification deadline`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val resetStarted = CompletableDeferred<Unit>()
        val releaseReset = CompletableDeferred<Unit>()
        radioController.beforeFactoryReset = {
            resetStarted.complete(Unit)
            releaseReset.await()
        }
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertTrue(resetStarted.isCompleted)
        advanceTimeBy(120.seconds)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        releaseReset.complete(Unit)
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(state.deviceWasWiped)
        assertEquals(listOf(123), radioController.factoryResetCalls)
    }

    @Test
    fun `a granted USB serial permission reconnects explicitly once after a successful flash`() = runTest {
        val address = "s/dev/ttyUSB0"
        radioPrefs.devAddr.value = address
        radioController.selectedDeviceAddress = address
        usbManager.serialPermissionGranted = true
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()

        assertEquals(listOf(30_000L), usbManager.ensureSerialPermissionCalls)
        assertEquals(1, radioController.firmwareRestoreCalls.size)
        val restore = radioController.firmwareRestoreCalls.single()
        assertEquals(address, restore.address)
        assertFalse(restore.refreshGattCache)
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(3.seconds)
        runCurrent()
        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertEquals(1, radioController.firmwareRestoreCalls.size)
    }

    @Test
    fun `a denied USB serial permission relies on auto recovery without an explicit restore`() = runTest {
        val address = "s/dev/ttyUSB0"
        radioPrefs.devAddr.value = address
        radioController.selectedDeviceAddress = address
        usbManager.serialPermissionGranted = false
        deviceHardwareRepository.defaultResult =
            Result.success(DeviceHardware(hwModel = 1, architecture = "nrf52", platformioTarget = "tbeam"))
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()

        assertEquals(listOf(30_000L), usbManager.ensureSerialPermissionCalls)
        assertTrue(radioController.firmwareRestoreCalls.isEmpty())
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)
        // The platform auto-recovers the re-enumerated serial link without an explicit restore.
        radioController.selectedDeviceAddress = address
        radioController.setConnectionState(ConnectionState.Connected)
        advanceTimeBy(3.seconds)
        runCurrent()
        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(radioController.firmwareRestoreCalls.isEmpty())
    }

    @Test
    fun `an opted-in bootloader failure verifies without dispatching the reset or clearing nodes`() = runTest {
        advanceUntilIdle()
        val notUpgraded =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(notUpgraded)
            null
        }
        nodeRepository.setNodes(listOf(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")))

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        assertIs<FirmwareUpdateState.Verifying>(viewModel.state.value)

        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(notUpgraded.error, state.error)
        assertTrue(state.firmwareReinstalled)
        assertTrue(state.factoryResetNotApplied, "the opted-in reset was not applied on the failed update")
        assertTrue(radioController.factoryResetCalls.isEmpty(), "the bootloader failure never dispatches a reset")
        assertTrue(radioController.factoryResetResolvedSessions.isEmpty())
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size, "the node database is not cleared")
        assertTrue(firmwareRecoveryDataSource.clearCount > 0, "verification still retires the recovery record")
    }

    @Test
    fun `an opted-in bootloader failure keeps the reset unapplied across timeout and retry`() = runTest {
        advanceUntilIdle()
        val notUpgraded =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(notUpgraded)
            null
        }
        nodeRepository.setNodes(listOf(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")))

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(failed.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size)

        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(notUpgraded.error, state.error)
        assertTrue(state.firmwareReinstalled)
        assertTrue(state.factoryResetNotApplied, "the failed update still reports the reset as not applied")
        assertTrue(radioController.factoryResetCalls.isEmpty(), "a retry never dispatches the failed update's reset")
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size)
        assertTrue(firmwareRecoveryDataSource.clearCount > 0)
    }

    @Test
    fun `an opted-in bootloader failure keeps the reset unapplied across a refused restore and retry`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        val notUpgraded =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            radioController.setDeviceAddress(other)
            updateState(notUpgraded)
            null
        }
        nodeRepository.setNodes(listOf(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")))

        viewModel.startUpdate(wipeDevice = true)
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(failed.restoreRefused)
        assertTrue(failed.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size)

        radioController.setDeviceAddress(target)
        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()

        val state = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(notUpgraded.error, state.error)
        assertTrue(state.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size)
    }

    @Test
    fun `a fresh wipe opt-in after an unapplied bootloader failure resets once`() = runTest {
        advanceUntilIdle()
        var handler: FirmwareUpdateState =
            FirmwareUpdateState.Error(UiText.DynamicString("bootloader not upgraded"), firmwareReinstalled = true)
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(handler)
            null
        }
        nodeRepository.setNodes(listOf(TestDataFactory.createTestNode(num = 123, userId = "!1234abcd")))

        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        radioController.setConnectionState(ConnectionState.Connected)
        advanceUntilIdle()
        val failed = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertTrue(failed.factoryResetNotApplied)
        assertTrue(radioController.factoryResetCalls.isEmpty())
        assertEquals(1, nodeRepository.nodeDBbyNum.value.size)

        viewModel.checkForUpdates()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        handler = FirmwareUpdateState.Success()
        viewModel.startUpdate(wipeDevice = true)
        runCurrent()
        advanceTimeBy(4.seconds)
        runCurrent()

        val wiped = assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertTrue(wiped.deviceWasWiped)
        assertFalse(wiped.factoryResetNotApplied)
        assertFalse(wiped.factoryResetUnconfirmed)
        assertEquals(listOf(123), radioController.factoryResetCalls)
        assertTrue(nodeRepository.nodeDBbyNum.value.isEmpty(), "the successful wipe clears the local node database")
    }

    @Test
    fun `an authorization failure before the update reports the error and skips the flash`() = runTest {
        advanceUntilIdle()
        val controller =
            object : RadioController by radioController {
                override suspend fun beginFirmwareUpdate(address: String): FirmwareUpdateAuthorization =
                    error("authorization refused")
            }
        viewModel = createViewModel(controller = controller)
        advanceUntilIdle()
        var started = false
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            started = true
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertFalse(started)
        val error = assertIs<FirmwareUpdateState.Error>(viewModel.state.value)
        assertEquals(UiText.Resource(Res.string.firmware_update_failed), error.error)
        assertFalse(error.factoryResetNotApplied)
    }

    @Test
    fun `a cancellation while arming the update authorization lands ready without an error stop`() = runTest {
        advanceUntilIdle()
        val authorizationStarted = CompletableDeferred<Unit>()
        val controller =
            object : RadioController by radioController {
                override suspend fun beginFirmwareUpdate(address: String): FirmwareUpdateAuthorization {
                    authorizationStarted.complete(Unit)
                    throw CancellationException("arming cancelled")
                }
            }
        viewModel = createViewModel(controller = controller)
        advanceUntilIdle()
        var started = false
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            started = true
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        runCurrent()
        assertTrue(authorizationStarted.isCompleted)
        advanceUntilIdle()

        assertFalse(started)
        assertIs<FirmwareUpdateState.Ready>(
            viewModel.state.value,
            "the rethrow path resets the UI state and refreshes updates; a swallowed cancellation " +
                "would surface as an Error nothing clears",
        )
    }

    @Test
    fun `retry verification with no grant verifies a still-selected target after restore`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertEquals(target, radioController.selectedDeviceAddress)

        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()

        assertIs<FirmwareUpdateState.Success>(viewModel.state.value)
        assertEquals(target, radioController.selectedDeviceAddress)
        assertEquals(2, radioController.firmwareRestoreCalls.size)
        assertNull(radioController.firmwareRestoreCalls.last().authorization)
    }

    @Test
    fun `retry verification with no grant never switches away from a newer selection`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val other = "x11:22:33:44:55:66"
        radioPrefs.devAddr.value = target
        viewModel = createViewModel()
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            radioController.releaseForFirmwareUpdate(firmwareUpdateManager.lastAuthorization!!)
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)

        radioController.setDeviceAddress(other)
        radioController.setConnectionState(ConnectionState.Connected)
        viewModel.retryVerification()
        advanceUntilIdle()

        val failed = assertIs<FirmwareUpdateState.VerificationFailed>(viewModel.state.value)
        assertTrue(failed.restoreRefused)
        assertEquals(other, radioController.selectedDeviceAddress)
        assertNull(radioController.firmwareRestoreCalls.last().authorization)
        assertNull(radioController.gattCacheInvalidationRequestedFor)
    }
}
