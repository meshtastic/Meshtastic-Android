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
package org.meshtastic.core.model

private const val HEADER_BYTES = 12
private const val CHUNK_TYPE_OFFSET = 4
private const val CHUNK_HEADER_BYTES = 8
private const val GLB_MAGIC = 0x46546C67 // "glTF"
private const val JSON_CHUNK = 0x4E4F534A // "JSON"
private const val INT_BYTES = 4
private const val BYTE_BITS = 8
private const val BYTE_MASK = 0xFF

/** The text of a binary glTF's JSON chunk, or null for anything that is not a GLB with a complete one. */
fun glbJsonChunk(glb: ByteArray): String? {
    val start = HEADER_BYTES + CHUNK_HEADER_BYTES
    if (glb.size < start) return null
    val length = glb.readIntLe(HEADER_BYTES)
    val valid =
        glb.readIntLe(0) == GLB_MAGIC &&
            glb.readIntLe(HEADER_BYTES + CHUNK_TYPE_OFFSET) == JSON_CHUNK &&
            length >= 0 &&
            length <= glb.size - start
    return if (valid) glb.decodeToString(start, start + length) else null
}

fun ByteArray.readIntLe(offset: Int): Int = (0 until INT_BYTES).fold(0) { acc, i ->
    acc or ((this[offset + i].toInt() and BYTE_MASK) shl (BYTE_BITS * i))
}
