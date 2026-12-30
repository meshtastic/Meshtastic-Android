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

import org.meshtastic.core.model.DatabaseSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/** Proofs that a database source derives its opaque same-storage key from the stamped storage identity. */
class DatabaseSourceIdentityJvmTest {
    @Test
    fun `standalone sources keep distinct opaque storage keys and reference identity`() {
        val first = DatabaseSource()
        val second = DatabaseSource()

        assertNotEquals(first, second)
        assertNotEquals(first.sameStorageKey, second.sameStorageKey)
    }

    @Test
    fun `database source derives its storage key from the identity stamped after build and before first use`() {
        val first = getInMemoryDatabaseBuilder().build()
        val reopened = getInMemoryDatabaseBuilder().build()
        val replaced = getInMemoryDatabaseBuilder().build()
        try {
            first.storageIdentity = "backing-file#incarnation-one"
            reopened.storageIdentity = "backing-file#incarnation-one"
            replaced.storageIdentity = "backing-file#incarnation-two"

            assertEquals(first.source.sameStorageKey, reopened.source.sameStorageKey)
            assertNotEquals(first.source, reopened.source)
            assertNotEquals(first.source.sameStorageKey, replaced.source.sameStorageKey)
            assertNotEquals(first.source.sameStorageKey, first.storageIdentity)
            assertFalse(first.source.sameStorageKey.contains("backing-file"))
        } finally {
            first.close()
            reopened.close()
            replaced.close()
        }
    }
}
