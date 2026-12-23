// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.aboutlibraries

private val coordinate = Regex("""^[A-Za-z0-9_.\-]+(:[A-Za-z0-9_.+\-]+){2,}$""")

/**
 * The Maven artifacts of `./kotlin show dependencies` output: each line that starts with a coordinate, at its resolved
 * version (`g:a:1.0 -> 2.0` is 2.0). Constraint-only nodes (`(c)`) are not part of the classpath and are skipped; a
 * declared dependency is prefixed `<module>:<fragment>:` and loses the prefix, and one with no version is skipped.
 * A classifier after the version is dropped: its artifact shares the POM.
 * An artifact gets one version: a resolved (`->`) one over a declared one.
 */
fun parseDependencyTree(output: String): Set<Coordinates> {
    val byId = LinkedHashMap<String, Pair<Coordinates, Boolean>>()
    output.lineSequence().mapNotNull { coordinatesOfLine(it) }.forEach { (c, resolved) ->
        val id = "${c.group}:${c.artifact}"
        val known = byId[id]
        if (known == null || (resolved && !known.second)) byId[id] = c to resolved
    }
    return byId.values.mapTo(LinkedHashSet()) { it.first }
}

/** `<module>:<fragment>:`, on lines of at least [DECLARED_PARTS] parts. */
private const val DECLARED_PREFIX_PARTS = 2
private const val DECLARED_PARTS = 5

/** Compose Desktop resolves its own runtime per host OS and architecture; the list is the same on every host. */
private val hostNative = Regex("""^desktop-jvm-(linux|macos|windows)-(x64|arm64)$""")

private const val COMPOSE_DESKTOP = "org.jetbrains.compose.desktop"

private fun canonicalHost(group: String, artifact: String) =
    if (group == COMPOSE_DESKTOP) artifact.replace(hostNative, "desktop-jvm-macos-arm64") else artifact

/** Marks the source-location line (a caret-arrow row) of a warning the CLI prints ahead of the tree. */
private const val DIAGNOSTIC_LOCATION = "→"

private fun coordinatesOfLine(raw: String): Pair<Coordinates, Boolean>? {
    val line = raw.trimStart { !it.isLetterOrDigit() }.trimEnd()
    val tokens = line.split(' ').filter { it.isNotEmpty() }
    val token = tokens.firstOrNull()?.trimEnd(',')
    val notADependency = raw.contains(DIAGNOSTIC_LOCATION) || line.endsWith("(c)")
    if (notADependency || token == null || !coordinate.matches(token)) return null
    val parts = token.split(':').let { if (it.size >= DECLARED_PARTS) it.drop(DECLARED_PREFIX_PARTS) else it }
    val arrow = tokens.indexOf("->")
    val version = if (arrow >= 0 && arrow + 1 < tokens.size) tokens[arrow + 1] else parts[2]
    // A BOM-managed dependency is declared without a version; its resolved version is on the node below it.
    val group = parts[0]
    val artifact = canonicalHost(group, parts[1])
    return (Coordinates(group, artifact, version) to (arrow >= 0)).takeIf { version != "unspecified" }
}
