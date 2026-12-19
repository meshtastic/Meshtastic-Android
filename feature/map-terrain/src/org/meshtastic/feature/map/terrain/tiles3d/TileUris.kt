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
package org.meshtastic.feature.map.terrain.tiles3d

/** The keyless root of Google's Photorealistic 3D Tiles; the fetcher appends the API key to every request. */
const val GOOGLE_3D_TILES_ROOT = "https://tile.googleapis.com/v1/3dtiles/root.json"

private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
private const val API_KEY_PARAM = "key"

/**
 * Resolves a tile's content [reference] against the URL of the tileset JSON that holds it (RFC 3986), then copies over
 * every query parameter of [tilesetUrl] the result lacks, as Google requires for `session`. The `key` parameter is
 * never copied, so URLs built here can be logged and cached without the API key.
 */
fun resolveTileUri(tilesetUrl: String, reference: String): String {
    require("://" in tilesetUrl) { "Tileset URL must be absolute" }
    val ref = reference.substringBefore('#')
    if (ref.startsWith("data:")) return ref
    val resolved = withoutParam(resolveReference(tilesetUrl.substringBefore('#'), ref), API_KEY_PARAM)
    val present = queryParams(resolved).map { it.substringBefore('=') }.toSet()
    val inherited =
        queryParams(tilesetUrl).filter {
            val name = it.substringBefore('=')
            name != API_KEY_PARAM && name !in present
        }
    val separator = if ('?' in resolved) "&" else "?"
    return if (inherited.isEmpty()) resolved else resolved + separator + inherited.joinToString("&")
}

/** True when [url] points at a tileset JSON (an external tileset) rather than renderable content. */
fun isTilesetUrl(url: String): Boolean =
    url.substringBefore('?').substringBefore('#').endsWith(".json", ignoreCase = true)

private fun resolveReference(base: String, ref: String): String {
    val scheme = base.substringBefore("//")
    val afterScheme = base.substring(scheme.length + 2)
    val authority = scheme + "//" + afterScheme.substringBefore('/').substringBefore('?')
    val basePathAndQuery = afterScheme.substring(afterScheme.substringBefore('/').substringBefore('?').length)
    val basePath = basePathAndQuery.substringBefore('?').ifEmpty { "/" }
    return when {
        SCHEME.containsMatchIn(ref) -> ref
        ref.startsWith("//") -> scheme + ref
        ref.isEmpty() -> authority + basePathAndQuery
        ref.startsWith("?") -> authority + basePath + ref
        ref.startsWith("/") -> authority + withPath(ref) { removeDotSegments(it) }
        else -> authority + withPath(basePath.substringBeforeLast('/') + "/" + ref) { removeDotSegments(it) }
    }
}

private inline fun withPath(pathAndQuery: String, transform: (String) -> String): String {
    val path = pathAndQuery.substringBefore('?')
    return transform(path) + pathAndQuery.substring(path.length)
}

private fun removeDotSegments(path: String): String {
    val segments = path.removePrefix("/").split('/')
    val out = ArrayList<String>()
    segments.forEachIndexed { index, segment ->
        val last = index == segments.lastIndex
        when (segment) {
            "." -> if (last) out.add("")

            ".." -> {
                if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                if (last) out.add("")
            }

            else -> out.add(segment)
        }
    }
    return "/" + out.joinToString("/")
}

private fun queryParams(url: String): List<String> =
    url.substringBefore('#').substringAfter('?', "").split('&').filter { it.isNotEmpty() }

private fun withoutParam(url: String, name: String): String {
    if ('?' !in url) return url
    val kept = queryParams(url).filter { it.substringBefore('=') != name }
    val path = url.substringBefore('?')
    return if (kept.isEmpty()) path else path + "?" + kept.joinToString("&")
}
