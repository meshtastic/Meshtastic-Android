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
package org.meshtastic.feature.firmware.link

import kotlinx.coroutines.CoroutineDispatcher
import org.meshtastic.core.ble.BleLoggingConfig
import org.meshtastic.feature.firmware.ota.link.FirmwareLink
import org.meshtastic.sdk.LogSink

/**
 * The app's Bluetooth LE link for firmware updates: Kable where the platform has Bluetooth update, else a link that
 * refuses.
 */
internal expect fun createKableFirmwareLink(
    bleLogging: BleLoggingConfig,
    ioDispatcher: CoroutineDispatcher,
    log: LogSink,
): FirmwareLink
