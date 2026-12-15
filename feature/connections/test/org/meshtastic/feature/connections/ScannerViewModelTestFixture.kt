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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanStartFailureReason
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.bluetooth_disabled
import org.meshtastic.core.resources.bluetooth_scan_location_services_disabled
import org.meshtastic.core.resources.bluetooth_scan_missing_permission
import org.meshtastic.core.resources.bluetooth_scan_start_failed
import org.meshtastic.core.resources.bluetooth_scan_too_frequent
import org.meshtastic.core.resources.getPluralStringSuspend
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.feature.connections.model.DiscoveredDevices
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
abstract class ScannerViewModelTestFixture {

    internal lateinit var harness: ScannerViewModelHarness
    internal lateinit var viewModel: ScannerViewModel

    // Convenience aliases so the existing test bodies read unchanged.
    internal val serviceRepository
        get() = harness.serviceRepository

    internal val radioController
        get() = harness.radioController

    internal val bleScanner
        get() = harness.bleScanner

    internal val baseDevicesFlow
        get() = harness.baseDevicesFlow

    internal val resolvedServicesFlow
        get() = harness.resolvedServicesFlow

    @BeforeTest
    fun setUp() {
        harness = ScannerViewModelHarness()
        Dispatchers.setMain(harness.testDispatcher)

        baseDevicesFlow.value = DiscoveredDevices()
        resolvedServicesFlow.value = emptyList()

        viewModel = harness.buildBase()
    }

    @AfterTest
    fun tearDown() {
        // Order matters: the ViewModel's coroutines must be gone before Main is unset.
        harness.clearViewModel(viewModel)
        Dispatchers.resetMain()
    }

    internal fun failingScanFlow() = flow<BleDevice> {
        throw BleScanStartException(
            reason = BleScanStartFailureReason.ApplicationRegistrationFailed,
            cause = IllegalStateException("Failed to start scan as app cannot be registered"),
        )
    }
}

/**
 * Loads the scan-failure strings into the compose-resources cache up front.
 *
 * The first read of a resource completes on an internal `Dispatchers.Default` scope, so an un-warmed lookup lands after
 * the caller has moved on. Warming keeps the error message observable synchronously, which these tests need because
 * they also assert on exact virtual-time retry cooldowns and so cannot wait in real time.
 *
 * Best-effort via [safeCatchingAll], mirroring the ViewModel: the androidHostTest stubs leave `Resources.getSystem()`
 * unmocked and skiko's initializer can raise an `Error` here, so resources never resolve and the untranslated fallback
 * — identical text, produced synchronously — is what the assertions match. Cancellation still propagates.
 */
internal suspend fun warmScanFailureStrings() {
    safeCatchingAll {
        getStringSuspend(Res.string.bluetooth_scan_start_failed)
        getStringSuspend(Res.string.bluetooth_scan_missing_permission)
        getStringSuspend(Res.string.bluetooth_disabled)
        getStringSuspend(Res.string.bluetooth_scan_location_services_disabled)
        getPluralStringSuspend(Res.plurals.bluetooth_scan_too_frequent, 1, 1L)
    }
}
