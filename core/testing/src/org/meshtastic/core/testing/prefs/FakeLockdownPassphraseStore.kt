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

import org.meshtastic.core.repository.LockdownPassphraseStore
import org.meshtastic.core.repository.StoredPassphrase

class FakeLockdownPassphraseStore : LockdownPassphraseStore {
    val saved = mutableMapOf<String, StoredPassphrase>()

    val clearedAddresses = mutableListOf<String>()

    var getThrows: Exception? = null
    var saveThrows: Exception? = null
    var clearThrows: Exception? = null

    override fun getPassphrase(deviceAddress: String): StoredPassphrase? {
        getThrows?.let { throw it }
        return saved[deviceAddress]
    }

    override fun savePassphrase(
        deviceAddress: String,
        passphrase: String,
        boots: Int,
        hours: Int,
        maxSessionSeconds: Int,
    ) {
        saveThrows?.let { throw it }
        saved[deviceAddress] = StoredPassphrase(passphrase, boots, hours, maxSessionSeconds)
    }

    override fun clearPassphrase(deviceAddress: String) {
        clearThrows?.let { throw it }
        clearedAddresses += deviceAddress
        saved.remove(deviceAddress)
    }
}
