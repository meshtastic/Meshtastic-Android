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
package org.meshtastic.feature.firmware.ota.dfu

import dev.mokkery.MockMode
import dev.mokkery.answering.calls
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.matcher.any
import dev.mokkery.mock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.testing.FakeBleConnection
import org.meshtastic.core.testing.FakeBleConnectionFactory
import org.meshtastic.core.testing.FakeBleDevice
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioController
import org.meshtastic.feature.firmware.BootloaderDfuZip
import org.meshtastic.feature.firmware.FirmwareUpdateState
import org.meshtastic.feature.firmware.RadioMeshLink
import org.meshtastic.feature.firmware.UpdateStateMapper
import org.meshtastic.feature.firmware.ota.BleScanTimings
import org.meshtastic.feature.firmware.ota.DfuSessionTimings
import org.meshtastic.feature.firmware.ota.FirmwareUpdateTimings
import org.meshtastic.feature.firmware.ota.SecureDfuTimings
import org.meshtastic.feature.firmware.ota.UpdateEvent
import org.meshtastic.feature.firmware.ota.UpdateFailure
import org.meshtastic.feature.firmware.toBootloaderTarget
import org.meshtastic.feature.firmware.toErrorState
import org.meshtastic.sdk.LogSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A bootloader upgrade refused before any write reports `nothingWritten`, so its recovery record is retired. */
class SecureDfuHandlerTest {

    private val dispatchers =
        CoroutineDispatchers(
            io = Dispatchers.Unconfined,
            main = Dispatchers.Unconfined,
            default = Dispatchers.Unconfined,
        )

    private fun upgradeAgainstSecureBootloader(
        resetConnects: Boolean,
        radio: FakeRadioController,
        connection: FakeBleConnection = FakeBleConnection(),
    ): List<FirmwareUpdateState> {
        val target = "AA:BB:CC:DD:EE:FF"
        val appManifest = """{"manifest":{"application":{"bin_file":"app.bin","dat_file":"app.dat"}}}"""
        val bootloaderManifest =
            """{"manifest":{"softdevice_bootloader":{"bin_file":"sd_bl.bin","dat_file":"sd_bl.dat",""" +
                """"bl_size":4,"sd_size":6}}}"""
        val asset =
            BootloaderDfuZip(
                url = "https://example.com/bl.zip",
                fileName = "bl.zip",
                sha256 = "00",
                version = "2.6.0",
                softDevice = SoftDeviceVariant.S140_6_1_1,
                bleModel = "model",
            )
        val images =
            BootloaderUpgradeImages(
                bootloader =
                parseBootloaderDfuZipEntries(
                    mapOf(
                        "manifest.json" to bootloaderManifest.encodeToByteArray(),
                        "sd_bl.bin" to ByteArray(10),
                        "sd_bl.dat" to ByteArray(14),
                    ),
                ),
                application =
                parseDfuZipEntries(
                    mapOf(
                        "manifest.json" to appManifest.encodeToByteArray(),
                        "app.bin" to ByteArray(3),
                        "app.dat" to ByteArray(2),
                    ),
                    LogSink.Silent,
                ),
            )
        // Only the Secure DFU service is advertised, so detection observes a Secure bootloader.
        val scanner: BleScanner = mock(MockMode.autofill)
        var secureScans = 0
        every { scanner.scan(any(), any(), any()) } calls
            {
                val advertised = it.args[1] == SecureDfuUuids.SERVICE && (resetConnects || secureScans++ == 0)
                if (advertised) flowOf(FakeBleDevice(target)) else emptyFlow()
            }
        val handler =
            SecureDfuHandler(
                meshLink = RadioMeshLink(radio, FakeNodeRepository(), FirmwareUpdateStatusRepository()),
                bleScanner = scanner,
                bleConnectionFactory = FakeBleConnectionFactory(connection),
                ioDispatcher = Dispatchers.Default,
                defaultDispatcher = dispatchers.default,
                log = LogSink.Silent,
            )
        val states = mutableListOf<FirmwareUpdateState>()

        runBlocking {
            handler.update(
                DfuJob.BootloaderUpgrade(images, asset.toBootloaderTarget()),
                target,
                UpdateStateMapper(states::add)::onEvent,
            )
        }
        return states
    }

