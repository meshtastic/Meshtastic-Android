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

private val OTA_PATTERN = Regex("\\bOTA\\b", RegexOption.IGNORE_CASE)

/**
 * Whether firmware's reply to an OTA reboot request is an OTA status line ("Rebooting to BLE OTA", "Cannot start OTA:
 * ..."): "OTA" as a whole word, so "ROTATE" and "QUOTA" do not match.
 */
internal fun ClientNotification.isOtaStatusNotification(): Boolean =
    message.isNotBlank() && OTA_PATTERN.containsMatchIn(message)
