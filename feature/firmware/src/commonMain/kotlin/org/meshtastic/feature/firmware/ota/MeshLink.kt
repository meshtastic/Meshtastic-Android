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

import kotlinx.coroutines.flow.Flow
import org.meshtastic.proto.ClientNotification

/** What a firmware update needs from the app's mesh connection to the radio. */
interface MeshLink {
    /**
     * The radio's client notifications, which carry its answer to an OTA request. Each collection sees only
     * notifications that arrive after it starts, so a retry that receives an identical message still sees it.
     */
    val notifications: Flow<ClientNotification>

    /** Asks the radio to reboot into its OTA loader for [mode]. A radio whose node number is unknown is not asked. */
    suspend fun requestOtaReboot(mode: Int, hash: ByteArray?)

    /**
     * Runs [block] while the host routes the radio's OTA status notifications to the update, so they are not shown as
     * ordinary notifications. The host stops routing when [block] ends, however it ends.
     */
    suspend fun <T> withOtaPreflight(block: suspend () -> T): T

    /** Drops the mesh connection without reconnecting, freeing the radio's BLE link for the update. */
    suspend fun release()
}
