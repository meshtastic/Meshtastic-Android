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

import androidx.room3.useReaderConnection
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.meshtastic.core.database.entity.QuickChatAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class WebDatabaseWriteAheadLogTest {
    @Test
    fun `the stored database keeps a write-ahead log`() = runTest {
        val database = getDatabaseBuilder("wal_mode_test").build()

        val mode = database.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA journal_mode") { statement ->
                statement.step()
                statement.getText(0)
            }
        }

        assertEquals("wal", mode)
        database.close()
    }

    @Test
    fun `a backup holds the latest write`() = runTest {
        val provider = SingleDatabaseProvider()
        val action = QuickChatAction(uuid = 1, name = "OTW", message = "On my way", position = 0)
        provider.withDb { it.quickChatActionDao().upsert(action) }

        val backup = Buffer()
        WebDatabaseBackupService(provider).export(DatabaseConstants.DEFAULT_DB_NAME, backup)
        provider.currentDb.value.close()

        SqliteWasmWorker.importFile(getDatabaseFile("backup_copy_test").toString(), backup.readByteArray())
        val copy = getDatabaseBuilder("backup_copy_test").build()
        assertEquals(listOf(action), copy.quickChatActionDao().getAllSnapshot())
        copy.close()
    }

    @Test
    fun `a reopened store keeps its rows but mints a fresh source`() = runTest {
        val store = "single_store_lifetime_test"
        val action = QuickChatAction(uuid = 7, name = "OTW", message = "On my way", position = 0)
        val first = getDatabaseBuilder(store).build()
        val lifetimeSource = first.source
        try {
            // One store serves the whole lifetime: the write lands where the pool's own source stands, and a read
            // through the same pool observes it.
            first.quickChatActionDao().upsert(action)
            assertEquals(listOf(action), first.quickChatActionDao().getAllSnapshot())
        } finally {
            first.close()
        }

        // A new provider lifetime reopens the same store: the durable rows survive, while the captured lifetime's
        // source neither re-admits nor groups the reopened pool, so nothing armed on the old lifetime re-applies.
        val reopened = getDatabaseBuilder(store).build()
        try {
            assertEquals(listOf(action), reopened.quickChatActionDao().getAllSnapshot(), "the row survives the reopen")
            assertNotEquals(lifetimeSource, reopened.source, "the reopened pool mints its own admission token")
            assertNotEquals(
                lifetimeSource.sameStorageKey,
                reopened.source.sameStorageKey,
                "a fresh page lifetime derives its own storage grouping",
            )
        } finally {
            reopened.close()
        }
    }
}
