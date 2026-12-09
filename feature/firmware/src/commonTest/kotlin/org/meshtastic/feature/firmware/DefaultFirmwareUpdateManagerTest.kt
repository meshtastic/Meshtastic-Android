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

import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.answering.throws
import dev.mokkery.every
import dev.mokkery.everySuspend
import dev.mokkery.matcher.any
import dev.mokkery.mock
import dev.mokkery.verify.VerifyMode
import dev.mokkery.verifySuspend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.ble.BleConnectionFactory
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.repository.FirmwareUpdateStatus
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.feature.firmware.ota.DefaultEsp32OtaUpdateEnvironment
import org.meshtastic.feature.firmware.ota.Esp32OtaUpdateHandler
import org.meshtastic.feature.firmware.ota.MeshLink
import org.meshtastic.feature.firmware.ota.dfu.SecureDfuHandler
import org.meshtastic.sdk.LogSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests for [DefaultFirmwareUpdateManager]: `route()` picks the update path from the connection type (BLE/Serial/TCP)
 * and architecture (ESP32 vs nRF52), `getTarget()` returns the address, and a package that cannot be obtained never
 * reaches the device.
 *
 * Handler instances are real, with mocked interface dependencies.
 */
class DefaultFirmwareUpdateManagerTest {

    // ── Test fixtures ───────────────────────────────────────────────────────

    private val esp32Hardware =
        DeviceHardware(hwModelSlug = "HELTEC_V3", platformioTarget = "heltec-v3", architecture = "esp32-s3")

    private val nrf52Hardware =
        DeviceHardware(hwModelSlug = "RAK4631", platformioTarget = "rak4631", architecture = "nrf52840")

    // Real handler instances — their internal deps are mocked interfaces but never invoked by these tests.
    private val fileHandler: FirmwareFileHandler = mock(MockMode.autofill)
    private val radioController: RadioController = mock(MockMode.autofill)
    private val nodeRepository: NodeRepository = mock(MockMode.autofill)
    private val bleScanner: BleScanner = mock(MockMode.autofill)
    private val bleConnectionFactory: BleConnectionFactory = mock(MockMode.autofill)
    private val firmwareRetriever = FirmwareRetriever(fileHandler)
    private val firmwareUpdateStatusRepository = FirmwareUpdateStatusRepository()
    private val dispatchers =
        CoroutineDispatchers(
            io = Dispatchers.Unconfined,
            main = Dispatchers.Unconfined,
            default = Dispatchers.Unconfined,
        )

    private val secureDfuHandler =
        SecureDfuHandler(
            meshLink = RadioMeshLink(radioController, nodeRepository, firmwareUpdateStatusRepository),
            bleScanner = bleScanner,
            bleConnectionFactory = bleConnectionFactory,
            ioDispatcher = Dispatchers.Default,
            defaultDispatcher = dispatchers.default,
            log = LogSink.Silent,
        )

    private val usbUpdateHandler =
        UsbUpdateHandler(
            firmwareRetriever = firmwareRetriever,
            radioController = radioController,
            nodeRepository = nodeRepository,
        )

    private val esp32OtaHandler =
        Esp32OtaUpdateHandler(
            meshLink = RadioMeshLink(radioController, nodeRepository, firmwareUpdateStatusRepository),
            environment = DefaultEsp32OtaUpdateEnvironment(LogSink.Silent, Dispatchers.Default),
            bleScanner = bleScanner,
            bleConnectionFactory = bleConnectionFactory,
            ioDispatcher = Dispatchers.Default,
            defaultDispatcher = dispatchers.default,
            log = LogSink.Silent,
        )

    private fun createManager(address: String?): DefaultFirmwareUpdateManager {
        val radioPrefs: RadioPrefs = mock(MockMode.autofill) { every { devAddr } returns MutableStateFlow(address) }
        return DefaultFirmwareUpdateManager(
            radioPrefs = radioPrefs,
            secureDfuHandler = secureDfuHandler,
            usbUpdateHandler = usbUpdateHandler,
            esp32OtaUpdateHandler = esp32OtaHandler,
            imageObtainer = FirmwareImageObtainer(firmwareRetriever, fileHandler, LogSink.Silent),
            radioOperationLock = RadioOperationLock(),
            firmwareUpdateStatusRepository = firmwareUpdateStatusRepository,
        )
    }

    // ── route: BLE connection ──────────────────────────────────────────

    @Test
    fun `BLE + ESP32 routes to OTA handler`() {
        val manager = createManager("xAA:BB:CC:DD:EE:FF")
        assertEquals(FirmwareUpdateRoute.Esp32Ota, manager.route(esp32Hardware))
    }

    @Test
    fun `BLE + nRF52 routes to Secure DFU handler`() {
        val manager = createManager("xAA:BB:CC:DD:EE:FF")
        assertEquals(FirmwareUpdateRoute.NordicDfu, manager.route(nrf52Hardware))
    }

    // ── route: Serial/USB connection ───────────────────────────────────

    @Test
    fun `Serial + nRF52 routes to USB handler`() {
        val manager = createManager("s/dev/ttyUSB0")
        assertEquals(FirmwareUpdateRoute.Usb, manager.route(nrf52Hardware))
    }

