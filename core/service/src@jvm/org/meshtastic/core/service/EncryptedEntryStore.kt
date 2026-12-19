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
import org.meshtastic.core.common.util.createOwnerOnlyDirectories
import org.meshtastic.core.common.util.restrictToOwner
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.crypto.SecretKey

/**
 * The directory, master key and encrypted-file mechanics the desktop secure stores share: a `<dataDir>/<dirName>`
 * directory holding a [DesktopKeystoreCipher] keystore and one AES-GCM `.enc` file per entry.
 *
 * [dirName], [keyAlias], [keystorePassword] and each caller's entry file names are on-disk identities: changing one
 * makes the secrets already stored on a user's machine undecryptable or unfindable. The directory and master key are
 * opened lazily, so listing entries never creates a keystore.
 */
@Suppress("TooGenericExceptionCaught")
internal class EncryptedEntryStore(
    dataDir: File,
    dirName: String,
    keyAlias: String,
    keystorePassword: CharArray,
    private val logTag: String,
) {
    val dir: File by lazy { File(dataDir, dirName).also(::createOwnerOnlyDirectories) }

    private val cipher by lazy { DesktopKeystoreCipher(dir, keyAlias, keystorePassword) }

    private val masterKey: SecretKey? by lazy {
        try {
            cipher.loadOrCreateMasterKey()
        } catch (e: Exception) {
            Logger.e(e) { "$logTag: Failed to initialize desktop keystore" }
            null
        }
    }

    fun entry(fileName: String): File = File(dir, fileName)

    /**
     * The entry decrypted and passed through [parse], or null when it is absent, the keystore is unavailable or it
     * fails to read.
     */
    fun <T> read(file: File, parse: (ByteArray) -> T?): T? {
        val key = masterKey
        return if (key == null || !file.exists()) {
            null
        } else {
            try {
                parse(cipher.decrypt(key, file.readBytes()))
            } catch (e: Exception) {
                Logger.e(e) { "$logTag: Failed to read entry" }
                null
            }
        }
    }

    /**
     * Encrypts [plaintext] into [file] through an owner-only temp file and an atomic rename, so an interrupted save
     * leaves the previous entry intact rather than a truncated file that would read as absent.
     */
    fun write(file: File, plaintext: ByteArray) {
        val key = masterKey ?: error("$logTag: Cannot save - keystore unavailable")
        val encrypted = cipher.encrypt(key, plaintext)
        // A fixed prefix keeps the temp name short: an entry named for a long hostname is already near the name limit.
        val temp = Files.createTempFile(dir.toPath(), "entry", ".tmp")
        try {
            restrictToOwner(temp.toFile())
            Files.write(temp, encrypted)
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            restrictToOwner(file)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun delete(file: File) {
        if (file.exists() && !file.delete()) {
            Logger.w { "$logTag: Entry file was not deleted" }
        }
    }
}
