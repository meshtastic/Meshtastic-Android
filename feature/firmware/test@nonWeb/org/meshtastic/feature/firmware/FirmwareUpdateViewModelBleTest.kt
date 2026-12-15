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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.proto.Config
import org.meshtastic.sdk.firmwareupdate.FirmwareImageException
import org.meshtastic.sdk.firmwareupdate.UpdateEvent
import org.meshtastic.sdk.firmwareupdate.UpdateFailure
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** BLE update paths of [FirmwareUpdateViewModel], which the browser gates off. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirmwareUpdateViewModelBleTest : FirmwareUpdateViewModelTestFixture() {

    @Test
    fun `startUpdate reports a firmware_update_start action with the release version`() = runTest {
        // isBle() checks devAddr.value?.startsWith("x"), so use a BLE-prefixed address
        radioPrefs.devAddr.value = "x1234abcd"
        viewModel = createViewModel()
        advanceUntilIdle()

        val currentState = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(currentState)
        assertIs<FirmwareUpdateMethod.Ble>(currentState.updateMethod)

        viewModel.startUpdate()
        advanceUntilIdle()

        assertContains(
            analytics.actions,
            "firmware_update_start" to
                mapOf(
                    "update_method" to "ble",
                    "is_recovery" to false,
                    "release_version" to "1",
                    "wipe_device" to false,
                ),
        )
    }

    @Test
    fun `a BLE update the radio confirms is reported as a device success`() = runTest {
        radioPrefs.devAddr.value = "x1234abcd"
        val recorded = FakePlatformAnalytics()
        viewModel = createViewModel(recorded)
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Success())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertEquals(
            listOf("flash_start", "flash_success"),
            recorded.named("flash_start", "flash_success", "flash_error"),
        )
        assertEquals("esp32-ble", recorded.action("flash_success")["method"])
        assertEquals("device", recorded.action("flash_success")["outcome_source"])
    }

    @Test
    fun `cancelling a running update is reported as user_cancelled`() = runTest {
        radioPrefs.devAddr.value = "x1234abcd"
        val recorded = FakePlatformAnalytics()
        viewModel = createViewModel(recorded)
        advanceUntilIdle()
        val parked = CompletableDeferred<Unit>()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Updating(ProgressState(progress = 0.5f)))
            parked.await()
            null
        }

        viewModel.startUpdate()
        runCurrent()
        viewModel.cancelUpdate()
        advanceUntilIdle()

        val error = recorded.action("flash_error")
        assertEquals("user_cancelled", error["error_kind"])
        assertEquals(50, error["flash_percent_done"])
        assertEquals(emptyList(), recorded.named("flash_success"))
    }

    @Test
    fun `a bootloader that is already current is reported as not needed`() = runTest {
        val analytics = FakePlatformAnalytics()
        viewModel = createViewModel(analytics)
        advanceUntilIdle()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(UpdateEvent.Failed(UpdateFailure.BootloaderAlreadyCurrent("2.6.2")).toErrorState())
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertEquals("not_needed", analytics.action("flash_error")["error_kind"])
    }

    @Test
    fun `an error that wrote nothing retires the recovery record`() = runTest {
        useRecoverableBleNode()
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Error(UiText.DynamicString("refused"), nothingWritten = true))
            null
        }

        viewModel.startUpdate()
        advanceUntilIdle()

        assertEquals(UiText.DynamicString("refused"), (viewModel.state.value as FirmwareUpdateState.Error).error)
        assertTrue(firmwareRecoveryDataSource.clearCount > 0)
    }

    @Test
    fun `cancelling during the download retires the recovery record`() = runTest {
        useRecoverableBleNode()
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

        assertTrue(firmwareRecoveryDataSource.clearCount > 0)
    }

    @Test
    fun `a cancelled run that unwinds late holds off a new run until it has stopped`() = runTest {
        useRecoverableBleNode()
        val releaseOld = CompletableDeferred<Unit>()
        val parkedNew = CompletableDeferred<Unit>()
        var runs = 0
        firmwareUpdateManager.startUpdateHandler = { _, _, _, updateState, _ ->
            updateState(FirmwareUpdateState.Downloading(ProgressState(UiText.DynamicString("downloading"))))
            if (runs++ == 0) {
                // The first run keeps unwinding after it is cancelled, as DFU transport cleanup can.
                withContext(NonCancellable) { releaseOld.await() }
                currentCoroutineContext().ensureActive()
            } else {
                parkedNew.await()
            }
            null
        }

        viewModel.startUpdate()
        runCurrent()
        viewModel.cancelUpdate()
        runCurrent()
        // The cancelled run may still be resetting the bootloader, so nothing new may start yet.
        viewModel.startUpdate()
        runCurrent()
        assertIs<FirmwareUpdateState.Processing>(viewModel.state.value)
        // Cancel is still on screen while stopping; pressing it again must not release the radio early.
        viewModel.cancelUpdate()
        runCurrent()
        assertIs<FirmwareUpdateState.Processing>(viewModel.state.value)

        releaseOld.complete(Unit)
        advanceUntilIdle()
        assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)

        viewModel.startUpdate()
        runCurrent()
        assertIs<FirmwareUpdateState.Downloading>(viewModel.state.value, "the replacement run keeps its state")
        assertEquals(2, runs, "the refused start never reached the manager")
        assertEquals(1, firmwareRecoveryDataSource.clearCount)
    }

    @Test
    fun `a Secure DFU refusal retires the recovery record`() = runTest {
        assertFailureRetiresRecord(
            UpdateEvent.Failed(UpdateFailure.Other("not a legacy bootloader"), nothingWritten = true).toErrorState(),
        )
    }

    @Test
    fun `an unreadable package retires the recovery record`() = runTest {
        assertFailureRetiresRecord(FirmwareImageException("manifest.json not found").toErrorState())
    }

    @Test
    fun `update method is BLE for BLE-prefixed address`() = runTest {
        radioPrefs.devAddr.value = "x1234abcd"

        viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.state.value
        assertIs<FirmwareUpdateState.Ready>(state)
        assertIs<FirmwareUpdateMethod.Ble>(state.updateMethod)
    }

    @Test
    fun `the BLE bootloader upgrade action hands the offered package to the manager`() = runTest {
        useRak4631WithBleBootloaderPackage()
        // The radio runs the alpha while the Stable chip is selected: the upgrade must put the alpha back.
        val stable = FirmwareRelease(id = "v2.8.6.a1b2c3d", releaseType = FirmwareReleaseType.STABLE)
        val alpha = FirmwareRelease(id = "v2.8.7.e4f5a6b", releaseType = FirmwareReleaseType.ALPHA)
        firmwareReleaseRepository.setStableRelease(stable)
        firmwareReleaseRepository.setAlphaRelease(alpha)
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.7.e4f5a6b", pioEnv = "rak4631"),
        )
        var requested: BootloaderDfuZip? = null
        var reinstalled: FirmwareRelease? = null
        firmwareUpdateManager.upgradeBootloaderOverBleHandler = { release, _, _, bootloader, _ ->
            reinstalled = release
            requested = bootloader
            null
        }
        viewModel = createViewModel()
        advanceUntilIdle()
        val offered = assertNotNull((viewModel.state.value as FirmwareUpdateState.Ready).bleBootloaderUpgrade)

        viewModel.startBleBootloaderUpgrade()
        advanceUntilIdle()

        assertEquals(offered.asset, requested, "state after start: ${viewModel.state.value}")
        assertEquals("wiscore_rak4631_board_bootloader-2.6.0_s140_6.1.1.zip", requested?.fileName)
        assertEquals(alpha, reinstalled)
        assertEquals(FirmwareReleaseType.ALPHA.name, firmwareRecoveryDataSource.setCalls.lastOrNull()?.releaseType)
    }

    @Test
    fun `an nRF52 paired with No PIN is offered no BLE update until PIN pairing is on`() = runTest {
        useRak4631WithBleBootloaderPackage()
        val stable = FirmwareRelease(id = "v2.8.6.a1b2c3d", releaseType = FirmwareReleaseType.STABLE)
        firmwareReleaseRepository.setStableRelease(stable)
        nodeRepository.setMyNodeInfo(
            TestDataFactory.createMyNodeInfo(myNodeNum = 123, firmwareVersion = "2.8.6.a1b2c3d", pioEnv = "rak4631"),
        )
        pairing(Config.BluetoothConfig.PairingMode.NO_PIN)
        viewModel = createViewModel()
        advanceUntilIdle()

        val blocked = assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        assertTrue(blocked.blePairingNeedsPin)
        assertNull(blocked.bleBootloaderUpgrade)
        viewModel.startUpdate()
        advanceUntilIdle()
        assertTrue(firmwareUpdateManager.startUpdateCalls.isEmpty())

        pairing(Config.BluetoothConfig.PairingMode.FIXED_PIN)
        advanceUntilIdle()

        val unblocked = assertIs<FirmwareUpdateState.Ready>(viewModel.state.value)
        assertFalse(unblocked.blePairingNeedsPin)
        assertNotNull(unblocked.bleBootloaderUpgrade)
    }
}