    @Test
    fun `Serial + ESP32 throws error`() {
        val manager = createManager("s/dev/ttyUSB0")
        assertFailsWith<IllegalStateException> { manager.route(esp32Hardware) }
    }

    // ── route: TCP/WiFi connection ─────────────────────────────────────

    @Test
    fun `TCP + ESP32 routes to OTA handler`() {
        val manager = createManager("t192.168.1.100")
        assertEquals(FirmwareUpdateRoute.Esp32Ota, manager.route(esp32Hardware))
    }

    @Test
    fun `TCP + nRF52 throws error`() {
        val manager = createManager("t192.168.1.100")
        assertFailsWith<IllegalStateException> { manager.route(nrf52Hardware) }
    }

    // ── route: Unknown / null connection ───────────────────────────────

    @Test
    fun `Unknown connection type throws error`() {
        val manager = createManager("z_unknown")
        assertFailsWith<IllegalStateException> { manager.route(esp32Hardware) }
    }

    @Test
    fun `Null address throws error`() {
        val manager = createManager(null)
        assertFailsWith<IllegalStateException> { manager.route(esp32Hardware) }
    }

    // ── getTarget ───────────────────────────────────────────────────────────

    @Test
    fun `Serial target is empty string`() {
        val manager = createManager("s/dev/ttyUSB0")
        assertEquals("", manager.getTarget("anything"))
    }

