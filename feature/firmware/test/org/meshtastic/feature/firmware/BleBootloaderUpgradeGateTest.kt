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

import kotlinx.serialization.json.Json
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.model.MaintenanceUf2Manifest
import org.meshtastic.core.model.OtafixBleDfuEntry
import org.meshtastic.core.model.SoftDeviceVariant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BleBootloaderUpgradeGateTest {

    private val lenientJson = Json { ignoreUnknownKeys = true }

    private val manifest =
        MaintenanceUf2Manifest(
            otafixReleaseTag = "2.6.0",
            otafixBase = "https://github.com/meshtastic/nRF52_Bootloader/releases/download/2.6.0",
            otafixBleDfuByTarget =
            mapOf(
                "rak4631" to
                    OtafixBleDfuEntry(
                        otafixBoardSlug = "wiscore_rak4631_board",
                        softDevice = "6.1.1",
                        bleModel = "WisBlock RAK4631",
                        sha256 = "6241730ee6c376ea5907d7cd0a672455528129379baf72936ed395fe64446cbf",
                    ),
                "rak_wismeshtag" to
                    OtafixBleDfuEntry(
                        otafixBoardSlug = "wismesh_tag",
                        softDevice = "6.1.1",
                        bleModel = "WisMesh Tag",
                        stockBleModels = listOf("WisBlock RAK4631"),
                        sha256 = "fc6f41b43bf46cadcc69c6a98986e289b56d128e72bffea9dd6c11c240c8d3f4",
                    ),
                "seeed_solar_node" to
                    OtafixBleDfuEntry(
                        otafixBoardSlug = "sensecap_solar_p1",
                        softDevice = "7.3.0",
                        bleModel = "SenseCAP Solar Node P1",
                        stockBleModels = listOf("XIAO nRF52840"),
                        sha256 = "69836631226dfd494304834b46ae737520f240b03872faaa3b8e3eb7ed4906d7",
                    ),
            ),
        )

    private val stable = FirmwareRelease(id = "v2.8.6.a1b2c3d", releaseType = FirmwareReleaseType.STABLE)
    private val alpha = FirmwareRelease(id = "v2.8.7.e4f5a6b", releaseType = FirmwareReleaseType.ALPHA)
    private val nightly = FirmwareRelease(id = "v2.8.8.c7d8e9f", releaseType = FirmwareReleaseType.NIGHTLY)

    private val rak4631 =
        DeviceHardware(
            hwModelSlug = "RAK4631",
            platformioTarget = "rak4631",
            architecture = "nrf52840",
            softDeviceVariant = SoftDeviceVariant.S140_6_1_1,
        )

    private val latest = KotlinVersion(2, 6, 0)

    private fun gate(
        bootloader: BootloaderStatus?,
        hardware: DeviceHardware = rak4631,
        method: FirmwareUpdateMethod = FirmwareUpdateMethod.Ble,
        reinstall: FirmwareRelease? = stable,
    ) = bleBootloaderUpgradeFor(manifest, hardware, method, reinstall, bootloader)

    @Test
    fun offersThePinnedPackageForAnOlderBootloader() {
        val offer = assertNotNull(gate(BootloaderStatus(InstalledBootloader.Known(KotlinVersion(2, 5, 0)), latest)))
        assertEquals(stable, offer.reinstall)
        val zip = offer.asset
        assertEquals("wiscore_rak4631_board_bootloader-2.6.0_s140_6.1.1.zip", zip.fileName)
        assertEquals("${manifest.otafixBase}/${zip.fileName}", zip.url)
        assertEquals("WisBlock RAK4631", zip.bleModel)
        assertEquals(SoftDeviceVariant.S140_6_1_1, zip.softDevice)
    }

    @Test
    fun refusesAPackageBaseOffTheReleaseRepository() {
        listOf(
            "http://github.com/meshtastic/nRF52_Bootloader/releases/download/2.6.0",
            "https://example.invalid/nRF52_Bootloader/releases/download/2.6.0",
            "https://github.com@example.invalid/meshtastic/nRF52_Bootloader/releases/download/2.6.0",
        )
            .forEach { base ->
                assertNull(
                    bootloaderDfuZipFor(manifest.copy(otafixBase = base), "rak4631", null),
                    "package resolved for base '$base'",
                )
            }
    }

    @Test
    fun offersForTheSharedLegacyVersion() {
        assertNotNull(gate(BootloaderStatus(InstalledBootloader.OlderThanFirstNumbered, latest)))
    }

    @Test
    fun offeredWhenTheDeviceReportsNoBootloaderVersion() {
        // Firmware before the field reports none; the bootloader's own DIS version decides in DFU mode.
        assertNotNull(gate(null))
    }

    @Test
    fun hiddenWhenTheBootloaderIsCurrent() {
        assertNull(gate(BootloaderStatus(InstalledBootloader.Known(latest), latest)))
        assertNull(gate(BootloaderStatus(InstalledBootloader.Known(KotlinVersion(2, 7, 0)), latest)))
    }

    @Test
    fun hiddenWhenTheLatestTagHasNoOrder() {
        assertNull(gate(BootloaderStatus(InstalledBootloader.Known(KotlinVersion(2, 5, 0)), latest = null)))
    }

    @Test
    fun hiddenOffBleWithoutAReleaseOrOffNrf52() {
        val older = BootloaderStatus(InstalledBootloader.OlderThanFirstNumbered, latest)
        assertNull(gate(older, method = FirmwareUpdateMethod.Usb))
        assertNull(gate(older, reinstall = null))
        assertNull(gate(older, hardware = rak4631.copy(architecture = "esp32-s3")))
    }

    @Test
    fun hiddenForAnUnmappedTarget() {
        val older = BootloaderStatus(InstalledBootloader.OlderThanFirstNumbered, latest)
        assertNull(gate(older, hardware = rak4631.copy(platformioTarget = "t-echo")))
    }

    @Test
    fun refusesWhenTheQuirksSoftDeviceDisagreesWithThePackage() {
        val older = BootloaderStatus(InstalledBootloader.OlderThanFirstNumbered, latest)
        assertNull(gate(older, hardware = rak4631.copy(softDeviceVariant = SoftDeviceVariant.S140_7_3_0)))
    }

    @Test
    fun refusesAnUnknownSoftDeviceOrAnUnsafeSlug() {
        val row = manifest.otafixBleDfuByTarget.getValue("rak4631")
        val badSd = manifest.copy(otafixBleDfuByTarget = mapOf("rak4631" to row.copy(softDevice = "8.0.0")))
        assertNull(bootloaderDfuZipFor(badSd, "rak4631", null))
        val badSlug = manifest.copy(otafixBleDfuByTarget = mapOf("rak4631" to row.copy(otafixBoardSlug = "../x")))
        assertNull(bootloaderDfuZipFor(badSlug, "rak4631", null))
    }

    @Test
    fun manifestsWithoutBlePackagesStillParseAndOfferNothing() {
        val json = Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString<MaintenanceUf2Manifest>("""{"otafixReleaseTag":"2.6.0","otafixBase":"b"}""")
        assertEquals(emptyMap(), old.otafixBleDfuByTarget)
        assertNull(bootloaderDfuZipFor(old, "rak4631", null))

        val current =
            json.decodeFromString<MaintenanceUf2Manifest>(
                """
                {"otafixReleaseTag":"2.6.0","otafixBase":"b","otafixBleDfuByTarget":{"rak4631":{
                "otafixBoardSlug":"wiscore_rak4631_board","softDevice":"6.1.1","bleModel":"WisBlock RAK4631",
                "sha256":"6241730ee6c376ea5907d7cd0a672455528129379baf72936ed395fe64446cbf"}}}
                """
                    .trimIndent(),
            )
        assertEquals(
            mapOf("rak4631" to manifest.otafixBleDfuByTarget.getValue("rak4631")),
            current.otafixBleDfuByTarget,
        )
    }

    @Test
    fun aPackageNamesItsBoardAndSoftDeviceAsTheBootloaderTarget() {
        val zip = assertNotNull(bootloaderDfuZipFor(manifest, "rak4631", null))

        val target = zip.toBootloaderTarget()

        assertEquals("WisBlock RAK4631", target.bleModel)
        assertEquals(setOf("WisBlock RAK4631"), target.acceptedModels)
        assertEquals("6.1.1", target.softDevice)
        assertEquals("2.6.0", target.version)
        assertEquals(KotlinVersion(2, 6, 0), target.plainVersion)
    }

    @Test
    fun aWisMeshTagPackageTakesTheStockRak4631BootloaderOnTheSameSoftDevice() {
        val tag = assertNotNull(bootloaderDfuZipFor(manifest, "rak_wismeshtag", null)).toBootloaderTarget()

        assertEquals("WisMesh Tag", tag.bleModel)
        assertEquals(setOf("WisBlock RAK4631", "WisMesh Tag"), tag.acceptedModels)
        assertFalse("T-Echo v1.0" in tag.acceptedModels)
    }

    @Test
    fun stockModelsComeFromTheManifestRow() {
        // Shape served by meshtastic/api `data/maintenanceUf2.json`.
        val served =
            lenientJson.decodeFromString<MaintenanceUf2Manifest>(
                """
                {"otafixReleaseTag":"2.6.0",
                "otafixBase":"https://github.com/meshtastic/nRF52_Bootloader/releases/download/2.6.0",
                "otafixBleDfuByTarget":{"rak_wismeshtag":{"otafixBoardSlug":"wismesh_tag","softDevice":"6.1.1",
                "bleModel":"WisMesh Tag","stockBleModels":[" WisBlock RAK4631 ",""],
                "sha256":"fc6f41b43bf46cadcc69c6a98986e289b56d128e72bffea9dd6c11c240c8d3f4"}}}
                """
                    .trimIndent(),
            )

        val tag = assertNotNull(bootloaderDfuZipFor(served, "rak_wismeshtag", null)).toBootloaderTarget()

        assertEquals(setOf("WisBlock RAK4631", "WisMesh Tag"), tag.acceptedModels)
    }

    @Test
    fun aSolarNodePackageTakesTheStockXiaoBootloaderOnTheSameSoftDevice() {
        // BLEDIS_MODEL of nRF52_Bootloader's xiao_nrf52840_ble and sensecap_solar_p1 boards, both SoftDevice 7.3.0.
        val solar = assertNotNull(bootloaderDfuZipFor(manifest, "seeed_solar_node", null)).toBootloaderTarget()

        assertEquals(setOf("XIAO nRF52840", "SenseCAP Solar Node P1"), solar.acceptedModels)
        assertFalse("XIAO nRF52840 Sense" in solar.acceptedModels)
    }

    @Test
    fun reinstallsTheRunningReleaseWhenAChannelListsIt() {
        assertEquals(alpha, bleBootloaderReinstall("2.8.7.e4f5a6b", stable, alpha, nightly = null))
        assertEquals(nightly, bleBootloaderReinstall("2.8.8.c7d8e9f", stable, alpha, nightly))
    }

    @Test
    fun otherwiseReinstallsTheNewestStableOrAlphaThatIsNotOlder() {
        assertEquals(stable, bleBootloaderReinstall("2.8.5.0000000", stable, alpha, nightly))
        assertEquals(stable, bleBootloaderReinstall("2.8.6.ffffff0", stable, alpha, nightly))
        assertEquals(alpha, bleBootloaderReinstall("2.8.7.1234567", stable, alpha, nightly))
        // Never a nightly the radio isn't running, and never older firmware than it runs.
        assertNull(bleBootloaderReinstall("2.8.8.1234567", stable, alpha, nightly))
        assertEquals(stable, bleBootloaderReinstall(null, stable, alpha, nightly))
    }

    // ── Advice when a Bluetooth update never reaches update mode ────────────────────────────────────

    private fun advice(
        installed: InstalledBootloader?,
        hardware: DeviceHardware = rak4631,
        method: FirmwareUpdateMethod = FirmwareUpdateMethod.Ble,
    ) = bleBootloaderAdviceFor(
        manifest.copy(otafixSupportedTargets = listOf("rak4631")),
        hardware,
        method,
        installed?.let { BootloaderStatus(it, latest) },
    )

    private fun known(major: Int, minor: Int, patch: Int) =
        InstalledBootloader.Known(KotlinVersion(major, minor, patch))

    @Test
    fun adviceCoversAnUnreportedBootloaderAndEveryOneBefore260() {
        // meshtastic/design#186: advise when the bootloader is unreported or older than 2.6.0.
        assertTrue(advice(null))
        assertTrue(advice(InstalledBootloader.OlderThanFirstNumbered))
        assertTrue(advice(known(2, 5, 9)))
        assertFalse(advice(known(2, 6, 0)))
        assertFalse(advice(known(2, 6, 1)))
    }

    @Test
    fun adviceOnlyForAnNrf52OnBleWithABootloaderBuild() {
        assertFalse(advice(null, method = FirmwareUpdateMethod.Usb))
        assertFalse(advice(null, hardware = rak4631.copy(architecture = "esp32-s3")))
        assertFalse(advice(null, hardware = rak4631.copy(platformioTarget = "t-echo")))
    }
}
