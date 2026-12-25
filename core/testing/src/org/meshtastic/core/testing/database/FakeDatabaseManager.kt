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
package org.meshtastic.core.testing.database

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.common.util.normalizeAddress
import org.meshtastic.core.database.DatabaseConstants.MAX_CACHE_LIMIT
import org.meshtastic.core.database.DatabaseConstants.MIN_CACHE_LIMIT
import org.meshtastic.core.testing.support.BaseFake

/** A test double for [DatabaseManager] that provides a simple implementation and tracks calls. */
class FakeDatabaseManager :
    BaseFake(),
    DatabaseManager {
    private val _cacheLimit = mutableStateFlow(DEFAULT_CACHE_LIMIT)
    override val cacheLimit: StateFlow<Int> = _cacheLimit

    private val _readyAddress = mutableStateFlow<String?>(null)
    override val readyAddress: StateFlow<String?> = _readyAddress

    var lastSwitchedAddress: String? = null
    var lastAssociatedAddress: String? = null
    var lastAssociatedNode: Int? = null
    var lastAssociatedDeviceId: String? = null
    val existingDatabases = mutableSetOf<String>()

    /** One [associateDevice] call as it arrived, before the session guard decides whether to apply it. */
    data class Association(val address: String, val nodeNum: Int, val deviceId: String?)

    /** Every [switchActiveDatabase] address, in call order. */
    val switchedAddresses = mutableListOf<String?>()

    /** Every ready-address write in assignment order: a null entry clears, an address entry publishes. */
    val readyAddressWrites = mutableListOf<String?>()

    /** Every [associateDevice] call, including those the session guard then drops. */
    val associations = mutableListOf<Association>()

    /** Runs at the start of every [switchActiveDatabase], so a test can order or hold the switch. */
    var onSwitchActiveDatabase: suspend (String?) -> Unit = {}

    /** Runs in every [associateDevice] after it is recorded, so a test can hold it open or observe cancellation. */
    var onAssociateDevice: suspend (String, Int, String?, () -> Boolean) -> Unit = { _, _, _, _ -> }

    /** Recorded local node numbers by normalized address, as [associateDevice] writes them. */
    val localNodeNumsFlow = mutableStateFlow(emptyMap<String, Int>())
    override val localNodeNums: StateFlow<Map<String, Int>> = localNodeNumsFlow

    init {
        registerResetAction {
            _cacheLimit.value = DEFAULT_CACHE_LIMIT
            _readyAddress.value = null
            lastSwitchedAddress = null
            lastAssociatedAddress = null
            lastAssociatedNode = null
            lastAssociatedDeviceId = null
            existingDatabases.clear()
            switchedAddresses.clear()
            readyAddressWrites.clear()
            associations.clear()
            onSwitchActiveDatabase = {}
            onAssociateDevice = { _, _, _, _ -> }
        }
    }

    override fun getCurrentCacheLimit(): Int = _cacheLimit.value

    override fun setCacheLimit(limit: Int) {
        _cacheLimit.value = limit.coerceIn(MIN_CACHE_LIMIT, MAX_CACHE_LIMIT)
    }

    /** Test hook: sets the successfully activated address without recording a switch. */
    fun setReadyAddress(address: String?) {
        _readyAddress.value = address
    }

    override suspend fun switchActiveDatabase(address: String?) {
        _readyAddress.value = null
        readyAddressWrites += null
        switchedAddresses += address
        onSwitchActiveDatabase(address)
        lastSwitchedAddress = address
        _readyAddress.value = address
        readyAddressWrites += address
    }

    override suspend fun associateDevice(
        address: String,
        nodeNum: Int,
        deviceId: String?,
        isSessionActive: () -> Boolean,
    ) {
        associations += Association(address, nodeNum, deviceId)
        onAssociateDevice(address, nodeNum, deviceId, isSessionActive)
        if (lastSwitchedAddress != address || !isSessionActive()) return
        lastAssociatedAddress = address
        lastAssociatedNode = nodeNum
        lastAssociatedDeviceId = deviceId
        localNodeNumsFlow.value += normalizeAddress(address) to nodeNum
    }

    override fun hasDatabaseFor(address: String?): Boolean = address != null && existingDatabases.contains(address)

    override suspend fun cachedDeviceDbCount(): Int = existingDatabases.size

    companion object {
        private const val DEFAULT_CACHE_LIMIT = 100
    }
}
