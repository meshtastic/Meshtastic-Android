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

import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import org.meshtastic.sdk.LogSink

/** Platform-specific instantiation of a Kable [Peripheral] for a device that has no advertisement. */
internal expect fun createKablePeripheral(address: String, builderAction: PeripheralBuilder.() -> Unit): Peripheral

/**
 * The negotiated maximum write payload length in bytes (ATT MTU minus its 3-byte header), or `null` if the platform has
 * not negotiated one. [atConnect] is Kable's `maximumWriteValueLengthForType`, read once after the last connect, for
 * platforms that only report it through that suspend call.
 */
internal expect fun Peripheral.negotiatedMaxWriteLength(atConnect: Int?): Int?

/**
 * Requests the smallest connection interval the platform offers; true when issued. A no-op returning false off Android.
 */
internal expect fun Peripheral.requestHighConnectionPriority(log: LogSink): Boolean

/**
 * Clears the platform's cached GATT service table, needed when a device reboots into a different GATT profile on the
 * same BLE MAC. True if the cache was invalidated; a no-op returning false off Android.
 */
internal expect fun Peripheral.refreshGattCache(log: LogSink): Boolean
