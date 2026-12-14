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
package org.meshtastic.core.testing.prefs

import org.meshtastic.core.repository.SecurityKeyBackupStore
import org.meshtastic.core.repository.StoredSecurityKeys

/** An in-memory [SecurityKeyBackupStore]; [saves] and [deletedNodeNums] record each write in call order. */
class FakeSecurityKeyBackupStore : SecurityKeyBackupStore {
    private val stored = mutableMapOf<Int, StoredSecurityKeys>()

    val saves = mutableListOf<Pair<Int, StoredSecurityKeys>>()
    val deletedNodeNums = mutableListOf<Int>()

    /** Seeds [keys] under [nodeNum] without recording a save. */
    fun put(nodeNum: Int, keys: StoredSecurityKeys) {
        stored[nodeNum] = keys
    }

    override fun get(nodeNum: Int): StoredSecurityKeys? = stored[nodeNum]

    override fun all(): Map<Int, StoredSecurityKeys> = stored.toMap()

    override fun save(
        nodeNum: Int,
        publicKeyBase64: String,
        privateKeyBase64: String,
        timestamp: Long,
        longName: String?,
    ) {
        val keys = StoredSecurityKeys(publicKeyBase64, privateKeyBase64, timestamp, longName)
        stored[nodeNum] = keys
        saves += nodeNum to keys
    }

    override fun delete(nodeNum: Int) {
        stored.remove(nodeNum)
        deletedNodeNums += nodeNum
    }
}
