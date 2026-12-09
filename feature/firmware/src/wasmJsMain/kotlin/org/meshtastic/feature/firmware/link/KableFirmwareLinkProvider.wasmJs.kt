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
import org.meshtastic.sdk.LogSink
import org.meshtastic.sdk.firmwareupdate.FirmwareUpdater
import org.meshtastic.sdk.firmwareupdate.createUnavailableFirmwareUpdater

// The browser has no Bluetooth firmware update (bluetoothFirmwareUpdateSupported is false), so nothing reaches this
// updater.
internal actual fun createAppFirmwareUpdater(
    bleLogging: BleLoggingConfig,
    ioDispatcher: CoroutineDispatcher,
    defaultDispatcher: CoroutineDispatcher,
    log: LogSink,
): FirmwareUpdater = createUnavailableFirmwareUpdater(ioDispatcher, defaultDispatcher, log)
