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

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

/** Runs on the page's real sqlite worker, whose statements report a failed step again on reuse. */
class StatementCachingSQLiteDriverTest {
    private val preparedSql = mutableListOf<String>()

    private suspend fun openDatabase(): SQLiteConnection =
        StatementCachingSQLiteDriver(RecordingDriver(SqliteWasmWorker.driver, preparedSql)).open(":memory:").apply {
            run("CREATE TABLE t (id INTEGER PRIMARY KEY, name TEXT)")
        }

    @Test
    fun `a write that repeats is prepared once and forgets its bindings`() = runTest {
        val connection = openDatabase()

        connection.insert(1, "one")
        connection.insert(2, name = null)

        assertEquals(1, preparedSql.count { it == INSERT })
        assertEquals(listOf("one", null), connection.names())
        connection.close()
    }

    @Test
    fun `a write that failed can run again`() = runTest {
        val connection = openDatabase()
        connection.insert(1, "one")

        assertFails { connection.insert(1, "again") }
        connection.insert(2, "two")

        assertEquals(listOf<String?>("one", "two"), connection.names())
        connection.close()
    }

    @Test
    fun `a pragma is prepared every time`() = runTest {
        val connection = openDatabase()
        val pragma = "PRAGMA foreign_keys = ON"

        connection.run(pragma)
        connection.run(pragma)

        assertEquals(2, preparedSql.count { it == pragma })
        connection.close()
    }

    private suspend fun SQLiteConnection.run(sql: String) {
        val statement = prepare(sql)
        try {
            statement.step()
        } finally {
            statement.close()
        }
    }

    private suspend fun SQLiteConnection.insert(id: Long, name: String?) {
        val statement = prepare(INSERT)
        try {
            statement.bindLong(1, id)
            if (name != null) statement.bindText(2, name)
            statement.step()
        } finally {
            statement.close()
        }
    }

    private suspend fun SQLiteConnection.names(): List<String?> {
        val statement = prepare("SELECT name FROM t ORDER BY id")
        try {
            return buildList { while (statement.step()) add(if (statement.isNull(0)) null else statement.getText(0)) }
        } finally {
            statement.close()
        }
    }

    private companion object {
        const val INSERT = "INSERT INTO t (id, name) VALUES (?, ?)"
    }
}

private class RecordingDriver(private val delegate: SQLiteDriver, private val preparedSql: MutableList<String>) :
    SQLiteDriver {
    override suspend fun open(fileName: String): SQLiteConnection {
        val connection = delegate.open(fileName)
        return object : SQLiteConnection by connection {
            override suspend fun prepare(sql: String): SQLiteStatement {
                preparedSql += sql
                return connection.prepare(sql)
            }
        }
    }
}
