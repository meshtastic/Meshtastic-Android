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
package org.meshtastic.app.firmware

import kotlinx.serialization.json.Json
import org.meshtastic.core.model.NetworkDeviceHardware
import org.meshtastic.core.model.SoftDeviceVariant
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Guards each nRF52840 row's `softDevice` in the bundled `device_hardware.json`.
 *
 * This test is the reason the value can safely be fail-closed. A missing or unrecognized value does not break anything
 * at runtime — it silently makes factory erase unavailable for that device — so nothing else would ever notice. CI has
 * to be what notices, on the scheduled-updates PR that brings the new catalog in.
 *
 * It deliberately does **not** assert which variant each board uses, only that every board has one the app ships an
 * erase image for. The variant itself is verified at runtime against what the device reports on its UF2 drive, and a
 * disagreement refuses rather than guessing (see `resolveNrfEraseImage`).
 */
class SoftDeviceCoverageTest {

    /**
     * Targets with no firmware variant on `meshtastic/firmware` master, so no ldscript exists to derive a SoftDevice
     * from. The catalog serves them `softDevice: null`, a deliberate refusal. Remove an entry once its variant lands.
     */
    private val knownUnmapped = emptySet<String>()

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `every nrf52840 target carries a softdevice the app ships an erase image for`() {
        val unresolved =
            nrfHardware()
                .filter { it.platformioTarget !in knownUnmapped }
                .filter { SoftDeviceVariant.fromWire(it.softDevice) == null }
                .map { "${it.platformioTarget}=${it.softDevice}" }
        assertTrue(
            unresolved.isEmpty(),
            "nRF52840 targets with no usable SoftDevice: $unresolved. Factory erase is silently unavailable for " +
                "these. The value comes from meshtastic/firmware boards/<board>.json build.arduino.ldscript " +
                "(nrf52840_s140_v6.ld = 6.1.1, _v7.ld = 7.3.0) via meshtastic/api; fix it there, or add the target " +
                "to knownUnmapped with a reason.",
        )
    }

    @Test
    fun `mesh tracker x1 is mapped to 7_3_0, since the web flasher omits it`() {
        // hwModel 128 is nrf52840_s140_v7.ld (7.3.0) but is absent from the web flasher's sd7.3 allowlist, so that tool
        // serves it the 6.1.1 image. Pinned here so the app does not inherit the same gap.
        val rows = nrfHardware().filter { it.hwModel == MESH_TRACKER_X1_HW_MODEL }
        assertTrue(rows.isNotEmpty(), "MESH_TRACKER_X1 (128) must be in the catalog")
        rows.forEach { assertEquals(SoftDeviceVariant.S140_7_3_0, SoftDeviceVariant.fromWire(it.softDevice)) }
    }

    private fun nrfHardware(): List<NetworkDeviceHardware> =
        json.decodeFromString<List<NetworkDeviceHardware>>(asset("device_hardware.json").readText()).filter {
            it.architecture == NRF52840_ARCHITECTURE
        }

    private fun asset(name: String): File =
        listOf("src/main/assets/$name", "androidApp/src/main/assets/$name", "assets/$name")
            .map(::File)
            .firstOrNull(File::exists)
            ?: fail("Could not locate $name from working directory ${File(".").absolutePath}")

    private companion object {
        const val NRF52840_ARCHITECTURE = "nrf52840"
        const val MESH_TRACKER_X1_HW_MODEL = 128
    }
}
