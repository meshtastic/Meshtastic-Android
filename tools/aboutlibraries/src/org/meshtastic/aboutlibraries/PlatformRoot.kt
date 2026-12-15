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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import kotlin.io.path.readText

/**
 * The Kotlin Multiplatform root a platform artifact is published under: `androidx.lifecycle:lifecycle-runtime` for
 * `lifecycle-runtime-android`, found from the root's Gradle module metadata redirecting (`available-at`) to [c].
 */
fun platformRoot(c: Coordinates, repo: PomRepository): Coordinates? =
    generateSequence(c.artifact.lastIndexOf('-')) { c.artifact.lastIndexOf('-', it - 1) }
        .takeWhile { it > 0 }
        .map { c.copy(artifact = c.artifact.substring(0, it)) }
        .firstOrNull { root ->
            val meta = repo.moduleMetadataPath(root)
            Files.exists(meta) && redirectsTo(meta.readText(), c.artifact) && repo.rawPom(root) != null
        }

internal fun redirectsTo(moduleMetadata: String, module: String): Boolean {
    val variants =
        runCatching { Json.parseToJsonElement(moduleMetadata).jsonObject["variants"]?.jsonArray }.getOrNull()
            ?: return false
    return variants.any { v ->
        v.jsonObject["available-at"]?.jsonObject?.get("module")?.jsonPrimitive?.contentOrNull == module
    }
}