    @Test
    fun `BLE target is the passed address`() {
        val manager = createManager("xAA:BB:CC:DD:EE:FF")
        assertEquals("AA:BB:CC:DD:EE:FF", manager.getTarget("AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun `TCP target is the passed address`() {
        val manager = createManager("t192.168.1.100")
        assertEquals("192.168.1.100", manager.getTarget("192.168.1.100"))
    }

    @Test
    fun `Unknown connection target is empty string`() {
        val manager = createManager("z_unknown")
        assertEquals("", manager.getTarget("something"))
    }

    // ── BLE bootloader upgrade ──────────────────────────────────────────────

    private val bootloaderZip =
        BootloaderDfuZip(
            url = "https://example.com/wiscore_rak4631_board_bootloader-2.6.0_s140_6.1.1.zip",
            fileName = "wiscore_rak4631_board_bootloader-2.6.0_s140_6.1.1.zip",
            sha256 = "00",
            version = "2.6.0",
            softDevice = SoftDeviceVariant.S140_6_1_1,
            bleModel = "WisBlock RAK4631",
        )

    @Test
    fun `BLE bootloader upgrade refuses a node that is not nRF52 on BLE`() = runTest {
        assertFailsWith<IllegalStateException> {
            createManager("s/dev/ttyUSB0").upgradeBootloaderOverBle(
                FirmwareRelease(),
                nrf52Hardware,
                "",
                bootloaderZip,
            ) {}
        }
        assertFailsWith<IllegalStateException> {
            createManager("xAA:BB:CC:DD:EE:FF").upgradeBootloaderOverBle(
                FirmwareRelease(),
                esp32Hardware,
                "AA:BB:CC:DD:EE:FF",
                bootloaderZip,
            ) {}
        }
    }

    @Test
    fun `BLE bootloader upgrade leaves the device alone when the firmware cannot be fetched`() = runTest {
        val states = mutableListOf<FirmwareUpdateState>()

        val artifact =
            createManager("xAA:BB:CC:DD:EE:FF").upgradeBootloaderOverBle(
                FirmwareRelease(id = "v2.8.3.771efca", zipUrl = "https://example.com/fw.zip"),
                nrf52Hardware,
                "AA:BB:CC:DD:EE:FF",
                bootloaderZip,
            ) {
                states += it
            }

        assertNull(artifact)
        assertIs<FirmwareUpdateState.Error>(states.last())
        verifySuspend(mode = VerifyMode.not) { radioController.setDeviceAddress(any()) }
    }

    // ── An unreadable package ───────────────────────────────────────────────

    private suspend fun startWithUnreadablePackage(failure: Exception): List<FirmwareUpdateState> {
        everySuspend { fileHandler.extractZipEntries(any()) } throws failure
        val states = mutableListOf<FirmwareUpdateState>()
        createManager("xAA:BB:CC:DD:EE:FF")
            .startUpdate(
                FirmwareRelease(),
                nrf52Hardware,
                "AA:BB:CC:DD:EE:FF",
                states::add,
                CommonUri.parse("file:///tmp/f.zip"),
            )
        return states
    }

    @Test
    fun `an extraction that rejects the archive wrote nothing`() = runTest {
        val states = startWithUnreadablePackage(IllegalArgumentException("entry too large"))
        assertTrue(states.filterIsInstance<FirmwareUpdateState.Error>().single().nothingWritten)
        verifySuspend(mode = VerifyMode.not) { radioController.setDeviceAddress(any()) }
    }

    @Test
    fun `an extraction that fails on a corrupt archive wrote nothing`() = runTest {
        val states = startWithUnreadablePackage(Exception("invalid entry"))
        assertTrue(states.filterIsInstance<FirmwareUpdateState.Error>().single().nothingWritten)
        verifySuspend(mode = VerifyMode.not) { radioController.setDeviceAddress(any()) }
    }

    @Test
    fun `an ESP32 image missing from the release wrote nothing`() = runTest {
        val states = mutableListOf<FirmwareUpdateState>()

        createManager("xAA:BB:CC:DD:EE:FF")
            .startUpdate(
                FirmwareRelease(id = "v2.8.3.771efca", zipUrl = "https://example.com/fw.zip"),
                esp32Hardware,
                "AA:BB:CC:DD:EE:FF",
                states::add,
                firmwareUri = null,
            )

        assertTrue(states.filterIsInstance<FirmwareUpdateState.Error>().single().nothingWritten)
        verifySuspend(mode = VerifyMode.not) { radioController.setDeviceAddress(any()) }
    }

    @Test
    fun `an ESP32 file that cannot be read is still handed back for cleanup`() = runTest {
        val imported = FirmwareArtifact(uri = CommonUri.parse("file:///tmp/firmware.bin"), isTemporary = true)
        everySuspend { fileHandler.importFromUri(any()) } returns imported
        everySuspend { fileHandler.readBytes(any()) } throws IllegalStateException("unreadable")

        val artifact =
            createManager("xAA:BB:CC:DD:EE:FF")
                .startUpdate(
                    FirmwareRelease(),
                    esp32Hardware,
                    "AA:BB:CC:DD:EE:FF",
                    {},
                    CommonUri.parse("content://firmware.bin"),
                )

        assertEquals(imported, artifact)
    }

    @Test
    fun `an ESP32 update is active in its handler and idle while the image is obtained`() = runTest {
        val status = FirmwareUpdateStatusRepository()
        val whileObtaining = mutableListOf<Boolean>()
        val atHandlerEntry = mutableListOf<FirmwareUpdateStatus>()
        everySuspend { fileHandler.importFromUri(any()) } calls
            {
                whileObtaining += status.status.value.isOtaUpdateActive
                FirmwareArtifact(uri = CommonUri.parse("file:///tmp/firmware.bin"), isTemporary = true)
            }
        everySuspend { fileHandler.readBytes(any()) } returns byteArrayOf(1, 2, 3)

        esp32Manager(status) { atHandlerEntry += status.status.value }
            .startUpdate(FirmwareRelease(), esp32Hardware, "AA:BB:CC:DD:EE:FF", {}, CommonUri.parse("content://f.bin"))

        assertEquals(listOf(false), whileObtaining)
        assertEquals(listOf(FirmwareUpdateStatus(isOtaUpdateActive = true)), atHandlerEntry)
        assertEquals(FirmwareUpdateStatus(), status.status.value)
    }

    @Test
    fun `a cancelled ESP32 update clears the OTA update flag`() = runTest {
        val status = FirmwareUpdateStatusRepository()
        everySuspend { fileHandler.importFromUri(any()) } returns
            FirmwareArtifact(uri = CommonUri.parse("file:///tmp/firmware.bin"), isTemporary = true)
        everySuspend { fileHandler.readBytes(any()) } returns byteArrayOf(1, 2, 3)
        val manager = esp32Manager(status) { throw CancellationException("cancelled") }

        assertFailsWith<CancellationException> {
            manager.startUpdate(
                FirmwareRelease(),
                esp32Hardware,
                "AA:BB:CC:DD:EE:FF",
                {},
                CommonUri.parse("content://f.bin"),
            )
        }

        assertEquals(FirmwareUpdateStatus(), status.status.value)
    }

    private fun esp32Manager(
        status: FirmwareUpdateStatusRepository,
        atPreflight: suspend () -> Unit,
    ): DefaultFirmwareUpdateManager {
        val link =
            object : MeshLink by RadioMeshLink(radioController, nodeRepository, status) {
                override suspend fun <T> withOtaPreflight(block: suspend () -> T): T {
                    atPreflight()
                    error("preflight stopped")
                }
            }
        val handler =
            Esp32OtaUpdateHandler(
                meshLink = link,
                environment = DefaultEsp32OtaUpdateEnvironment(LogSink.Silent, Dispatchers.Default),
                bleScanner = bleScanner,
                bleConnectionFactory = bleConnectionFactory,
                ioDispatcher = Dispatchers.Default,
                defaultDispatcher = dispatchers.default,
                log = LogSink.Silent,
            )
        val radioPrefs: RadioPrefs =
            mock(MockMode.autofill) { every { devAddr } returns MutableStateFlow("xAA:BB:CC:DD:EE:FF") }
        return DefaultFirmwareUpdateManager(
            radioPrefs = radioPrefs,
            secureDfuHandler = secureDfuHandler,
            usbUpdateHandler = usbUpdateHandler,
            esp32OtaUpdateHandler = handler,
            imageObtainer = FirmwareImageObtainer(firmwareRetriever, fileHandler, LogSink.Silent),
            radioOperationLock = RadioOperationLock(),
            firmwareUpdateStatusRepository = status,
        )
    }
}
