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
package org.meshtastic.core.ble

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Repository responsible for Bluetooth availability and bonding. */
interface BluetoothRepository {
    /** The current state of Bluetooth on the device. */
    val state: StateFlow<BluetoothState>

    /** False when the device has no Bluetooth LE hardware, so no BLE transport can ever work (e.g. Android XR). */
    val isSupported: Boolean
        get() = true

    /**
     * Whether the adapter is enabled right now, read from the platform rather than from the published [state]. A
     * platform that cannot read the adapter directly reports [BluetoothState.enabled].
     */
    fun isAdapterEnabled(): Boolean = state.value.enabled

    /**
     * The adapter's enabled state as the platform reports it: the current value when collection starts, then each
     * adapter state notification. Unlike [state], a platform that reports an off/on cycle while a full state refresh is
     * in flight delivers both readings instead of only the latest published state. Each reading carries the
     * repository's monotonically increasing sequence (0 when the platform does not sequence readings) so a delayed
     * return can be recognized as older than a link opened after it.
     */
    val adapterAvailability: Flow<AdapterAvailability>
        get() = state.map { AdapterAvailability(it.enabled, sequence = 0L) }.distinctUntilChanged()

    /** The sequence of the latest adapter availability reading, or 0 when this platform does not sequence them. */
    val adapterAvailabilitySequence: Long
        get() = 0L

    /** Refreshes the Bluetooth state. */
    fun refreshState()

    /** Returns true if the given address is valid. */
    fun isValid(bleAddress: String): Boolean

    /** Returns true if the given address is bonded. */
    fun isBonded(address: String): Boolean

    /**
     * Initiates bonding with the given device.
     *
     * @param pin The node's 6-digit pairing PIN, if known. Where the platform allows it, the PIN request is answered
     *   with it instead of asking the user; otherwise it is ignored and the OS asks as usual.
     */
    suspend fun bond(device: BleDevice, pin: String? = null)
}

/** One adapter availability reading and the repository sequence that identifies when it was published. */
data class AdapterAvailability(val enabled: Boolean, val sequence: Long)

/** Represents the state of Bluetooth on the device. */
data class BluetoothState(
    /** True if the application has the required Bluetooth permissions. */
    val hasPermissions: Boolean = false,

    /** True if Bluetooth is enabled on the device. */
    val enabled: Boolean = false,

    /** A list of bonded devices. */
    val bondedDevices: List<BleDevice> = emptyList(),
)
