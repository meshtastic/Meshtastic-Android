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
package org.meshtastic.core.common.database

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** Interface for managing database instances and cache limits. */
interface DatabaseManager {
    /** Reactive stream of the current database cache limit. */
    val cacheLimit: StateFlow<Int>

    /**
     * The device address whose database activation last completed successfully, or null while a switch is in flight,
     * after a failed switch, or before any activation.
     *
     * Cleared before a switch starts and set only after the new database is published, so connection admission can fail
     * closed until the selected radio's database is actually usable.
     */
    val readyAddress: StateFlow<String?>

    /** Returns the current database cache limit from storage. */
    fun getCurrentCacheLimit(): Int

    /** Sets the database cache limit. */
    fun setCacheLimit(limit: Int)

    /** Returns how many device-specific databases are currently cached on disk, subject to eviction. */
    suspend fun cachedDeviceDbCount(): Int

    /** Switches the active database to the one associated with the given [address]. */
    suspend fun switchActiveDatabase(address: String?)

    /**
     * Associates the connection identified by [address] with the physical device learned from its radio handshake, so
     * the same device reached over a different transport (BLE / TCP / USB) shares one database. Implementations must
     * reject an address that is no longer active, preventing a stale identity emission from claiming or merging the
     * newly selected transport's database. The first transport to report the device claims its active DB; a later
     * transport folds its own data in and switches to the claimed DB. Idempotent once a device/transport pair has been
     * unified.
     *
     * [deviceId] is the factory-burned hardware id from MyNodeInfo (null/blank when the platform or firmware doesn't
     * report one, or when lockdown zeroes it). It is the preferred claim key because it survives the node-number
     * changes firmware 2.8 introduced (`my_node_num = crc32(public_key)` renumbers on upgrade, erase, and re-key);
     * [nodeNum] remains the fallback claim for hardware without a device id and for claims made by older app versions.
     *
     * The caller must run the full call as work of its radio session, which teardown joins before the session ends.
     * [isSessionActive] must stay true until that join, not merely while new work may still be admitted, so association
     * rollover cannot overlap the destination transaction commit.
     */
    suspend fun associateDevice(address: String, nodeNum: Int, deviceId: String?, isSessionActive: () -> Boolean)

    /** Returns true if a database exists for the given device address. */
    fun hasDatabaseFor(address: String?): Boolean

    /**
     * The local node number (`MyNodeInfo.my_node_num`) each transport address reported in its last associated
     * handshake, keyed by [org.meshtastic.core.common.util.normalizeAddress]. Firmware 2.8 derives the number from the
     * public key, so neither the MAC nor the advertised name identifies a radio's node; this record does. An
     * implementation that keeps no per-address record emits an empty map.
     */
    val localNodeNums: Flow<Map<String, Int>>
        get() = flowOf(emptyMap())
}
