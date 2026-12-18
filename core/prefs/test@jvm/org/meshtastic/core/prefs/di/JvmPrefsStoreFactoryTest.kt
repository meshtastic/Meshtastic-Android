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
package org.meshtastic.core.prefs.di

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.prefs.store.stringPrefsKey
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JvmPrefsStoreFactoryTest {
    private lateinit var dataDir: File

    @BeforeTest
    fun setUp() {
        dataDir = Files.createTempDirectory("jvm-prefs-factory-test").toFile()
    }

    @AfterTest
    fun tearDown() {
        dataDir.deleteRecursively()
    }

    @Test
    fun `a domain is saved in its desktop file, not its Android one`() = runTest {
        val key = stringPrefsKey("k")
        val store = JvmPrefsStoreFactory(dataDir).open(PrefsDomains.MapConsent)

        store.edit { it[key] = "v" }

        assertEquals("v", store.data.first()[key])
        assertTrue(File(dataDir, "datastore/map_consent.preferences_pb").isFile)
        assertTrue(!File(dataDir, "datastore/map_consent_ds.preferences_pb").exists())
    }
}
