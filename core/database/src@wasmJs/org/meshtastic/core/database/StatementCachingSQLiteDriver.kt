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

private const val MAX_CACHED_STATEMENTS = 32

/**
 * Keeps prepared statements for reuse, which Room does itself on every platform but web. There each prepare is a round
 * trip to the worker whose reply waits behind the page's rendering. Only statements without result columns are kept: a
 * kept query would hold its last rows in memory.
 */
internal class StatementCachingSQLiteDriver(private val delegate: SQLiteDriver) : SQLiteDriver {
    override suspend fun open(fileName: String): SQLiteConnection = StatementCachingConnection(delegate.open(fileName))
}

/** Some pragmas take effect while they are prepared, so running a kept one again would do nothing. */
private fun String.isPragma(): Boolean = trimStart().startsWith("PRAGMA", ignoreCase = true)

private class StatementCachingConnection(private val delegate: SQLiteConnection) : SQLiteConnection {
    /** Idle statements by SQL, least recently used first. A statement in use is not in here. */
    private val idle = LinkedHashMap<String, SQLiteStatement>()
    private var isClosed = false

    override fun inTransaction(): Boolean = delegate.inTransaction()

    override suspend fun prepare(sql: String): SQLiteStatement {
        val statement = idle.remove(sql) ?: delegate.prepare(sql)
        return if (statement.getColumnCount() == 0 && !sql.isPragma()) CachedStatement(sql, statement) else statement
    }

    override fun close() {
        isClosed = true
        idle.values.forEach { it.close() }
        idle.clear()
        delegate.close()
    }

    private fun recycle(sql: String, statement: SQLiteStatement) {
        if (isClosed || sql in idle) {
            statement.close()
            return
        }
        statement.reset()
        statement.clearBindings()
        idle[sql] = statement
        if (idle.size > MAX_CACHED_STATEMENTS) idle.remove(idle.keys.first())?.close()
    }

    private inner class CachedStatement(private val sql: String, private val statement: SQLiteStatement) :
        SQLiteStatement by statement {
        private var isClosed = false

        /** False while a step is unfinished: sqlite reports a failed step again when that statement is next reset. */
        private var isReusable = true

        override suspend fun step(): Boolean {
            isReusable = false
            return statement.step().also { isReusable = true }
        }

        override fun close() {
            if (isClosed) return
            isClosed = true
            if (isReusable) recycle(sql, statement) else statement.close()
        }
    }
}
