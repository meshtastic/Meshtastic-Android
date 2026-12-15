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

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.system.exitProcess

private const val USAGE =
    "usage: aboutlibraries --tree <show-dependencies output> --cache <.m2.cache dir> --config <dir> " +
        "--out <aboutlibraries.json> [--check]"

/**
 * Where a POM missing from the Toolchain cache is fetched from, in order: CI's Maven Central mirror first when
 * kotlin-toolchain-setup set one, since Central answers hosted runners with 429.
 */
private val MAVEN_REMOTES =
    listOfNotNull(
        System.getenv("KOTLIN_DEFAULT_MAVEN_CENTRAL_URL")?.takeIf { it.isNotBlank() }?.trimEnd('/'),
        "https://repo.maven.apache.org/maven2",
        "https://dl.google.com/dl/android/maven2",
        "https://jitpack.io",
    )

fun main(args: Array<String>) {
    val options = args.toList().chunkedOptions()
    val tree = Path.of(options["--tree"] ?: usage())
    val cache = Path.of(options["--cache"] ?: usage())
    val config = Path.of(options["--config"] ?: usage())
    val out = Path.of(options["--out"] ?: usage())
    val check = "--check" in options

    val coordinates = parseDependencyTree(tree.readText())
    require(coordinates.isNotEmpty()) { "no dependency in $tree; is it the output of `./kotlin show dependencies`?" }
    val result = generate(coordinates, PomRepository(cache, MAVEN_REMOTES), config)
    result.warnings.forEach { System.err.println("aboutlibraries: warning: $it") }
    result.errors.forEach { System.err.println("aboutlibraries: error: $it") }
    if (result.errors.isNotEmpty()) exitProcess(1)
    if (check) {
        val committed = if (out.exists()) out.readText() else null
        if (committed != result.json) {
            System.err.println("aboutlibraries: $out is out of date; run scripts/aboutlibraries.sh")
            exitProcess(1)
        }
        println("aboutlibraries: $out is up to date (${result.libraries.size} libraries)")
    } else {
        out.parent.createDirectories()
        out.writeText(result.json)
        println("aboutlibraries: wrote ${result.libraries.size} libraries to $out")
    }
}

private fun usage(): Nothing {
    System.err.println(USAGE)
    exitProcess(2)
}

/** `--name value` pairs and bare flags, keyed by name. */
private fun List<String>.chunkedOptions(): Map<String, String?> {
    val flags = setOf("--check")
    val map = LinkedHashMap<String, String?>()
    var i = 0
    while (i < size) {
        val key = this[i]
        if (key in flags) {
            map[key] = null
            i += 1
        } else {
            if (i + 1 >= size) usage()
            map[key] = this[i + 1]
            i += 2
        }
    }
    return map
}
