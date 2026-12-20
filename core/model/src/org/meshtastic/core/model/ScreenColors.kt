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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The colors of a device's one-bit panel as opaque `0xAARRGGBB` ints: [on] is a set pixel, [off] a clear one. */
data class ScreenColors(val on: Int, val off: Int) {
    companion object {
        private const val OPAQUE = 0xFF000000.toInt()
        private const val HEX_DIGITS = 6
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * The colors a model declares in glTF's `asset.extras.screen`: space-separated `key=value` pairs where `on` and
         * `off` are `#rrggbb`. Null when the model has no such string, lacks either color or writes one malformed.
         */
        fun fromGlb(glb: ByteArray): ScreenColors? = glbJsonChunk(glb)?.let { chunk ->
            runCatching {
                json
                    .parseToJsonElement(chunk)
                    .jsonObject["asset"]
                    ?.jsonObject
                    ?.get("extras")
                    ?.jsonObject
                    ?.get("screen")
                    ?.jsonPrimitive
                    ?.content
            }
                .getOrNull()
                ?.let(::parse)
        }

        internal fun parse(spec: String): ScreenColors? {
            val pairs =
                spec
                    .split(' ', '\t', '\n')
                    .filter { it.isNotEmpty() }
                    .mapNotNull {
                        it.substringBefore('=', "").takeIf { key -> key.isNotEmpty() }?.to(it.substringAfter('='))
                    }
            val on = pairs.lastOrNull { it.first == "on" }?.second?.let(::hexColor)
            val off = pairs.lastOrNull { it.first == "off" }?.second?.let(::hexColor)
            return if (on != null && off != null) ScreenColors(on, off) else null
        }

        private fun hexColor(text: String): Int? {
            val digits = text.removePrefix("#")
            val valid = text.startsWith("#") && digits.length == HEX_DIGITS && digits.all { it in HEX }
            return if (valid) digits.toInt(radix = 16) or OPAQUE else null
        }

        private val HEX = ('0'..'9') + ('a'..'f') + ('A'..'F')
    }
}
