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

import app.cash.turbine.test
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleConnectionState
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanStartFailureReason
import org.meshtastic.core.ble.NordicDfu
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.testing.ble.FakeBleDevice
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.feature.connections.domain.usecase.UsbScanner
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.DiscoveredDevices
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ScannerViewModelTest : ScannerViewModelTestFixture() {

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    /**
     * Demo Mode's gate opens mid-session in a release build, when the user performs the hidden-features gesture in
     * Settings. Sampling it once in `init` (as this used to) meant the Connections list never noticed.
     */
    @Test
    fun `showMockTransport follows the transport gate after construction`() = runTest {
        viewModel.showMockTransport.test {
            assertEquals(false, awaitItem())

            harness.mockTransportEnabled.value = true
            assertEquals(true, awaitItem())

            harness.mockTransportEnabled.value = false
            assertEquals(false, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The gate has to reach the device list, not merely be observable on the ViewModel.
     *
     * Asserting on `showMockTransport` alone would pass even if the ViewModel stopped feeding the gate into the
     * device-list query, so this asserts on the requests the use case actually received: one per gate value, in order.
     * A gate sampled once at construction — which is what this branch fixes — records only its initial value here.
     */
    @Test
    fun `a mid-session unlock re-queries the device list`() = runTest {
        viewModel.usbDevicesForUi.test {
            awaitItem()
            testScheduler.runCurrent()
            assertEquals(
                listOf(false to false),
                harness.discoveryRequests,
                "a locked gate must still have queried the device list once",
            )

            // Each transition is checkpointed before the next one is provoked. Writing `true` and `false` back to
            // back would let the StateFlow conflate them, and the `true` request — the one this whole feature exists
            // to produce — could then never be observed, leaving the test green but vacuous. Waiting here fixes the
            // ordering through the test's own control flow rather than through dispatcher timing, which is not a
            // contract worth asserting on.
            harness.mockTransportEnabled.value = true
            testScheduler.runCurrent()
            assertEquals(
                listOf(false to false, true to false),
                harness.discoveryRequests,
                "unlocking Demo Mode mid-session must re-query the device list",
            )

            harness.mockTransportEnabled.value = false
            testScheduler.runCurrent()
            assertEquals(
                listOf(false to false, true to false, false to false),
                harness.discoveryRequests,
                "re-locking must re-query it again",
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `startBleScan updates isBleScanning`() = runTest {
        viewModel.isBleScanning.test {
            assertEquals(false, awaitItem())
            viewModel.startBleScan()
            assertEquals(true, awaitItem())

            viewModel.stopBleScan()
            assertEquals(false, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `scan startup failure cooldown prevents immediate retry and allows later manual retry`() = runTest {
        var scanAttempts = 0
        bleScanner.defaultScan = flow {
            scanAttempts += 1
            throw BleScanStartException(
                reason = BleScanStartFailureReason.ApplicationRegistrationFailed,
                cause = IllegalStateException("Failed to start scan as app cannot be registered"),
            )
        }

        viewModel.startBleScan()
        assertEquals(1, scanAttempts)
        assertEquals(false, viewModel.isBleScanning.value)

        viewModel.startBleScan()
        assertEquals(1, scanAttempts)

        harness.testDispatcher.scheduler.advanceTimeBy(BLE_SCAN_START_FAILURE_RETRY_COOLDOWN.inWholeMilliseconds + 1)
        viewModel.startBleScan()

        assertEquals(2, scanAttempts)
    }

    @Test
    fun `bluetooth-disabled failure allows an immediate retry once the user re-enables it`() = runTest {
        warmScanFailureStrings()
        // No cooldown for preconditions the user clears with a system toggle — a dead scan button right after they
        // switched Bluetooth back on reads as a broken app.
        var scanAttempts = 0
        bleScanner.defaultScan = flow {
            scanAttempts += 1
            throw BleScanStartException(
                reason = BleScanStartFailureReason.BluetoothDisabled,
                cause = IllegalStateException("Bluetooth disabled"),
            )
        }

        viewModel.startBleScan()
        assertEquals(1, scanAttempts)
        assertEquals(false, viewModel.isBleScanning.value)
        // No modal: the Connections screen already carries a live "Bluetooth is off" card with the settings action, so
        // a dialog here would interrupt the user to repeat what is on screen behind it.
        assertNull(serviceRepository.errorMessage.value)

        // Immediately retryable — no waiting on the scheduler.
        viewModel.startBleScan()
        assertEquals(2, scanAttempts)
    }

    @Test
    fun `location-services-disabled failure allows an immediate retry`() = runTest {
        warmScanFailureStrings()
        var scanAttempts = 0
        bleScanner.defaultScan = flow {
            scanAttempts += 1
            throw BleScanStartException(
                reason = BleScanStartFailureReason.LocationServicesDisabled,
                cause = IllegalStateException("Location services are required for scanning but are disabled"),
            )
        }

        viewModel.startBleScan()
        assertEquals(1, scanAttempts)
        // Same reasoning as the Bluetooth-off case: the screen owns a live card for this, so no modal is raised.
        assertNull(serviceRepository.errorMessage.value)

        viewModel.startBleScan()
        assertEquals(2, scanAttempts)
    }

    @Test
    fun `missing scan permission raises no modal but flags a refusal`() = runTest {
        warmScanFailureStrings()
        bleScanner.defaultScan = flow {
            throw BleScanStartException(
                reason = BleScanStartFailureReason.MissingScanPermission,
                cause = IllegalStateException("Bluetooth scan permission missing"),
            )
        }

        viewModel.startBleScan()

        // The permission card on the Connections screen is driven by live status and carries the recovery action, so
        // the old modal only restated it. The refusal flag covers the case the card cannot see: the platform refusing
        // a scan the app believes it is permitted to run.
        assertNull(serviceRepository.errorMessage.value)
        assertEquals(true, viewModel.blePermissionRefusal.value)

        viewModel.clearBlePermissionRefusal()
        assertEquals(false, viewModel.blePermissionRefusal.value)
    }

    @Test
    fun `a scan that starts clears a stale permission refusal`() = runTest {
        warmScanFailureStrings()
        bleScanner.defaultScan = flow {
            throw BleScanStartException(
                reason = BleScanStartFailureReason.MissingScanPermission,
                cause = IllegalStateException("Bluetooth scan permission missing"),
            )
        }
        viewModel.startBleScan()
        assertEquals(true, viewModel.blePermissionRefusal.value)

        // Immediately retryable, with no cooldown: the user answers a permission dialog, not a rate limit. A cooldown
        // here would refuse the very scan the grant was for.
        bleScanner.defaultScan = emptyFlow()
        viewModel.startBleScan()

        assertEquals(false, viewModel.blePermissionRefusal.value)
    }

    @Test
    fun `stopBleScan is idempotent after failed startup`() = runTest {
        bleScanner.defaultScan = failingScanFlow()

        viewModel.startBleScan()
        viewModel.stopBleScan()
        viewModel.stopBleScan()

        assertEquals(false, viewModel.isBleScanning.value)
    }

    @Test
    fun `changeDeviceAddress calls radioController`() = runTest {
        viewModel.changeDeviceAddress("test_address")
        testScheduler.advanceUntilIdle()

        assertEquals("test_address", radioController.lastSetDeviceAddress)
    }

    @Test
    fun `disconnect revokes a flash authorization even when already deselected`() = runTest {
        val target = "xAA:BB:CC:DD:EE:FF"
        val authorization = radioController.beginFirmwareUpdate(target)
        radioController.releaseForFirmwareUpdate(authorization)

        // The release above deselected to the sentinel and recorded its write; clearing the record leaves only
        // disconnect() itself able to satisfy the write assertion below.
        radioController.lastSetDeviceAddress = null

        viewModel.disconnect()
        testScheduler.advanceUntilIdle()

        assertEquals("n", radioController.lastSetDeviceAddress, "disconnect performs the deselection itself")
        assertFalse(radioController.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = false))
        assertEquals("n", radioController.selectedDeviceAddress)
    }

    /** A retry carries the tapped selection's full key even though the transport still holds the one it left. */
    @Test
    fun `connect retries the tapped key without rereading the transport selection`() = runTest {
        val mockEntry = DeviceListEntry.Mock("Demo Mode")
        val replayEntry = DeviceListEntry.Replay("Replay")
        // Both virtual radios display the same blank address; only the full key tells them apart.
        assertEquals(mockEntry.displayAddress, replayEntry.displayAddress)

        harness.radioInterfaceService.setDeviceAddress(mockEntry.fullAddress)
        viewModel.onSelected(replayEntry)
        testScheduler.advanceUntilIdle()

        viewModel.connect(replayEntry.fullAddress)
        testScheduler.advanceUntilIdle()

        assertEquals(replayEntry.fullAddress, radioController.connectSelectedAddress)
    }

    @Test
    fun `dismissRecovery clears the pending recovery record`() = runTest {
        // User dismisses a recovery that can't succeed (e.g. an unflashable bootloader) — the record
        // must be cleared so the banner stops nagging.
        viewModel.dismissRecovery()
        testScheduler.advanceUntilIdle()

        assertTrue(harness.firmwareRecoveryDataSource.dismissCount >= 1)
    }

    @Test
    fun `a bootloader at the last BLE node MAC plus one is offered for recovery`() = runTest {
        val viewModel = buildWithStrandedScan(advertisedAt = "AA:BB:CC:00:00:02")

        assertTrue("xAA:BB:CC:00:00:01" in harness.firmwareRecoveryDataSource.promoted)
        harness.clearViewModel(viewModel)
    }

    @Test
    fun `a DFU advert at another address is not offered for recovery`() = runTest {
        val viewModel = buildWithStrandedScan(advertisedAt = "AA:BB:CC:00:00:09")

        assertTrue(harness.firmwareRecoveryDataSource.promoted.isEmpty())
        harness.clearViewModel(viewModel)
    }

    @Test
    fun `a flapping link starts one bootloader scan per cooldown`() = runTest {
        val viewModel = buildWithStrandedScan(advertisedAt = "AA:BB:CC:00:00:09")

        serviceRepository.setConnectionState(ConnectionState.Connected)
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        testScheduler.advanceUntilIdle()

        assertEquals(1, bleScanner.scans.count { it.serviceUuid == NordicDfu.LEGACY_SERVICE_UUID })
        harness.clearViewModel(viewModel)
    }

    @Test
    fun `a disconnect with no saved node does not hold off the next bootloader scan`() = runTest {
        val lastBleNode = MutableStateFlow<PendingFirmwareRecovery?>(null)
        val viewModel = buildWithStrandedScan(advertisedAt = "AA:BB:CC:00:00:09", lastBleNode = lastBleNode)

        lastBleNode.value = savedNode
        serviceRepository.setConnectionState(ConnectionState.Connected)
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        testScheduler.advanceUntilIdle()

        assertEquals(1, bleScanner.scans.count { it.serviceUuid == NordicDfu.LEGACY_SERVICE_UUID })
        harness.clearViewModel(viewModel)
    }

    private val savedNode =
        PendingFirmwareRecovery(
            fullAddress = "xAA:BB:CC:00:00:01",
            hwModel = 9,
            pioEnv = "rak4631",
            releaseType = "STABLE",
            deviceName = "Base",
        )

    private fun buildWithStrandedScan(
        advertisedAt: String,
        lastBleNode: Flow<PendingFirmwareRecovery?> = flowOf(savedNode),
    ): ScannerViewModel {
        // The setUp ViewModel shares the scanner and connection state, so it would run bootloader scans of its own.
        harness.clearViewModel(viewModel)
        harness.firmwareRecoveryDataSource.lastBleNode = lastBleNode
        bleScanner.scansByService[NordicDfu.LEGACY_SERVICE_UUID] =
            flowOf(FakeBleDevice(address = advertisedAt, name = "4631_DFU"))
        serviceRepository.setConnectionState(ConnectionState.Disconnected)
        return harness.buildBase()
    }

    @Test
    fun `usbDevicesForUi emits updates`() = runTest {
        viewModel.usbDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())

            val device =
                DeviceListEntry.Usb(
                    usbData = object : org.meshtastic.feature.connections.model.UsbDeviceData {},
                    name = "USB Device",
                    fullAddress = "usb_address",
                    bonded = true,
                )
            baseDevicesFlow.value = DiscoveredDevices(usbDevices = listOf(device))

            assertEquals(listOf(device), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `isNetworkScanning defaults to false`() {
        assertEquals(false, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `active transport defaults to BLE when no selected device or preference exists`() {
        assertEquals(DeviceType.BLE, viewModel.activeTransport.value)
    }

    @Test
    fun `active transport defaults to selected device type when no explicit preference exists`() {
        harness.radioInterfaceService.setDeviceAddress("t192.168.1.50")

        assertEquals(DeviceType.TCP, viewModel.activeTransport.value)
    }

    @Test
    fun `explicit active transport preference wins over selected device type`() {
        harness.radioInterfaceService.setDeviceAddress("s/dev/bus/usb/001/002")

        viewModel.selectTransport(DeviceType.BLE)

        assertEquals(DeviceType.BLE, viewModel.activeTransport.value)
    }

    @Test
    fun `active transport falls back to Network on hardware without Bluetooth`() {
        harness.uiPrefs.setSelectedConnectionTransport(DeviceType.BLE)
        val noBluetooth = harness.buildBase(bluetoothSupported = false)
        try {
            assertEquals(DeviceType.TCP, noBluetooth.activeTransport.value)

            noBluetooth.selectTransport(DeviceType.BLE)
            assertEquals(DeviceType.TCP, noBluetooth.activeTransport.value)
        } finally {
            harness.clearViewModel(noBluetooth)
        }
    }

    @Test
    fun `a restored BLE address does not select the BLE pane on hardware without Bluetooth`() {
        harness.radioInterfaceService.setDeviceAddress("xAA:BB:CC:DD:EE:FF")
        val noBluetooth = harness.buildBase(bluetoothSupported = false)
        try {
            assertEquals(DeviceType.TCP, noBluetooth.activeTransport.value)
        } finally {
            harness.clearViewModel(noBluetooth)
        }
    }

    @Test
    fun `a restored BLE address reads as no device on hardware without Bluetooth`() = runTest {
        harness.radioInterfaceService.setDeviceAddress("xAA:BB:CC:DD:EE:FF")
        val noBluetooth = harness.buildBase(bluetoothSupported = false)
        try {
            assertEquals(null, noBluetooth.selectedAddressFlow.value)
            noBluetooth.selectedNotNullFlow.test { assertEquals(NO_DEVICE_SELECTED, awaitItem()) }

            harness.radioInterfaceService.setDeviceAddress("t10.0.0.2")
            assertEquals("t10.0.0.2", noBluetooth.selectedAddressFlow.value)
        } finally {
            harness.clearViewModel(noBluetooth)
        }
    }

    @Test
    fun `a BLE address stays selected when Bluetooth is present`() = runTest {
        harness.radioInterfaceService.setDeviceAddress("xAA:BB:CC:DD:EE:FF")
        val withBluetooth = harness.buildBase()
        try {
            withBluetooth.selectedNotNullFlow.test { assertEquals("xAA:BB:CC:DD:EE:FF", awaitItem()) }
        } finally {
            harness.clearViewModel(withBluetooth)
        }
    }

    @Test
    fun `active transport falls back to Network on hardware without USB host`() {
        harness.uiPrefs.setSelectedConnectionTransport(DeviceType.USB)
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            assertEquals(DeviceType.TCP, noUsb.activeTransport.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `a restored serial address does not select the USB pane on hardware without USB host`() {
        harness.radioInterfaceService.setDeviceAddress("s/dev/bus/usb/001/002")
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            assertEquals(DeviceType.TCP, noUsb.activeTransport.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `a restored serial address reads as no device and lets Network auto-scan run without USB host`() {
        harness.radioInterfaceService.setDeviceAddress("s/dev/bus/usb/001/002")
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            assertEquals(null, noUsb.selectedAddressFlow.value)

            noUsb.startNetworkAutoScan()
            assertEquals(true, noUsb.isNetworkScanning.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `the Demo Mode address stays selected without USB host`() {
        harness.radioInterfaceService.setDeviceAddress("m")
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            assertEquals("m", noUsb.selectedAddressFlow.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `selectTransport ignores USB on hardware without USB host`() {
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            noUsb.selectTransport(DeviceType.TCP)
            noUsb.selectTransport(DeviceType.USB)

            assertEquals(DeviceType.TCP, noUsb.activeTransport.value)
            assertEquals(DeviceType.TCP, harness.uiPrefs.selectedConnectionTransport.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `choosing Network over a USB fallback persists it`() {
        harness.uiPrefs.setSelectedConnectionTransport(DeviceType.USB)
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            noUsb.selectTransport(DeviceType.TCP)

            assertEquals(DeviceType.TCP, harness.uiPrefs.selectedConnectionTransport.value)
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `Demo Mode entries are listed apart from USB devices without USB host`() = runTest {
        harness.mockTransportEnabled.value = true
        baseDevicesFlow.value = DiscoveredDevices(virtualDevices = listOf(DeviceListEntry.Mock("Demo Mode")))
        val noUsb = harness.buildBase(usbSupported = false)
        try {
            noUsb.virtualDevicesForUi.test {
                assertEquals(listOf<DeviceListEntry>(DeviceListEntry.Mock("Demo Mode")), expectMostRecentItem())
                cancelAndIgnoreRemainingEvents()
            }
            noUsb.usbDevicesForUi.test {
                assertEquals(emptyList(), expectMostRecentItem())
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            harness.clearViewModel(noUsb)
        }
    }

    @Test
    fun `a selected Demo Mode address does not choose a transport pane`() {
        harness.uiPrefs.setSelectedConnectionTransport(DeviceType.TCP)
        val subject = harness.buildBase()
        try {
            subject.onSelected(DeviceListEntry.Mock("Demo Mode"))

            assertEquals(DeviceType.TCP, subject.activeTransport.value)
            assertEquals(DeviceType.TCP, harness.uiPrefs.selectedConnectionTransport.value)
        } finally {
            harness.clearViewModel(subject)
        }
    }

    @Test
    fun `startBleScan never scans on hardware without Bluetooth`() {
        val noBluetooth = harness.buildBase(bluetoothSupported = false)
        try {
            noBluetooth.startBleScan()

            assertEquals(false, noBluetooth.isBleScanning.value)
            assertTrue(bleScanner.scans.isEmpty())
        } finally {
            harness.clearViewModel(noBluetooth)
        }
    }

    @Test
    fun `startNetworkScan updates isNetworkScanning`() = runTest {
        viewModel.isNetworkScanning.test {
            assertEquals(false, awaitItem())
            viewModel.startNetworkScan()
            assertEquals(true, awaitItem())
            viewModel.stopNetworkScan()
            assertEquals(false, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `discoveredTcpDevicesForUi is empty when not scanning`() = runTest {
        resolvedServicesFlow.value =
            listOf(DiscoveredService(name = "NSD Device", hostAddress = "192.168.1.50", port = 4403))

        viewModel.discoveredTcpDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `discoveredTcpDevicesForUi populates when scanning is active`() = runTest {
        resolvedServicesFlow.value =
            listOf(DiscoveredService(name = "NSD Device", hostAddress = "192.168.1.50", port = 4403))

        viewModel.discoveredTcpDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())
            viewModel.startNetworkScan()
            val result = awaitItem()
            assertEquals(1, result.size)
            assertEquals("t192.168.1.50", result[0].fullAddress)
            viewModel.stopNetworkScan()
            assertEquals(emptyList(), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /**
     * The replay demo entry only makes sense in a build carrying the capture asset; without it the replay transport
     * degrades to the plain mock. These two pin the ViewModel as the thing that forwards that capability, so the gate
     * cannot regress into "always offer replay whenever Demo Mode is on".
     */
    @Test
    fun `replay is requested only when the transport reports the capture asset`() = runTest {
        assertEquals(listOf(true to true), requestedVisibility(mockTransport = true, replayAvailable = true))
    }

    @Test
    fun `replay is not requested when the capture asset is absent`() = runTest {
        assertEquals(listOf(true to false), requestedVisibility(mockTransport = true, replayAvailable = false))
    }

    /**
     * Builds a ViewModel against the given transport capabilities and returns the distinct `(showMock, showReplay)`
     * pairs it asked the use case for. A fresh ViewModel is required because the replay flag is latched in `init` — the
     * Demo Mode gate itself is observed, so it is set on the backing flow rather than stubbed.
     */
    private suspend fun requestedVisibility(
        mockTransport: Boolean,
        replayAvailable: Boolean,
    ): List<Pair<Boolean, Boolean>> {
        harness.mockTransportEnabled.value = mockTransport
        harness.radioInterfaceService.isReplayTransportAvailable = replayAvailable
        harness.discoveryRequests.clear()
        val subject = harness.buildBase()
        try {
            subject.usbDevicesForUi.test {
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }
            return harness.discoveryRequests.distinct()
        } finally {
            harness.clearViewModel(subject)
        }
    }

    @Test
    fun `bleDevicesForUi shows bonded devices only once they are visible via scan`() = runTest {
        val device1 = FakeBleDevice(address = "01:02:03:04:05:06", name = "Node B", rssi = -50)
        val device2 = FakeBleDevice(address = "07:08:09:0A:0B:0C", name = "Node A", rssi = -30)
        val bondedBle = FakeBleDevice(address = "0D:0E:0F:10:11:12", name = "Bonded C", rssi = null)
        val bondedDevice = DeviceListEntry.Ble(device = bondedBle, bonded = true)

        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())

            // A system-bonded device that isn't advertising stays hidden — the list only shows what's nearby.
            baseDevicesFlow.value = DiscoveredDevices(bleDevices = listOf(bondedDevice))
            expectNoEvents()

            // 1. Scan finds Device 1 (Node B) — unbonded, appears and routes through bonding when tapped.
            viewModel.startBleScan()
            scanFlow.value = device1
            val afterDevice1 = awaitItem()
            assertEquals(1, afterDevice1.size)
            assertEquals(device1.address, (afterDevice1[0] as DeviceListEntry.Ble).address)
            assertEquals(false, afterDevice1[0].bonded)

            // 2. Scan finds Device 2 (Node A, -30dBm) - stronger signal but kept AFTER Device 1 per discovery order.
            scanFlow.value = device2
            val afterDevice2 = awaitItem()
            assertEquals(2, afterDevice2.size)
            assertEquals(device1.address, (afterDevice2[0] as DeviceListEntry.Ble).address)
            assertEquals(device2.address, (afterDevice2[1] as DeviceListEntry.Ble).address)

            // 3. The bonded device starts advertising — now it appears, flagged bonded and sorted first by name.
            scanFlow.value = bondedBle
            val afterBonded = awaitItem()
            assertEquals(3, afterBonded.size)
            assertEquals(bondedDevice.address, (afterBonded[0] as DeviceListEntry.Ble).address)
            assertEquals(true, afterBonded[0].bonded)
            assertEquals(device1.address, (afterBonded[1] as DeviceListEntry.Ble).address)
            assertEquals(device2.address, (afterBonded[2] as DeviceListEntry.Ble).address)

            // 4. Device 1 RSSI updates to -20dBm (strongest) - should NOT re-sort.
            scanFlow.value = FakeBleDevice(address = device1.address, name = device1.name, rssi = -20)
            val afterRssiUpdate = awaitItem()
            assertEquals(3, afterRssiUpdate.size)
            assertEquals(device1.address, (afterRssiUpdate[1] as DeviceListEntry.Ble).address)
            assertEquals(-20, (afterRssiUpdate[1] as DeviceListEntry.Ble).device.rssi)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bleDevicesForUi retains the last named BLE device across unnamed advertisements`() = runTest {
        val address = "01:02:03:04:05:06"
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            testScheduler.runCurrent()
            assertEquals(emptyList(), viewModel.bleDevicesForUi.value)
            viewModel.startBleScan()
            testScheduler.runCurrent()

            scanFlow.value = FakeBleDevice(address = address, name = "Node A", rssi = -50)
            testScheduler.runCurrent()
            val named = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", named.name)
            assertEquals(-50, named.device.rssi)

            scanFlow.value = FakeBleDevice(address = address, name = null, rssi = -60)
            testScheduler.runCurrent()
            val unnamed = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", unnamed.name)
            assertEquals(-60, unnamed.device.rssi)

            scanFlow.value = FakeBleDevice(address = address, name = "   ", rssi = -70)
            testScheduler.runCurrent()
            val blank = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", blank.name)
            assertEquals(-70, blank.device.rssi)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bleDevicesForUi takes a new BLE name at the same RSSI and does not retain the old name`() = runTest {
        val address = "01:02:03:04:05:06"
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            testScheduler.runCurrent()
            assertEquals(emptyList(), viewModel.bleDevicesForUi.value)
            viewModel.startBleScan()
            testScheduler.runCurrent()

            scanFlow.value = FakeBleDevice(address = address, name = "Old Name", rssi = -50)
            testScheduler.runCurrent()
            assertEquals("Old Name", (viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble).name)

            scanFlow.value = FakeBleDevice(address = address, name = "New Name", rssi = -50)
            testScheduler.runCurrent()
            val renamed = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("New Name", renamed.name)
            assertEquals(-50, renamed.device.rssi)

            scanFlow.value = FakeBleDevice(address = address, name = null, rssi = -60)
            testScheduler.runCurrent()
            val unnamed = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("New Name", unnamed.name)
            assertEquals(-60, unnamed.device.rssi)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bleDevicesForUi replaces the unnamed fallback with a name at the same RSSI`() = runTest {
        val address = "01:02:03:04:05:06"
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            testScheduler.runCurrent()
            assertEquals(emptyList(), viewModel.bleDevicesForUi.value)
            viewModel.startBleScan()
            testScheduler.runCurrent()

            scanFlow.value = FakeBleDevice(address = address, name = "   ", rssi = -50)
            testScheduler.runCurrent()
            val unnamed = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("unnamed-01:02:03:04:05:06", unnamed.name)
            assertEquals(-50, unnamed.device.rssi)

            scanFlow.value = FakeBleDevice(address = address, name = "Node A", rssi = -50)
            testScheduler.runCurrent()
            val named = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", named.name)
            assertEquals(-50, named.device.rssi)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bleDevicesForUi keeps retained names isolated per address`() = runTest {
        val addressA = "01:02:03:04:05:06"
        val addressB = "01:02:03:04:05:07"
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            testScheduler.runCurrent()
            assertEquals(emptyList(), viewModel.bleDevicesForUi.value)
            viewModel.startBleScan()
            testScheduler.runCurrent()

            scanFlow.value = FakeBleDevice(address = addressA, name = "Node A", rssi = -50)
            testScheduler.runCurrent()
            val named = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", named.name)
            assertEquals(-50, named.device.rssi)

            scanFlow.value = FakeBleDevice(address = addressA, name = null, rssi = -70)
            testScheduler.runCurrent()
            val unnamedA = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Node A", unnamedA.name)
            assertEquals(-70, unnamedA.device.rssi)

            scanFlow.value = FakeBleDevice(address = addressB, name = null, rssi = -60)
            testScheduler.runCurrent()
            val rows = viewModel.bleDevicesForUi.value
            assertEquals(2, rows.size)
            val rowA = rows.first { it.address == addressA } as DeviceListEntry.Ble
            val rowB = rows.first { it.address == addressB } as DeviceListEntry.Ble
            assertEquals("Node A", rowA.name)
            assertEquals("unnamed-01:02:03:04:05:07", rowB.name)
            assertEquals(-70, rowA.device.rssi)
            assertEquals(-60, rowB.device.rssi)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `BLE picker saves the retained name for an unnamed repeat pick of the same address`() = runTest {
        val address = "01:02:03:04:05:06"
        bleScanner.picksDevice = true

        bleScanner.defaultScan = flowOf(FakeBleDevice(address = address, name = "Node A", rssi = -50))
        viewModel.startBleScan()
        assertEquals("Node A", harness.radioPrefs.devName.value)

        harness.radioPrefs.setDevName(null)
        assertNull(harness.radioPrefs.devName.value)

        bleScanner.defaultScan = flowOf(FakeBleDevice(address = address, name = null, rssi = -60))
        viewModel.startBleScan()
        assertEquals("Node A", harness.radioPrefs.devName.value)
    }

    @Test
    fun `BLE picker does not reuse another address's retained name`() = runTest {
        val addressA = "01:02:03:04:05:06"
        val addressB = "01:02:03:04:05:07"
        val addressC = "01:02:03:04:05:08"
        bleScanner.picksDevice = true

        bleScanner.defaultScan = flowOf(FakeBleDevice(address = addressA, name = "Node A", rssi = -50))
        viewModel.startBleScan()
        assertEquals("Node A", harness.radioPrefs.devName.value)

        harness.radioPrefs.setDevName(null)
        assertNull(harness.radioPrefs.devName.value)
        bleScanner.defaultScan = flowOf(FakeBleDevice(address = addressB, name = "Node B", rssi = -40))
        viewModel.startBleScan()
        assertEquals("Node B", harness.radioPrefs.devName.value)

        harness.radioPrefs.setDevName(null)
        assertNull(harness.radioPrefs.devName.value)
        bleScanner.defaultScan = flowOf(FakeBleDevice(address = addressB, name = "   ", rssi = -45))
        viewModel.startBleScan()
        assertEquals("Node B", harness.radioPrefs.devName.value)

        harness.radioPrefs.setDevName(null)
        assertNull(harness.radioPrefs.devName.value)
        bleScanner.defaultScan = flowOf(FakeBleDevice(address = addressA, name = null, rssi = -60))
        viewModel.startBleScan()
        assertEquals("Node A", harness.radioPrefs.devName.value)

        harness.radioPrefs.setDevName(null)
        assertNull(harness.radioPrefs.devName.value)
        bleScanner.defaultScan = flowOf(FakeBleDevice(address = addressC, name = "   ", rssi = -55))
        viewModel.startBleScan()
        assertEquals("unnamed-01:02:03:04:05:08", harness.radioPrefs.devName.value)
    }

    @Test
    fun `bleDevicesForUi applies a meaningful RSSI-less bonded scan rename and preserves the bonded signal and node`() =
        runTest {
            val address = "0D:0E:0F:10:11:12"
            val node = TestDataFactory.createTestNode(num = 42, longName = "Saved Node")
            val bondedBle =
                FakeBleDevice(
                    address = address,
                    name = "Bonded C",
                    initialState = BleConnectionState.Connected,
                    rssi = -70,
                )
            val bondedDevice = DeviceListEntry.Ble(device = bondedBle, bonded = true, node = node)
            val scanFlow = MutableStateFlow<BleDevice?>(null)
            bleScanner.defaultScan = scanFlow.filterNotNull()
            harness.radioInterfaceService.setDeviceAddress(bondedDevice.fullAddress)

            viewModel.bleDevicesForUi.test {
                testScheduler.runCurrent()
                assertEquals(emptyList(), viewModel.bleDevicesForUi.value)

                baseDevicesFlow.value = DiscoveredDevices(bleDevices = listOf(bondedDevice))
                testScheduler.runCurrent()
                val selectedRow = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
                assertEquals("Bonded C", selectedRow.name)

                viewModel.startBleScan()
                testScheduler.runCurrent()
                scanFlow.value = FakeBleDevice(address = address, name = "Renamed C", rssi = null)
                testScheduler.runCurrent()
                val renamed = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
                assertEquals("Renamed C", renamed.name)
                assertEquals(-70, renamed.device.rssi)
                assertTrue(renamed.device.isConnected)
                assertTrue(renamed.bonded)
                assertEquals(node, renamed.node)
                assertEquals(bondedDevice.fullAddress, renamed.fullAddress)

                scanFlow.value = FakeBleDevice(address = address, name = "   ", rssi = null)
                testScheduler.runCurrent()
                val retained = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
                assertEquals("Renamed C", retained.name)
                assertEquals(-70, retained.device.rssi)
                assertTrue(retained.device.isConnected)
                assertTrue(retained.bonded)
                assertEquals(node, retained.node)
                assertEquals(bondedDevice.fullAddress, retained.fullAddress)

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `bleDevicesForUi keeps a bonded name and node when the first advertisement is unnamed`() = runTest {
        val address = "0D:0E:0F:10:11:12"
        val node = TestDataFactory.createTestNode(num = 42, longName = "Saved Node")
        val bondedBle = FakeBleDevice(address = address, name = "Bonded C", rssi = null)
        val bondedDevice = DeviceListEntry.Ble(device = bondedBle, bonded = true, node = node)
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        harness.radioInterfaceService.setDeviceAddress(bondedDevice.fullAddress)

        viewModel.bleDevicesForUi.test {
            testScheduler.runCurrent()
            assertEquals(emptyList(), viewModel.bleDevicesForUi.value)

            baseDevicesFlow.value = DiscoveredDevices(bleDevices = listOf(bondedDevice))
            testScheduler.runCurrent()
            val selectedRow = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Bonded C", selectedRow.name)
            assertEquals(bondedDevice.fullAddress, selectedRow.fullAddress)

            viewModel.startBleScan()
            testScheduler.runCurrent()
            scanFlow.value = FakeBleDevice(address = address, name = "   ", rssi = -60)
            testScheduler.runCurrent()
            val merged = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Bonded C", merged.name)
            assertEquals(-60, merged.device.rssi)
            assertTrue(merged.bonded)
            assertEquals(node, merged.node)
            assertEquals(bondedDevice.fullAddress, merged.fullAddress)

            scanFlow.value = FakeBleDevice(address = address, name = null, rssi = -55)
            testScheduler.runCurrent()
            val afterNull = viewModel.bleDevicesForUi.value.single() as DeviceListEntry.Ble
            assertEquals("Bonded C", afterNull.name)
            assertEquals(-55, afterNull.device.rssi)
            assertEquals(node, afterNull.node)

            scanFlow.value = FakeBleDevice(address = "01:02:03:04:05:06", name = "Node B", rssi = -40)
            testScheduler.runCurrent()
            val rows = viewModel.bleDevicesForUi.value
            assertEquals(2, rows.size)
            val afterOtherDevice = rows.first { it.address == address } as DeviceListEntry.Ble
            assertEquals(afterNull, afterOtherDevice)
            assertEquals("Bonded C", afterOtherDevice.name)
            assertEquals(-55, afterOtherDevice.device.rssi)
            assertEquals(node, afterOtherDevice.node)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `bleDevicesForUi keeps the selected device visible even when not seen via scan`() = runTest {
        val bondedBle = FakeBleDevice(address = "0D:0E:0F:10:11:12", name = "Bonded C", rssi = null)
        val bondedDevice = DeviceListEntry.Ble(device = bondedBle, bonded = true)

        viewModel.bleDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())

            // The device is bonded and selected (e.g. auto-reconnect on launch); while connected it stops
            // advertising, so a scan never sees it — but it must stay visible so the user can disconnect.
            harness.radioInterfaceService.setDeviceAddress(bondedDevice.fullAddress)
            baseDevicesFlow.value = DiscoveredDevices(bleDevices = listOf(bondedDevice))

            val items = awaitItem()
            assertEquals(1, items.size)
            assertEquals(bondedDevice.fullAddress, items[0].fullAddress)
            assertEquals(true, items[0].bonded)

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `stopBleScan does not clear scanned devices`() = runTest {
        val device = FakeBleDevice(address = "01:02:03:04:05:06", name = "Node", rssi = -50)
        val scanFlow = MutableStateFlow<BleDevice?>(null)
        bleScanner.defaultScan = scanFlow.filterNotNull()

        viewModel.bleDevicesForUi.test {
            assertEquals(emptyList(), awaitItem())

            viewModel.startBleScan()
            scanFlow.value = device
            assertEquals(1, awaitItem().size)

            viewModel.stopBleScan()
            // Should not emit a new empty list
            expectNoEvents()

            cancelAndIgnoreRemainingEvents()
        }
    }

    // ── Mutual exclusion: only one of BLE / Network scanning may be active at a time ──────────

    @Test
    fun `startBleScan cancels active network scan`() = runTest {
        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        viewModel.startBleScan()

        assertEquals(false, viewModel.isNetworkScanning.value)
        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startNetworkScan cancels active ble scan`() = runTest {
        viewModel.startBleScan()
        assertEquals(true, viewModel.isBleScanning.value)

        viewModel.startNetworkScan()

        assertEquals(false, viewModel.isBleScanning.value)
        assertEquals(true, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `selecting BLE stops active network scan`() = runTest {
        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        viewModel.selectTransport(DeviceType.BLE)

        assertEquals(DeviceType.BLE, viewModel.activeTransport.value)
        assertEquals(false, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `selecting TCP stops active ble scan`() = runTest {
        viewModel.startBleScan()
        assertEquals(true, viewModel.isBleScanning.value)

        viewModel.selectTransport(DeviceType.TCP)

        assertEquals(DeviceType.TCP, viewModel.activeTransport.value)
        assertEquals(false, viewModel.isBleScanning.value)
    }

    @Test
    fun `selecting USB stops all active scans`() = runTest {
        viewModel.startBleScan()
        assertEquals(true, viewModel.isBleScanning.value)

        viewModel.selectTransport(DeviceType.USB)

        assertEquals(DeviceType.USB, viewModel.activeTransport.value)
        assertEquals(false, viewModel.isBleScanning.value)
        assertEquals(false, viewModel.isNetworkScanning.value)

        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        viewModel.selectTransport(DeviceType.USB)

        assertEquals(false, viewModel.isBleScanning.value)
        assertEquals(false, viewModel.isNetworkScanning.value)
    }

    // Manual scan control.

    @Test
    fun `startBleScan succeeds while Connected`() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Connected)
        testScheduler.advanceUntilIdle()

        viewModel.startBleScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startNetworkScan succeeds while Connected`() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Connected)
        testScheduler.advanceUntilIdle()

        viewModel.startNetworkScan()

        assertEquals(true, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `startBleScan succeeds while Connecting`() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Connecting(attempt = 1))
        testScheduler.advanceUntilIdle()

        viewModel.startBleScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startBleScan succeeds while DeviceSleep`() = runTest {
        serviceRepository.setConnectionState(
            ConnectionState.DeviceSleeping(kotlin.time.Instant.fromEpochMilliseconds(0), expectedWakeSeconds = 300),
        )
        testScheduler.advanceUntilIdle()

        viewModel.startBleScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `connectionState transition to Connected cancels active ble scan`() = runTest {
        viewModel.startBleScan()
        assertEquals(true, viewModel.isBleScanning.value)

        serviceRepository.setConnectionState(ConnectionState.Connected)
        testScheduler.advanceUntilIdle()

        assertEquals(false, viewModel.isBleScanning.value)
    }

    @Test
    fun `connectionState transition to Connected cancels active network scan`() = runTest {
        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        serviceRepository.setConnectionState(ConnectionState.Connected)
        testScheduler.advanceUntilIdle()

        assertEquals(false, viewModel.isNetworkScanning.value)
    }

    @Test
    fun `startBleAutoScan skips when device already selected`() = runTest {
        harness.radioInterfaceService.setDeviceAddress("x01:02:03:04:05:06")

        viewModel.startBleAutoScan()

        assertEquals(false, viewModel.isBleScanning.value)
    }

    @Test
    fun `startBleAutoScan starts when no device selected`() = runTest {
        harness.radioInterfaceService.setDeviceAddress(null)

        viewModel.startBleAutoScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startBleAutoScan starts only when active transport is BLE`() = runTest {
        viewModel.selectTransport(DeviceType.TCP)

        viewModel.startBleAutoScan()

        assertEquals(false, viewModel.isBleScanning.value)

        viewModel.selectTransport(DeviceType.BLE)
        viewModel.startBleAutoScan()

        assertEquals(true, viewModel.isBleScanning.value)
    }

    @Test
    fun `startNetworkAutoScan starts only when active transport is TCP`() = runTest {
        viewModel.startNetworkAutoScan()

        assertEquals(false, viewModel.isNetworkScanning.value)

        viewModel.selectTransport(DeviceType.TCP)
        viewModel.startNetworkAutoScan()

        assertEquals(true, viewModel.isNetworkScanning.value)
    }

    // ── Toggle persistence: enable clears the opposite persisted auto-scan pref ──────────────

    @Test
    fun `toggleBleScan enabling scan clears networkAutoScan`() = runTest {
        harness.uiPrefs.setNetworkAutoScan(true)
        assertEquals(true, viewModel.networkAutoScan.value)

        viewModel.toggleBleScan()

        // Successful enable persisted bleAutoScan=true AND cleared the opposite pref to mirror the runtime
        // mutual-exclusion invariant in persisted state.
        assertEquals(true, viewModel.isBleScanning.value)
        assertEquals(true, viewModel.bleAutoScan.value)
        assertEquals(false, viewModel.networkAutoScan.value)
    }

    @Test
    fun `toggleNetworkScan enabling scan clears bleAutoScan`() = runTest {
        harness.uiPrefs.setBleAutoScan(true)
        assertEquals(true, viewModel.bleAutoScan.value)

        viewModel.toggleNetworkScan()

        assertEquals(true, viewModel.isNetworkScanning.value)
        assertEquals(true, viewModel.networkAutoScan.value)
        assertEquals(false, viewModel.bleAutoScan.value)
    }

    // ── onSelected stops active scan before connection setup ────────────────────────────────

    @Test
    fun `onSelected bonded BLE stops active scan before changing device`() = runTest {
        val entry =
            DeviceListEntry.Ble(device = FakeBleDevice(address = "01:02:03:04:05:06", name = "Node"), bonded = true)

        viewModel.startBleScan()
        assertEquals(true, viewModel.isBleScanning.value)

        viewModel.onSelected(entry)
        testScheduler.advanceUntilIdle()

        // stopAllScans() runs before changeDeviceAddress() in onSelected — scan flag flips to false and
        // the radio controller sees the new address.
        assertEquals(false, viewModel.isBleScanning.value)
        assertEquals(entry.fullAddress, radioController.lastSetDeviceAddress)
    }

    @Test
    fun `onSelected TCP stops active network scan before changing device`() = runTest {
        val entry = DeviceListEntry.Tcp(name = "TCP Node", fullAddress = "t192.168.1.50")

        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        viewModel.onSelected(entry)
        testScheduler.advanceUntilIdle()

        assertEquals(false, viewModel.isNetworkScanning.value)
        assertEquals(entry.fullAddress, radioController.lastSetDeviceAddress)
    }

    @Test
    fun `onSelected records active transport for BLE TCP and USB entries`() = runTest {
        val bleEntry =
            DeviceListEntry.Ble(device = FakeBleDevice(address = "01:02:03:04:05:06", name = "BLE Node"), bonded = true)
        val tcpEntry = DeviceListEntry.Tcp(name = "TCP Node", fullAddress = "t192.168.1.50")
        val usbEntry =
            DeviceListEntry.Usb(
                usbData = object : org.meshtastic.feature.connections.model.UsbDeviceData {},
                name = "USB Node",
                fullAddress = "s/dev/bus/usb/001/002",
                bonded = true,
            )

        viewModel.onSelected(bleEntry)
        assertEquals(DeviceType.BLE, viewModel.activeTransport.value)

        viewModel.onSelected(tcpEntry)
        assertEquals(DeviceType.TCP, viewModel.activeTransport.value)

        viewModel.onSelected(usbEntry)
        assertEquals(DeviceType.USB, viewModel.activeTransport.value)
    }

    // ── persistNetworkAutoScanIntent invariant ───────────────────────────────────────────────

    @Test
    fun `persistNetworkAutoScanIntent true clears bleAutoScan`() = runTest {
        harness.uiPrefs.setBleAutoScan(true)
        assertEquals(true, viewModel.bleAutoScan.value)

        viewModel.persistNetworkAutoScanIntent(true)

        // Persisting a network-auto-scan intent must clear the opposite BLE pref so persisted state
        // mirrors the runtime mutual-exclusion invariant — at most one of the two may be true.
        assertEquals(false, viewModel.bleAutoScan.value)
        assertEquals(true, viewModel.networkAutoScan.value)
    }

    // ── connectToManualAddress stops scans before changing device ────────────────────────────

    @Test
    fun `connectToManualAddress stops active network scan and changes device address`() = runTest {
        viewModel.startNetworkScan()
        assertEquals(true, viewModel.isNetworkScanning.value)

        viewModel.connectToManualAddress("t192.168.1.99")
        testScheduler.advanceUntilIdle()

        assertEquals(false, viewModel.isNetworkScanning.value)
        assertEquals("t192.168.1.99", radioController.lastSetDeviceAddress)
    }

    // ── Platforms without TCP (the browser) ──────────────────────────────────────────────────

    @Test
    fun `without TCP the Network pane is never available or selected`() {
        harness.uiPrefs.setSelectedConnectionTransport(DeviceType.TCP)
        val noNetwork = harness.buildBase(networkSupported = false)
        try {
            assertEquals(listOf(DeviceType.BLE, DeviceType.USB), noNetwork.availableTransports)
            assertEquals(DeviceType.BLE, noNetwork.activeTransport.value)

            noNetwork.selectTransport(DeviceType.TCP)
            assertEquals(DeviceType.BLE, noNetwork.activeTransport.value)
        } finally {
            harness.clearViewModel(noNetwork)
        }
    }

    @Test
    fun `without TCP a manual address is neither saved nor connected`() = runTest {
        val noNetwork = harness.buildBase(networkSupported = false)
        try {
            noNetwork.connectToManualAddress("t192.168.1.50")
            noNetwork.onSelected(DeviceListEntry.Tcp(name = "Node", fullAddress = "t192.168.1.51"))
            testScheduler.advanceUntilIdle()

            assertNull(radioController.lastSetDeviceAddress)
            assertEquals(0, harness.recentAddressesDataSource.added.size)
            assertEquals(false, noNetwork.isNetworkScanning.value)
        } finally {
            harness.clearViewModel(noNetwork)
        }
    }

    @Test
    fun `without a network scan neither a toggle nor the auto scan starts one but an address still connects`() =
        runTest {
            harness.uiPrefs.setSelectedConnectionTransport(DeviceType.TCP)
            val noScan = harness.buildBase(networkScanSupported = false)
            try {
                assertEquals(DeviceType.TCP, noScan.activeTransport.value)
                noScan.startNetworkScan()
                noScan.startNetworkAutoScan()
                assertEquals(false, noScan.isNetworkScanning.value)

                noScan.connectToManualAddress("wws://192.168.1.50/api/v1/ws")
                testScheduler.advanceUntilIdle()

                assertEquals("wws://192.168.1.50/api/v1/ws", radioController.lastSetDeviceAddress)
                assertEquals(1, harness.recentAddressesDataSource.added.size)
            } finally {
                harness.clearViewModel(noScan)
            }
        }

    @Test
    fun `without TCP a saved TCP address reads as no device`() {
        harness.radioInterfaceService.setDeviceAddress("t192.168.1.50")
        val noNetwork = harness.buildBase(networkSupported = false)
        try {
            assertNull(noNetwork.selectedAddressFlow.value)
            assertEquals(DeviceType.BLE, noNetwork.activeTransport.value)
        } finally {
            harness.clearViewModel(noNetwork)
        }
    }

    @Test
    fun `with no transport at all nothing is available`() {
        val none = harness.buildBase(bluetoothSupported = false, usbSupported = false, networkSupported = false)
        try {
            assertEquals(emptyList(), none.availableTransports)
        } finally {
            harness.clearViewModel(none)
        }
    }

    @Test
    fun `a serial port picked in the browser chooser connects at once`() = runTest {
        val picked =
            DeviceListEntry.Usb(
                usbData = object : org.meshtastic.feature.connections.model.UsbDeviceData {},
                name = "RAK4631",
                fullAddress = "s239a:8029-0",
                bonded = true,
            )
        val requests = mutableListOf<Boolean>()
        val chooser =
            object : UsbScanner {
                override fun scanUsbDevices(): Flow<List<DeviceListEntry.Usb>> = emptyFlow()

                override fun needsExplicitDeviceRequest() = true

                override suspend fun requestNewDevice(showAll: Boolean): DeviceListEntry.Usb {
                    requests += showAll
                    return picked
                }
            }
        val web = harness.buildBase(usbScanner = chooser)
        try {
            web.requestUsbDevice(showAll = true)
            testScheduler.advanceUntilIdle()

            assertEquals(listOf(true), requests)
            assertEquals("s239a:8029-0", radioController.lastSetDeviceAddress)
            assertEquals(DeviceType.USB, web.activeTransport.value)
        } finally {
            harness.clearViewModel(web)
        }
    }
}
