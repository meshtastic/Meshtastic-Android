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

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.util.desktopDataDir
import org.meshtastic.core.repository.SecurityKeyBackupStore
import org.meshtastic.core.repository.StoredSecurityKeys
import java.io.File

/**
 * File-backed encrypted key-backup store for JVM/Desktop, mirroring [LockdownPassphraseStoreImpl]. Each node's key
 * backup is an AES-256-GCM `.enc` file under `$MESHTASTIC_DATA_DIR/security_keys/`; see [DesktopKeystoreCipher] for the
 * key handling.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SecurityKeyBackupStoreImpl(dataDir: File = File(desktopDataDir())) : SecurityKeyBackupStore {

    private val store = EncryptedEntryStore(dataDir, STORE_DIR, KEY_ALIAS, KEYSTORE_PASSWORD, "SecurityKeyBackup")

    override fun get(nodeNum: Int): StoredSecurityKeys? = store.read(entryFile(nodeNum), ::deserialize)

    override fun all(): Map<Int, StoredSecurityKeys> = store.dir
        .listFiles { file -> file.name.endsWith(ENTRY_SUFFIX) }
        .orEmpty()
        .mapNotNull { it.name.removeSuffix(ENTRY_SUFFIX).toIntOrNull() }
        .mapNotNull { num -> get(num)?.let { num to it } }
        .toMap()

    override fun save(
        nodeNum: Int,
        publicKeyBase64: String,
        privateKeyBase64: String,
        timestamp: Long,
        longName: String?,
    ) {
        val nameLine = longName?.let { "\n$it" }.orEmpty()
        val plaintext = "$timestamp\n$publicKeyBase64\n$privateKeyBase64$nameLine".encodeToByteArray()
        store.write(entryFile(nodeNum), plaintext)
    }

    override fun delete(nodeNum: Int) {
        store.delete(entryFile(nodeNum))
    }

    private fun entryFile(nodeNum: Int): File = store.entry("$nodeNum$ENTRY_SUFFIX")

    @Suppress("ReturnCount")
    private fun deserialize(plaintext: ByteArray): StoredSecurityKeys? {
        // The optional fourth line is the long name, absent from backups saved before names were recorded.
        val parts = plaintext.decodeToString().split("\n", limit = SERIALIZED_LINE_COUNT + 1)
        if (parts.size < SERIALIZED_LINE_COUNT) {
            Logger.w { "SecurityKeyBackup: Invalid key backup entry format" }
            return null
        }
        val timestamp = parts[0].toLongOrNull() ?: return null
        return StoredSecurityKeys(
            publicKeyBase64 = parts[1],
            privateKeyBase64 = parts[2],
            timestamp = timestamp,
            longName = parts.getOrNull(SERIALIZED_LINE_COUNT),
        )
    }

    private companion object {
        private const val STORE_DIR = "security_keys"
        private const val KEY_ALIAS = "security_key_backup_master"

        // Intentional: mirrors LockdownPassphraseStoreImpl's documented desktop threat model.
        private val KEYSTORE_PASSWORD = "meshtastic-security-keys".toCharArray()
        private const val SERIALIZED_LINE_COUNT = 3
        private const val ENTRY_SUFFIX = ".enc"
    }
}
