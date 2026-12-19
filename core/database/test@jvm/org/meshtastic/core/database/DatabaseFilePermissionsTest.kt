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
package org.meshtastic.core.database

import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** POSIX assertions return early on file systems without POSIX permissions. */
class DatabaseFilePermissionsTest {
    private lateinit var root: File

    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("db-file-permissions-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun mode(file: File): String = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

    @Test
    fun `an existing data root keeps its mode while the database file is owner only`() {
        if (!posix) return
        Files.setPosixFilePermissions(root.toPath(), PosixFilePermissions.fromString("rwxrwx---"))

        val dbFile = prepareDatabaseFile(root.path, "meshtastic")

        assertEquals("rwxrwx---", mode(root))
        assertEquals("rw-------", mode(dbFile))
    }

    @Test
    fun `a missing data root is created owner only`() {
        if (!posix) return
        val missing = File(root, "mesh/data")

        prepareDatabaseFile(missing.path, "meshtastic")

        assertEquals("rwx------", mode(missing))
    }
}
