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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.tiles3d.EnuFrame
import org.meshtastic.feature.map.terrain.tiles3d.TileCachePolicy
import kotlin.math.sqrt

/**
 * The rules Photorealistic 3D Tiles on the table follow: which key turns them on, where they sit, and their credits.
 */
object Photoreal {
    private const val PLACEHOLDER_KEY = "DEFAULT_API_KEY"
    private const val HEX = 16
    private const val HEX_DIGITS = 4
    private val copyrightField = Regex("\"copyright\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** The Maps key to use, or null when the build carries none or only the placeholder, which hides the chip. */
    fun usableKey(raw: String?): String? = raw?.trim()?.takeUnless { it.isEmpty() || it == PLACEHOLDER_KEY }

    /** Google's credit line: each tile's `asset.copyright` split on `;`, each source once, the most frequent first. */
    fun attribution(copyrights: List<String>): String {
        val counts = LinkedHashMap<String, Int>()
        copyrights
            .flatMap { it.split(';') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach {
                counts[it] = (counts[it] ?: 0) + 1
            }
        return counts.entries.sortedByDescending { it.value }.joinToString("; ") { it.key }
    }

    /** The glTF `asset.copyright` of a binary glTF, read from its JSON chunk; null when it has none. */
    fun glbCopyright(glb: ByteArray): String? {
        if (glb.size < GLB_HEADER + CHUNK_HEADER) return null
        val length = littleEndianInt(glb, GLB_HEADER).coerceIn(0, glb.size - GLB_HEADER - CHUNK_HEADER)
        val json = glb.decodeToString(GLB_HEADER + CHUNK_HEADER, GLB_HEADER + CHUNK_HEADER + length)
        return copyrightField.find(json)?.groupValues?.get(1)?.let(::unescaped)
    }

    private fun unescaped(raw: String): String = buildString {
        var i = 0
        while (i < raw.length) {
            val c = raw[i++]
            if (c != '\\' || i == raw.length) {
                append(c)
                continue
            }
            when (val e = raw[i++]) {
                'u' ->
                    raw.substring(i, minOf(i + HEX_DIGITS, raw.length)).toIntOrNull(HEX)?.let {
                        append(it.toChar())
                        i += HEX_DIGITS
                    } ?: append(e)

                'n' -> append('\n')

                't' -> append('\t')

                'r' -> append('\r')

                'b' -> append('\b')

                'f' -> append('\u000C')

                else -> append(e)
            }
        }
    }

    /**
     * Where a tile's glTF, which Google writes y-up in ECEF meters, sits on the table: scaled by [scale] model units
     * per meter and turned so table = scale · (east, up − [baseHeight], −north) in [frame].
     */
    fun placement(frame: EnuFrame, scale: Double, baseHeight: Double): TilePlacement {
        // glTF (x, y, z) is ECEF (x, −z, y); the table takes ENU (e, n, u) as (e, u, −n).
        val gltfToEcef =
            arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 0.0, -1.0), doubleArrayOf(0.0, 1.0, 0.0))
        val e = frame.east
        val n = frame.north
        val u = frame.up
        val ecefToTable =
            arrayOf(doubleArrayOf(e.x, e.y, e.z), doubleArrayOf(u.x, u.y, u.z), doubleArrayOf(-n.x, -n.y, -n.z))
        val m =
            Array(AXES) { r ->
                DoubleArray(AXES) { c -> (0 until AXES).sumOf { ecefToTable[r][it] * gltfToEcef[it][c] } }
            }
        val o = frame.originEcef
        val origin = doubleArrayOf(o.x, o.y, o.z)
        val translation = DoubleArray(AXES) { r -> -scale * (0 until AXES).sumOf { ecefToTable[r][it] * origin[it] } }
        translation[1] -= scale * baseHeight
        return TilePlacement(translation, quaternion(m), scale)
    }

    private fun quaternion(m: Array<DoubleArray>): DoubleArray {
        val trace = m[0][0] + m[1][1] + m[2][2]
        return when {
            trace > 0 -> {
                val s = sqrt(trace + 1) * 2
                doubleArrayOf((m[2][1] - m[1][2]) / s, (m[0][2] - m[2][0]) / s, (m[1][0] - m[0][1]) / s, s / QUARTER)
            }

            m[0][0] > m[1][1] && m[0][0] > m[2][2] -> {
                val s = sqrt(1 + m[0][0] - m[1][1] - m[2][2]) * 2
                doubleArrayOf(s / QUARTER, (m[0][1] + m[1][0]) / s, (m[0][2] + m[2][0]) / s, (m[2][1] - m[1][2]) / s)
            }

            m[1][1] > m[2][2] -> {
                val s = sqrt(1 + m[1][1] - m[0][0] - m[2][2]) * 2
                doubleArrayOf((m[0][1] + m[1][0]) / s, s / QUARTER, (m[1][2] + m[2][1]) / s, (m[0][2] - m[2][0]) / s)
            }

            else -> {
                val s = sqrt(1 + m[2][2] - m[0][0] - m[1][1]) * 2
                doubleArrayOf((m[0][2] + m[2][0]) / s, (m[1][2] + m[2][1]) / s, s / QUARTER, (m[1][0] - m[0][1]) / s)
            }
        }
    }

    private fun littleEndianInt(bytes: ByteArray, at: Int): Int =
        (0 until Int.SIZE_BYTES).sumOf { (bytes[at + it].toInt() and BYTE_MASK) shl (it * Byte.SIZE_BITS) }

    private const val AXES = 3
    private const val QUARTER = 4.0
    private const val GLB_HEADER = 12
    private const val CHUNK_HEADER = 8
    private const val BYTE_MASK = 0xFF
}

/** A tile's pose on the table: [translation] xyz, [rotation] as a unit quaternion x, y, z, w, and a uniform [scale]. */
class TilePlacement(val translation: DoubleArray, val rotation: DoubleArray, val scale: Double)

/**
 * Tile bytes kept in memory only as long as each response's [TileCachePolicy] allows; the Map Tiles policies forbid
 * keeping them past that or on disk.
 */
class PhotorealCache {
    private class Kept(val bytes: ByteArray, val freshUntil: Long)

    private val kept = HashMap<String, Kept>()

    /** The bytes for [url] while they are fresh at [nowEpochSeconds]; drops every entry that has expired. */
    fun get(url: String, nowEpochSeconds: Long): ByteArray? {
        kept.entries.removeAll { it.value.freshUntil <= nowEpochSeconds }
        return kept[url]?.bytes
    }

    /** Keeps [bytes] for [url] when [policy] allows storing them. */
    fun put(url: String, bytes: ByteArray, policy: TileCachePolicy) {
        if (policy is TileCachePolicy.Store) kept[url] = Kept(bytes, policy.freshUntilEpochSeconds)
    }
}
