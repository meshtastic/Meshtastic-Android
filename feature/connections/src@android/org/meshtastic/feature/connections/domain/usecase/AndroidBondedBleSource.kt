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
package org.meshtastic.feature.connections.domain.usecase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.getMeshtasticShortName

/**
 * Android's bonded radios. `BluetoothAdapter.bondedDevices` returns every bonded device on the phone (headphones, cars,
 * watches), so the picker keeps only entries whose advertised name matches the Meshtastic firmware pattern.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidBondedBleSource(bluetoothRepository: BluetoothRepository) : BondedBleSource {
    override val bondedBleDevices: Flow<List<DeviceListEntry.Ble>> =
        bluetoothRepository.state.map { ble ->
            ble.bondedDevices.filter { it.getMeshtasticShortName() != null }.map { DeviceListEntry.Ble(it) }
        }
}
