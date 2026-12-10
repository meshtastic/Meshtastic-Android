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
package org.meshtastic.feature.firmware.ota

import org.meshtastic.proto.ClientNotification
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Messages from firmware's `AdminModule` OTA reboot handler ("Rebooting to %s OTA", "Cannot start OTA: ..."). */
class OtaStatusNotificationTest {

    private fun notification(text: String) = ClientNotification.Builder().also { it.message = text }.build()

    @Test
    fun `firmware OTA status messages match`() {
        listOf(
            "Rebooting to BLE OTA",
            "Rebooting to WiFi OTA",
            "Cannot start OTA: Invalid `ota_hash` provided.",
            "Cannot start OTA: Cannot find OTA Loader partition.",
        )
            .forEach { assertTrue(notification(it).isOtaStatusNotification(), it) }
    }

    @Test
    fun `OTA as a substring of another word and blank messages do not match`() {
        listOf("ROTATE credentials", "Quota exceeded", "Low battery", "").forEach {
            assertFalse(notification(it).isOtaStatusNotification(), it)
        }
    }
}
