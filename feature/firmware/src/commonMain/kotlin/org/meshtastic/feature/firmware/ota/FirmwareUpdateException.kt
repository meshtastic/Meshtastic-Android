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

/** A failed firmware update over the ESP32 unified OTA protocol or Nordic DFU. */
open class FirmwareUpdateException internal constructor(message: String, cause: Throwable? = null) :
    Exception(message, cause) {
    /** True when the device's flash was not touched, so the run owes no recovery. */
    open val nothingWritten: Boolean
        get() = false
}
