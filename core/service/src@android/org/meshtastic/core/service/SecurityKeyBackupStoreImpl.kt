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
package org.meshtastic.core.service

import android.app.Application
import android.content.SharedPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.repository.SecurityKeyBackupStore
import org.meshtastic.core.repository.StoredSecurityKeys

/**
 * Encrypted per-node storage for security key backups, in [openEncryptedPreferences] like
 * [LockdownPassphraseStoreImpl]. Keyed by node number, matching iOS's per-node Keychain entries.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SecurityKeyBackupStoreImpl(app: Application) : SecurityKeyBackupStore {

    private val prefs: SharedPreferences? by lazy { openEncryptedPreferences(app, PREFS_FILE_NAME) }

    @Suppress("ReturnCount")
    override fun get(nodeNum: Int): StoredSecurityKeys? {
        val p = prefs ?: return null
        val publicKey = p.getString("${nodeNum}_public", null) ?: return null
        val privateKey = p.getString("${nodeNum}_private", null) ?: return null
        val timestamp = p.getLong("${nodeNum}_timestamp", 0L)
        return StoredSecurityKeys(publicKey, privateKey, timestamp, p.getString("${nodeNum}_name", null))
    }

    override fun all(): Map<Int, StoredSecurityKeys> {
        val p = prefs ?: return emptyMap()
        return p.all.keys
            .filter { it.endsWith(PUBLIC_SUFFIX) }
            .mapNotNull { it.removeSuffix(PUBLIC_SUFFIX).toIntOrNull() }
            .mapNotNull { num -> get(num)?.let { num to it } }
            .toMap()
    }

    override fun save(
        nodeNum: Int,
        publicKeyBase64: String,
        privateKeyBase64: String,
        timestamp: Long,
        longName: String?,
    ) {
        val p = prefs ?: error("Encrypted security key backup store unavailable")
        p.edit()
            .putString("${nodeNum}_public", publicKeyBase64)
            .putString("${nodeNum}_private", privateKeyBase64)
            .putLong("${nodeNum}_timestamp", timestamp)
            .putString("${nodeNum}_name", longName)
            .apply()
    }

    override fun delete(nodeNum: Int) {
        val p = prefs ?: return
        p.edit()
            .remove("${nodeNum}_public")
            .remove("${nodeNum}_private")
            .remove("${nodeNum}_timestamp")
            .remove("${nodeNum}_name")
            .apply()
    }

    private companion object {
        private const val PREFS_FILE_NAME = "security_key_backup_store"
        private const val PUBLIC_SUFFIX = "_public"
    }
}
