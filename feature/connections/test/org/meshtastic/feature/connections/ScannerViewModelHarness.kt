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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.meshtastic.core.common.state.LaunchOptions
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.testing.ble.FakeBleDevice
import org.meshtastic.core.testing.ble.FakeBluetoothRepository
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.feature.connections.domain.usecase.UsbScanner
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.DiscoveredDevices
import org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase

/**
 * Reusable construction harness for [ScannerViewModel] (and its platform subclasses).
 *
 * Bundles the ~10 collaborators the ViewModel needs as in-repo fakes, plus the common init-time state, so a test only
 * writes the bits it actually asserts on. Lives in `commonTest` so both the platform-neutral test and the
 * `androidHostTest` subclass tests can reuse it (the KMP default hierarchy makes `androidHostTest` depend on
 * `commonTest`).
 *
 * Usage: construct the harness, `Dispatchers.setMain(harness.testDispatcher)`, then [buildBase] (platform-neutral) or
 * build a platform subclass from the exposed collaborators (see `AndroidScannerViewModelBondingTest`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScannerViewModelHarness(val testDispatcher: TestDispatcher = UnconfinedTestDispatcher()) {

    val serviceRepository = FakeServiceRepository()
    val radioController = FakeRadioController()
    val bluetoothRepository = FakeBluetoothRepository()
    val uiPrefs = FakeUiPrefs()
    val launchOptions = LaunchOptions()

    val radioInterfaceService = FakeRadioInterfaceService()
    val radioPrefs = FakeRadioPrefs()
    val recentAddressesDataSource = RecordingRecentAddressesSource()
    val firmwareRecoveryDataSource = RecordingPendingFirmwareRecoverySource()
    val bleScanner = RecordingBleScanner()

    /** Drives the base device list (bonded BLE / USB / TCP) for tests that exercise the discovery flows. */
    val baseDevicesFlow = MutableStateFlow(DiscoveredDevices())

    /** NSD-resolved services, gated by the network-scan flag in the ViewModel. */
    val resolvedServicesFlow = MutableStateFlow<List<DiscoveredService>>(emptyList())

    val networkRepository: NetworkRepository =
        object : NetworkRepository {
            override val networkAvailable = MutableStateFlow(true)
            override val resolvedList = resolvedServicesFlow
        }

    /** Demo Mode gate, backing `radioInterfaceService.mockTransportEnabled`. Flip it to assert the reactive path. */
    val mockTransportEnabled
        get() = radioInterfaceService.mockTransportEnabled

    val dispatchers = CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher)

    /**
     * The `(showMock, showReplay)` pairs the ViewModel has asked for, in call order. Without this the fake would return
     * the same devices for every visibility combination, so a test could pass while the ViewModel requested the wrong
     * one — assert against this to prove the production path actually forwarded the intended flags.
     *
     * The order matters as much as the contents: the Demo Mode gate is observed rather than sampled, so a mid-session
     * unlock has to show up here as a fresh request.
     */
    val discoveryRequests = mutableListOf<Pair<Boolean, Boolean>>()

    /**
     * A fake [GetDiscoveredDevicesUseCase] that mirrors the real behavior: it combines [baseDevicesFlow] with the
     * provided resolved list so tests can verify NSD gating, and records each request in [discoveryRequests].
     */
    val getDiscoveredDevicesUseCase =
        object : GetDiscoveredDevicesUseCase {
            override fun invoke(
                showMock: Boolean,
                showReplay: Boolean,
                resolvedList: Flow<List<DiscoveredService>>,
            ): Flow<DiscoveredDevices> {
                discoveryRequests += showMock to showReplay
                return combine(baseDevicesFlow, resolvedList) { base, resolved ->
                    val tcpDevices = resolved.map {
                        DeviceListEntry.Tcp(name = it.name, fullAddress = "t${it.hostAddress}")
                    }
                    base.copy(discoveredTcpDevices = tcpDevices)
                }
            }
        }

    init {
        // Unlike the fake's default, Demo Mode starts off, as the stub it replaces had it.
        radioInterfaceService.mockTransportEnabled.value = false
    }

    /**
     * Build the platform-neutral [ScannerViewModel]. Call only after `Dispatchers.setMain(testDispatcher)` because the
     * ViewModel's `init` launches work on `viewModelScope` (Main).
     */
    fun buildBase(
        bluetoothSupported: Boolean = true,
        usbSupported: Boolean = true,
        networkSupported: Boolean = true,
        networkScanSupported: Boolean = true,
        usbScanner: UsbScanner? = null,
    ): ScannerViewModel = ScannerViewModel(
        serviceRepository = serviceRepository,
        radioController = radioController,
        radioInterfaceService = radioInterfaceService,
        radioPrefs = radioPrefs,
        recentAddressesDataSource = recentAddressesDataSource,
        getDiscoveredDevicesUseCase = getDiscoveredDevicesUseCase,
        networkRepository = networkRepository,
        dispatchers = dispatchers,
        uiPrefs = uiPrefs,
        firmwareRecoveryDataSource = firmwareRecoveryDataSource,
        launchOptions = launchOptions,
        bleScanner = bleScanner,
        bluetoothSupportedProvider = { bluetoothSupported },
        usbSupportedProvider = { usbSupported },
        networkSupported = networkSupported,
        networkScanSupported = networkScanSupported,
        usbScanner = usbScanner,
    )

    /**
     * Ends [viewModel]'s lifetime. Call from `@AfterTest` **before** `Dispatchers.resetMain()`.
     *
     * `viewModelScope` is never cleared for a hand-built ViewModel, so without this its coroutines outlive the test.
     * One suspended on a real-dispatcher result (compose-resources resolves on an internal `Dispatchers.Default` scope)
     * then resumes onto a `Dispatchers.Main` that `resetMain()` has already unset, which throws. Nothing handles it, so
     * it lands as `UncaughtExceptionsBeforeTest` on whichever test starts next.
     */
    fun clearViewModel(viewModel: ViewModel) {
        viewModel.viewModelScope.cancel()
    }

    companion object {
        /** A scanned-but-unbonded BLE entry — the input that routes through `requestBonding`. */
        fun unbondedBleEntry(address: String, name: String = "Node"): DeviceListEntry.Ble =
            DeviceListEntry.Ble(device = FakeBleDevice(address = address, name = name), bonded = false)
    }
}
