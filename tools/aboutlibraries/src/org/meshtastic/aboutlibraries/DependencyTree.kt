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

package org.meshtastic.aboutlibraries

private val coordinate = Regex("""^[A-Za-z0-9_.\-]+(:[A-Za-z0-9_.+\-]+){2,}$""")

/**
 * The Maven artifacts of `./kotlin show dependencies` output: each line that starts with a coordinate, at its resolved
 * version (`g:a:1.0 -> 2.0` is 2.0). Constraint-only nodes (`(c)`) are not part of the classpath and are skipped; a
 * declared dependency is prefixed `<module>:<fragment>:` and loses the prefix, and one with no version is skipped.
 */
fun parseDependencyTree(output: String): Set<Coordinates> =
    output.lineSequence().mapNotNullTo(LinkedHashSet()) { coordinatesOfLine(it) }

private const val COORDINATE_PARTS = 3

private fun coordinatesOfLine(raw: String): Coordinates? {
    val line = raw.trimStart { !it.isLetterOrDigit() }.trimEnd()
    val tokens = line.split(' ').filter { it.isNotEmpty() }
    val token = tokens.firstOrNull()?.trimEnd(',')
    if (line.endsWith("(c)") || token == null || !coordinate.matches(token)) return null
    val parts = token.split(':')
    val arrow = tokens.indexOf("->")
    val version = if (arrow >= 0 && arrow + 1 < tokens.size) tokens[arrow + 1] else parts.last()
    // A BOM-managed dependency is declared without a version; its resolved version is on the node below it.
    return Coordinates(parts[parts.size - COORDINATE_PARTS], parts[parts.size - COORDINATE_PARTS + 1], version).takeIf {
        version != "unspecified"
    }
}
