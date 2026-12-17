// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.aboutlibraries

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
