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
package org.meshtastic.core.common.util

private val FORMULA_TRIGGERS = setOf('=', '+', '-', '@', '\t', '\r')

/** Quotes [value] per RFC 4180: embedded quotes are doubled and the cell is always wrapped in quotes. */
fun csvCell(value: Any?): String = "\"${value.toString().replace("\"", "\"\"")}\""

/** Like [csvCell] for free text: a leading formula character gets a `'` prefix so spreadsheets open it as text. */
fun csvTextCell(value: String): String = csvCell(if (value.firstOrNull() in FORMULA_TRIGGERS) "'$value" else value)

/** One comma-joined line of [csvCell]s, without a line break. A null cell is an empty field, not the text "null". */
fun csvRow(vararg cells: Any?): String = cells.joinToString(",") { csvCell(it ?: "") }
