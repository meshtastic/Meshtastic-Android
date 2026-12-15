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
package org.meshtastic.feature.connections

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanStartFailureReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ScannerViewModelStartupFailureTest : ScannerViewModelTestFixture() {

    @Test
    fun `scan startup failure clears scanning state disables auto-scan and surfaces error`() = runTest {
        warmScanFailureStrings()
        harness.uiPrefs.setBleAutoScan(true)
        bleScanner.defaultScan = failingScanFlow()

        viewModel.startBleScan()

        assertEquals(false, viewModel.isBleScanning.value)
        assertEquals(false, viewModel.bleAutoScan.value)
        assertEquals(
            "Bluetooth scan couldn't start. Try again, or toggle Bluetooth if the problem continues.",
            serviceRepository.errorMessage.value,
        )
    }

    @Test
    fun `scan quota failure honors retry-after cooldown`() = runTest {
        warmScanFailureStrings()
        var scanAttempts = 0
        bleScanner.defaultScan = flow {
            scanAttempts += 1
            throw BleScanStartException(
                reason = BleScanStartFailureReason.ScanningTooFrequently,
                cause = IllegalStateException("Android BLE scan-start quota exhausted"),
                retryAfter = 30.seconds + 1.milliseconds,
            )
        }

        viewModel.startBleScan()
        assertEquals(1, scanAttempts)
        assertEquals("Bluetooth scan limit reached. Try again in 31 seconds.", serviceRepository.errorMessage.value)

        harness.testDispatcher.scheduler.advanceTimeBy(BLE_SCAN_START_FAILURE_RETRY_COOLDOWN.inWholeMilliseconds + 1)
        viewModel.startBleScan()
        assertEquals(1, scanAttempts)

        harness.testDispatcher.scheduler.advanceTimeBy(15.seconds.inWholeMilliseconds + 1)
        viewModel.startBleScan()
        assertEquals(2, scanAttempts)
    }
}
