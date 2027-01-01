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
package org.meshtastic.feature.connections

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.datastore.model.RecentAddress
import org.meshtastic.feature.connections.data.PendingFirmwareRecoverySource
import org.meshtastic.feature.connections.data.RecentAddressesSource
import kotlin.time.Duration
import kotlin.uuid.Uuid

/**
 * [BleScanner] that records each [scan] and answers with [scansByService] for a service filter, else [defaultScan]. The
 * default never completes, so a scan stays active until its collector is cancelled.
 */
class RecordingBleScanner : BleScanner {
    override var picksDevice: Boolean = false

    /** One [scan] call. */
    data class Scan(val serviceUuid: Uuid?, val address: String?)

    val scans = mutableListOf<Scan>()
    var defaultScan: Flow<BleDevice> = flow { awaitCancellation() }
    val scansByService = mutableMapOf<Uuid, Flow<BleDevice>>()

    override fun scan(timeout: Duration, serviceUuid: Uuid?, address: String?): Flow<BleDevice> {
        scans += Scan(serviceUuid, address)
        return scansByService[serviceUuid] ?: defaultScan
    }
}

/** [RecentAddressesSource] over [recentAddresses] that records every [add] and [remove]. */
class RecordingRecentAddressesSource : RecentAddressesSource {
    override val recentAddresses = MutableStateFlow<List<RecentAddress>>(emptyList())
    val added = mutableListOf<RecentAddress>()
    val removed = mutableListOf<String>()

    override suspend fun add(address: RecentAddress) {
        added += address
    }

    override suspend fun remove(address: String) {
        removed += address
    }
}

/** [PendingFirmwareRecoverySource] that has no record by default and records every promote, dismiss and clear. */
class RecordingPendingFirmwareRecoverySource : PendingFirmwareRecoverySource {
    override var pending: Flow<PendingFirmwareRecovery?> = flowOf(null)
    override var lastBleNode: Flow<PendingFirmwareRecovery?> = flowOf(null)
    val promoted = mutableListOf<String>()
    var dismissCount = 0
        private set

    var clearCount = 0
        private set

    override suspend fun promoteLastBleNode(fullAddress: String) {
        promoted += fullAddress
    }

    override suspend fun dismiss() {
        dismissCount++
    }

    override suspend fun clear() {
        clearCount++
    }
}
