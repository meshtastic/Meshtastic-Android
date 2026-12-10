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
package org.meshtastic.feature.firmware.ota.link.kable

/** The text of each disconnect reason; the engine logs it, so it stays what the platform-neutral reasons printed. */
internal object DisconnectReasons {
    const val UNKNOWN = "Unknown"
    const val LOCAL_DISCONNECT = "LocalDisconnect"
    const val REMOTE_DISCONNECT = "RemoteDisconnect"
    const val CONNECTION_FAILED = "ConnectionFailed"
    const val TIMEOUT = "Timeout"
    const val CANCELLED = "Cancelled"
    const val ENCRYPTION_FAILED = "EncryptionFailed"

    fun platformSpecific(code: Int) = "PlatformSpecific(code=$code)"
}
