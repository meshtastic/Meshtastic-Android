// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.flatpak

/** One flatpak-builder source; `url` ones are downloaded, `contents` ones are written verbatim. */
internal data class Source(
    val type: String,
    val dest: String,
    val destFilename: String? = null,
    val url: String? = null,
    val sha256: String? = null,
    val mirrorUrls: List<String> = emptyList(),
    val onlyArches: List<String> = emptyList(),
    val stripComponents: Int? = null,
    val contents: String? = null,
)

internal fun fileSource(url: String, sha256: String, dest: String, destFilename: String, mirrors: List<String> = emptyList()) =
    Source("file", dest, destFilename, url, sha256, mirrors)

internal fun inlineSource(contents: String, dest: String, destFilename: String) =
    Source("inline", dest, destFilename, contents = contents)

internal fun jsonString(s: String): String = buildString {
    append('"')
    for (c in s) {
        when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
    }
    append('"')
}

internal fun Source.toJson(): String {
    val fields = buildList {
        add("type" to jsonString(type))
        url?.let { add("url" to jsonString(it)) }
        if (mirrorUrls.isNotEmpty()) add("mirror-urls" to mirrorUrls.joinToString(", ", "[", "]") { jsonString(it) })
        sha256?.let { add("sha256" to jsonString(it)) }
        contents?.let { add("contents" to jsonString(it)) }
        stripComponents?.let { add("strip-components" to it.toString()) }
        if (onlyArches.isNotEmpty()) add("only-arches" to onlyArches.joinToString(", ", "[", "]") { jsonString(it) })
        add("dest" to jsonString(dest))
        destFilename?.let { add("dest-filename" to jsonString(it)) }
    }
    return fields.joinToString(",\n    ", "  {\n    ", "\n  }") { (k, v) -> "\"$k\": $v" }
}

/** The file flatpak-builder reads as a module's `sources:` entry. */
internal fun List<Source>.toManifestJson(): String = joinToString(",\n", "[\n", "\n]\n") { it.toJson() }
