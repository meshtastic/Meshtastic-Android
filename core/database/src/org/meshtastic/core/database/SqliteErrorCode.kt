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

private val SQLITE_ERROR_CODE = Regex("""error code: (\d+)\b""")
private const val SQLITE_CORRUPT_INDEX = 779

/** The SQLite result codes in [e] and its causes, read from the driver's `Error code: N` message. */
internal fun sqliteErrorCodes(e: Throwable): Sequence<Int> = generateSequence(e) { it.cause }
    .mapNotNull { throwable ->
        throwable.message?.lowercase()?.let { SQLITE_ERROR_CODE.find(it) }?.groupValues?.get(1)?.toIntOrNull()
    }

/** An index that disagrees with its table. The rows are intact, so `REINDEX` rebuilds it from them. */
fun isCorruptIndexException(e: Throwable): Boolean = sqliteErrorCodes(e).any { it == SQLITE_CORRUPT_INDEX }
