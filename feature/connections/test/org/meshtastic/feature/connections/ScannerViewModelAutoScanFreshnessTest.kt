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

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DeviceType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Main never advances here, so the UI's collected copy of the selected address lags the service by design. The
 * auto-scan guards must still see the service's address the moment it changes.
 */
class ScannerViewModelAutoScanFreshnessTest {
    private lateinit var harness: ScannerViewModelHarness
    private lateinit var viewModel: ScannerViewModel

    @BeforeTest
    fun setUp() {
        harness = ScannerViewModelHarness(StandardTestDispatcher())
        Dispatchers.setMain(harness.testDispatcher)
        viewModel = harness.buildBase()
    }

    @AfterTest
    fun tearDown() {
        harness.clearViewModel(viewModel)
        Dispatchers.resetMain()
    }

    @Test
    fun `startBleAutoScan skips a device selected an instant ago`() = runTest {
        harness.radioInterfaceService.setDeviceAddress("x01:02:03:04:05:06")

        viewModel.startBleAutoScan()

        assertEquals(false, viewModel.isBleScanning.value)
    }

    @Test
    fun `startBleAutoScan scans right after the device is deselected`() = runTest {
        harness.radioInterfaceService.setDeviceAddress("x01:02:03:04:05:06")
        harness.testDispatcher.scheduler.advanceUntilIdle()
        harness.radioInterfaceService.setDeviceAddress(null)

        viewModel.startBleAutoScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startNetworkAutoScan skips a device selected an instant ago`() = runTest {
        viewModel.selectTransport(DeviceType.TCP)
        harness.testDispatcher.scheduler.advanceUntilIdle()
        harness.radioInterfaceService.setDeviceAddress("t192.168.1.5")

        viewModel.startNetworkAutoScan()

        assertEquals(false, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `startNetworkAutoScan scans right after the device is deselected`() = runTest {
        viewModel.selectTransport(DeviceType.TCP)
        harness.radioInterfaceService.setDeviceAddress("t192.168.1.5")
        harness.testDispatcher.scheduler.advanceUntilIdle()
        harness.radioInterfaceService.setDeviceAddress(null)

        viewModel.startNetworkAutoScan()

        assertEquals(true, viewModel.isNetworkScanning.value)
    }
}