    @Test
    fun `a bootloader that speaks Secure DFU is reset and refuses the package with nothing written`() {
        val radio = FakeRadioController()
        val connection = FakeBleConnection()
        val states = upgradeAgainstSecureBootloader(resetConnects = true, radio = radio, connection = connection)

        assertTrue(
            connection.service.writes.any { it.data.contentEquals(byteArrayOf(DfuOpcode.ABORT)) },
            "the RESET was written to the control point",
        )
        val error = states.filterIsInstance<FirmwareUpdateState.Error>().single()
        assertTrue(error.nothingWritten)
        assertEquals(DfuException.BootloaderNotLegacy().toErrorState(), error)
        assertEquals("n", radio.lastSetDeviceAddress, "the buttonless trigger already released the app link")
    }

    @Test
    fun `a Secure DFU bootloader whose RESET write fails keeps its recovery record`() {
        val connection = FakeBleConnection().apply { service.writeException = IllegalStateException("write failed") }
        val states =
            upgradeAgainstSecureBootloader(resetConnects = true, radio = FakeRadioController(), connection = connection)

        assertFalse(states.filterIsInstance<FirmwareUpdateState.Error>().single().nothingWritten)
    }

    @Test
    fun `a Secure DFU bootloader that cannot be reset keeps its recovery record`() {
        val radio = FakeRadioController()
        val states = upgradeAgainstSecureBootloader(resetConnects = false, radio = radio)

        assertFalse(states.filterIsInstance<FirmwareUpdateState.Error>().single().nothingWritten)
    }

    // ── Legacy bootloader (the only kind a bootloader upgrade writes to) ─────────────────────────────

    private val fastTimings = fastTimings()

    private fun fastTimings(preStartBudget: Duration = DfuSessionTimings().preStartBudget) = FirmwareUpdateTimings(
        scan = BleScanTimings(retryCount = 1, retryDelay = Duration.ZERO, timeout = 1.seconds),
        secureDfu = SecureDfuTimings(buttonlessResponseTimeout = 100.milliseconds),
        dfuSession =
        DfuSessionTimings(
            gattReleaseDelay = Duration.ZERO,
            rebootWait = Duration.ZERO,
            connectRetryDelay = Duration.ZERO,
            detectScanTimeout = 1.seconds,
            sessionRetryDelay = Duration.ZERO,
            resetPrimeRebootWait = Duration.ZERO,
            cancelResetTimeout = 3.seconds,
            preStartBudget = preStartBudget,
        ),
    )

    private val target = "AA:BB:CC:DD:EE:FF"

    private val asset =
        BootloaderDfuZip(
            url = "https://example.com/bl.zip",
            fileName = "bl.zip",
            sha256 = "00",
            version = "2.6.0",
            softDevice = SoftDeviceVariant.S140_6_1_1,
            bleModel = "WisBlock RAK4631",
        )

    private val images =
        BootloaderUpgradeImages(
            bootloader =
            parseBootloaderDfuZipEntries(
                mapOf(
                    "manifest.json" to
                        (
                            """{"manifest":{"softdevice_bootloader":{"bin_file":"sd_bl.bin","dat_file":"sd_bl.dat",""" +
                                """"bl_size":4,"sd_size":6}}}"""
                            )
                            .encodeToByteArray(),
                    "sd_bl.bin" to ByteArray(10),
                    "sd_bl.dat" to ByteArray(14),
                ),
            ),
            application =
            parseDfuZipEntries(
                mapOf(
                    "manifest.json" to
                        """{"manifest":{"application":{"bin_file":"app.bin","dat_file":"app.dat"}}}"""
                            .encodeToByteArray(),
                    "app.bin" to ByteArray(3),
                    "app.dat" to ByteArray(2),
                ),
                LogSink.Silent,
            ),
        )

    private fun legacyHandler(
        scanner: BleScanner,
        connection: FakeBleConnection,
        timings: FirmwareUpdateTimings = fastTimings,
    ) = SecureDfuHandler(
        meshLink = RadioMeshLink(FakeRadioController(), FakeNodeRepository(), FirmwareUpdateStatusRepository()),
        bleScanner = scanner,
        bleConnectionFactory = FakeBleConnectionFactory(connection),
        ioDispatcher = Dispatchers.Default,
        defaultDispatcher = dispatchers.default,
        timings = timings,
        log = LogSink.Silent,
    )

