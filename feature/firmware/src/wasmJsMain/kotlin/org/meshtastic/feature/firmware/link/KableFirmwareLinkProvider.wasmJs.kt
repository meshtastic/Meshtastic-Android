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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.meshtastic.core.ble.BleLoggingConfig
import org.meshtastic.feature.firmware.ota.link.FirmwareLink
import org.meshtastic.feature.firmware.ota.link.LinkConnection
import org.meshtastic.feature.firmware.ota.link.LinkPeripheral
import org.meshtastic.sdk.LogSink
import kotlin.time.Duration
import kotlin.uuid.Uuid

// The browser has no Bluetooth firmware update (bluetoothFirmwareUpdateSupported is false), so nothing reaches this
// link.
internal actual fun createKableFirmwareLink(
    bleLogging: BleLoggingConfig,
    ioDispatcher: CoroutineDispatcher,
    log: LogSink,
): FirmwareLink = object : FirmwareLink {
    override fun scan(serviceUuid: Uuid, timeout: Duration): Flow<LinkPeripheral> = flow {
        error("Bluetooth firmware update is not available in the browser")
    }

    override fun open(scope: CoroutineScope, tag: String): LinkConnection =
        error("Bluetooth firmware update is not available in the browser")
}
