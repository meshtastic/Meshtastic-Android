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

import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.PlatformAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals

/** Records the actions and logs sent, in order. */
internal class RecordingAnalytics : PlatformAnalytics {
    val actions = mutableListOf<Pair<String, Map<String, Any>>>()
    val logs = mutableListOf<Triple<String, Boolean, Map<String, Any>>>()

    fun action(name: String): Map<String, Any> = actions.single { it.first == name }.second

    fun named(vararg names: String) = actions.map { it.first }.filter { it in names }

    override fun trackAction(name: String, attributes: Map<String, Any>) {
        actions += name to attributes
    }

    override fun trackLog(message: String, warning: Boolean, attributes: Map<String, Any>) {
        logs += Triple(message, warning, attributes)
    }

    override fun track(event: String, vararg properties: DataPair) = Unit

    override fun setDeviceAttributes(firmwareVersion: String, model: String) = Unit

    override val isPlatformServicesAvailable: Boolean = true
}

class FlashAttemptTest {
    private val analytics = RecordingAnalytics()
    private val hardware =
        DeviceHardware(
            hwModel = 9,
            hwModelSlug = "RAK4631",
            platformioTarget = "rak4631",
            architecture = "nrf52840",
            supportLevel = 1,
        )

    private fun start(method: FlashMethod = FlashMethod.NrfDfu) = FlashAttempt.start(
        analytics,
        method,
        hardware,
        releaseId = "v2.7.26.54e0d8d",
        channel = FirmwareReleaseType.ALPHA,
        cleanInstall = false,
    )

    @Test
    fun `flash_start carries the radio and release attributes the flasher names`() {
        start()

        assertEquals(
            mapOf(
                "hw_model" to 9,
                "hw_model_slug" to "RAK4631",
                "platformio_target" to "rak4631",
                "architecture" to "nrf52840",
                "support_level" to 1,
                "firmware_version" to "v2.7.26.54e0d8d",
                "firmware_channel" to "alpha",
                "method" to "nrf-dfu",
                "clean_install" to false,
            ),
            analytics.action("flash_start"),
        )
    }

    @Test
    fun `a drive write succeeds as a download with the legacy action and log`() {
        start(FlashMethod.Uf2).succeeded()

        assertEquals("download", analytics.action("flash_success")["outcome_source"])
        assertEquals("uf2", analytics.action("firmware_flash")["method"])
        val (message, warning, attributes) = analytics.logs.single()
        assertEquals("Firmware flash completed", message)
        assertEquals(false, warning)
        assertEquals("firmware_flash", attributes["event_type"])
    }

    @Test
    fun `a failure reports its class with the message cut to 200 characters at the progress reached`() {
        val attempt = start()
        attempt.recordProgress(0.426f)
        attempt.failed("firmware_update_ota_unsupported_reason", "x".repeat(250))

        val error = analytics.action("flash_error")
        assertEquals("flash_failed", error["error_kind"])
        assertEquals("firmware_update_ota_unsupported_reason", error["error_class"])
        assertEquals(200, (error["error_message"] as String).length)
        assertEquals(43, error["flash_percent_done"])
        val (message, warning, attributes) = analytics.logs.single()
        assertEquals("Firmware flash failed", message)
        assertEquals(true, warning)
        assertEquals("flash_error", attributes["event_type"])
    }

    @Test
    fun `only the first outcome of an attempt is reported`() {
        val attempt = start()
        attempt.cancelled()
        attempt.failed("firmware_update_failed")
        attempt.succeeded()

        assertEquals(listOf("flash_error"), analytics.named("flash_error", "flash_success"))
        assertEquals("user_cancelled", analytics.action("flash_error")["error_kind"])
    }

    @Test
    fun `a retry is a new attempt that reads its drive again`() {
        val attempt = start(FlashMethod.NrfBootloader)
        attempt.addDetail(KEY_BOARD_ID, "nRF52840-Feather-revB")
        attempt.addDetail(KEY_BOOTLOADER_VERSION, "0.9.2-OTAFIX2.1")
        attempt.addDetail(KEY_UF2_FILE, "update-feather_nrf52840_express-0.9.2.uf2")
        attempt.failed("firmware_update_failed")

        val retry = attempt.next(FlashMethod.Uf2)
        retry.succeeded()

        val starts = analytics.actions.filter { it.first == "flash_start" }.map { it.second }
        assertEquals(2, starts.size)
        assertEquals(null, starts[1][KEY_BOARD_ID])
        val success = analytics.action("flash_success")
        assertEquals(null, success[KEY_BOARD_ID])
        assertEquals(null, success[KEY_BOOTLOADER_VERSION])
        assertEquals(null, success[KEY_UF2_FILE])
    }
}