    private fun legacyBootloaderScanner(): BleScanner = mock<BleScanner>(MockMode.autofill).also { scanner ->
        every { scanner.scan(any(), any(), any()) } calls
            {
                if (it.args[1] == LegacyDfuUuids.SERVICE) flowOf(FakeBleDevice(target)) else emptyFlow()
            }
    }

    private fun upgradeAgainstLegacyBootloader(
        model: String,
        firmwareRevision: String,
        connection: FakeBleConnection = FakeBleConnection(),
    ): List<FirmwareUpdateState> {
        connection.service.enqueueRead(MODEL_NUMBER_UUID, model.encodeToByteArray())
        connection.service.enqueueRead(FIRMWARE_REVISION_UUID, firmwareRevision.encodeToByteArray())
        val states = mutableListOf<FirmwareUpdateState>()
        runBlocking {
            legacyHandler(legacyBootloaderScanner(), connection)
                .update(
                    DfuJob.BootloaderUpgrade(images, asset.toBootloaderTarget()),
                    target,
                    UpdateStateMapper(states::add)::onEvent,
                )
        }
        return states
    }

    private fun FakeBleConnection.controlPointOpcodes(): List<Byte> =
        service.writes.filter { it.characteristic.uuid == LegacyDfuUuids.CONTROL_POINT }.map { it.data.first() }

    @Test
    fun `a bootloader already on the package version is reset with nothing written`() {
        val connection = FakeBleConnection()
        val states = upgradeAgainstLegacyBootloader("WisBlock RAK4631", "2.6.0 s140 6.1.1", connection)

        val error = states.filterIsInstance<FirmwareUpdateState.Error>().single()
        assertEquals(
            UpdateEvent.Failed(UpdateFailure.BootloaderAlreadyCurrent("2.6.0"), nothingWritten = true).toErrorState(),
            error,
        )
        assertEquals(listOf(LegacyDfuOpcode.RESET), connection.controlPointOpcodes())
    }

    @Test
    fun `a refused bootloader whose RESET write fails keeps its recovery record`() {
        val connection = FakeBleConnection().apply { service.writeException = IllegalStateException("write failed") }
        val states = upgradeAgainstLegacyBootloader("WisMesh Tag", "2.5.0 s140 6.1.1", connection)

        val error = states.filterIsInstance<FirmwareUpdateState.Error>().single()
        assertFalse(error.nothingWritten, "the board may still be in its bootloader: $error")
    }

    private fun applicationFailure(
        scanner: BleScanner,
        connection: FakeBleConnection,
        timings: FirmwareUpdateTimings = fastTimings,
    ): FirmwareUpdateState.Error {
        val states = mutableListOf<FirmwareUpdateState>()
        runBlocking {
            legacyHandler(scanner, connection, timings)
                .update(DfuJob.Application(images.application), target, UpdateStateMapper(states::add)::onEvent)
        }
        return states.filterIsInstance<FirmwareUpdateState.Error>().single()
    }

    @Test
    fun `a radio that never shows up in update mode is reported as not in update mode`() {
        val scanner: BleScanner = mock(MockMode.autofill)
        every { scanner.scan(any(), any(), any()) } returns emptyFlow()

        assertTrue(applicationFailure(scanner, FakeBleConnection()).notInUpdateMode)
    }

    @Test
    fun `a radio out of reach before the trigger is not reported as not in update mode`() {
        val scanner: BleScanner = mock(MockMode.autofill)
        every { scanner.scan(any(), any(), any()) } returns emptyFlow()
        val connection = FakeBleConnection().apply { connectException = IllegalStateException("out of range") }

        assertFalse(applicationFailure(scanner, connection).notInUpdateMode)
    }

    @Test
    fun `a bootloader seen only while detecting is not reported as not in update mode`() {
        assertFalse(applicationFailure(bootloaderOnlyDetectionSees(), FakeBleConnection()).notInUpdateMode)
    }

    /** Detection's one Legacy scan finds the bootloader; every later scan, a session's, finds nothing. */
    private fun bootloaderOnlyDetectionSees(): BleScanner = mock<BleScanner>(MockMode.autofill).also { scanner ->
        var legacyScans = 0
        every { scanner.scan(any(), any(), any()) } calls
            {
                val found = it.args[1] == LegacyDfuUuids.SERVICE && legacyScans++ == 0
                if (found) flowOf(FakeBleDevice(target)) else emptyFlow()
            }
    }

    /** Detection's one Legacy scan finds nothing; every later Legacy scan, a session's, finds the bootloader. */
    private fun bootloaderOnlySessionsFind(): BleScanner = mock<BleScanner>(MockMode.autofill).also { scanner ->
        var legacyScans = 0
        every { scanner.scan(any(), any(), any()) } calls
            {
                val found = it.args[1] == LegacyDfuUuids.SERVICE && legacyScans++ > 0
                if (found) flowOf(FakeBleDevice(target)) else emptyFlow()
            }
    }

    @Test
    fun `a bootloader a session found but could not connect to is not reported as not in update mode`() {
        val connection = FakeBleConnection()
        connection.onDisconnect = { connection.connectException = IllegalStateException("connect refused") }

        assertFalse(applicationFailure(bootloaderOnlySessionsFind(), connection).notInUpdateMode)
    }

    @Test
    fun `a bootloader a session found as the start budget ran out is not reported as not in update mode`() {
        // The trigger subscribes; every later subscription, the session's, never settles, so the budget ends its
        // connect.
        val connection = FakeBleConnection()
        connection.onDisconnect = {
            connection.service.observeNeverSubscribeCharacteristics += LegacyDfuUuids.CONTROL_POINT
        }
        val timings = fastTimings(preStartBudget = 500.milliseconds)

        assertFalse(applicationFailure(bootloaderOnlySessionsFind(), connection, timings).notInUpdateMode)
    }

    @Test
    fun `a bootloader a session connected to is not reported as not in update mode`() {
        // The trigger's write lands; every write after it, the session's, fails once it has connected.
        val connection = FakeBleConnection()
        connection.onDisconnect = { connection.service.writeException = IllegalStateException("write failed") }

        assertFalse(applicationFailure(bootloaderOnlySessionsFind(), connection).notInUpdateMode)
    }

    @Test
    fun `a bootloader upgrade that never reaches update mode is not reported as not in update mode`() {
        val scanner: BleScanner = mock(MockMode.autofill)
        every { scanner.scan(any(), any(), any()) } returns emptyFlow()
        val events = mutableListOf<UpdateEvent>()
        runBlocking {
            legacyHandler(scanner, FakeBleConnection())
                .update(DfuJob.BootloaderUpgrade(images, asset.toBootloaderTarget()), target, events::add)
        }

        assertFalse(events.filterIsInstance<UpdateEvent.Failed>().single().notInUpdateMode)
    }

    @Test
    fun `a cancel before any bootloader session connects resets the bootloader`() {
        val connection = FakeBleConnection()
        val detecting = CompletableDeferred<Unit>()
        var legacyScans = 0
        val scanner: BleScanner = mock(MockMode.autofill)
        every { scanner.scan(any(), any(), any()) } calls
            {
                when {
                    it.args[1] != LegacyDfuUuids.SERVICE -> emptyFlow()

                    // Detection never sees the bootloader, so the cancel lands before a session connects.
                    legacyScans++ == 0 ->
                        flow {
                            detecting.complete(Unit)
                            awaitCancellation()
                        }

                    else -> flowOf(FakeBleDevice(target))
                }
            }

        runBlocking {
            val run = launch {
                legacyHandler(scanner, connection).update(DfuJob.Application(images.application), target) {}
            }
            detecting.await()
            run.cancelAndJoin()
        }

        assertEquals(listOf(LegacyDfuOpcode.RESET), connection.controlPointOpcodes())
    }

    @Test
    fun `a cancel before detection still resets a Secure bootloader after the Legacy attempt runs out`() {
        val connection = FakeBleConnection()
        val detecting = CompletableDeferred<Unit>()
        val scanner: BleScanner = mock(MockMode.autofill)
        every { scanner.scan(any(), any(), any()) } calls
            {
                if (it.args[1] == SecureDfuUuids.SERVICE) {
                    flowOf(FakeBleDevice(target))
                } else {
                    flow {
                        detecting.complete(Unit)
                        awaitCancellation()
                    }
                }
            }

        runBlocking {
            val run = launch {
                legacyHandler(scanner, connection).update(DfuJob.Application(images.application), target) {}
            }
            detecting.await()
            run.cancelAndJoin()
        }

        assertTrue(
            connection.service.writes.any { it.data.contentEquals(byteArrayOf(DfuOpcode.ABORT)) },
            "the Secure RESET was written once the Legacy reset gave up",
        )
    }
}
