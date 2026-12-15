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
package org.meshtastic.core.konsist

import com.lemonappdev.konsist.api.declaration.KoFileDeclaration

private val sourceSetDir = Regex("^(src|test)(@.+)?$")

/** Directories under `androidApp/src` and `feature/widget/src` that name a Gradle source set. */
private val gradleSourceSets = setOf("main", "test", "debug", "google", "fdroid", "googleDebug", "fdroidDebug")

private val KoFileDeclaration.segments: List<String>
    get() = scanPath.removePrefix("/").split('/')

/**
 * The source set a file sits in, read from its [scanPath]: `src` (common code), `src@android`, `test`, `test@jvm` and
 * so on, or `main` / `google` / `test` for the two modules that keep Gradle's layout.
 */
internal val KoFileDeclaration.sourceSet: String
    get() {
        val index = segments.indexOfFirst { sourceSetDir.matches(it) }
        if (index < 0) return ""
        val dir = segments[index]
        val next = segments.getOrNull(index + 1)
        return if (dir == "src" && next in gradleSourceSets && segments.getOrNull(index + 2) != null) next!! else dir
    }

/** The module directory, such as `core/ble` or `apps/android-google`, in front of the source set. */
internal val KoFileDeclaration.moduleDir: String
    get() = segments.takeWhile { !sourceSetDir.matches(it) }.joinToString("/")

/** A file in any test source set (`test`, `test@jvm`, `test@android` and the rest), not production code. */
internal val KoFileDeclaration.isTestSource: Boolean
    get() = sourceSet.startsWith("test")

private val multiplatformModules = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

/** Whether the module at [moduleDir] declares more than one entry under `platforms:`. */
private fun isMultiplatform(moduleDir: String): Boolean = multiplatformModules.getOrPut(moduleDir) {
    val yaml = java.io.File(repoRoot, "$moduleDir/module.yaml").takeIf { it.isFile }?.readText().orEmpty()
    Regex("""platforms:\s*\[([^\]]*)]""").find(yaml)?.groupValues?.get(1)?.split(',')?.size?.let { it > 1 } ?: false
}

/** A file in a multiplatform module's common source set, `src` (Gradle's `commonMain`). */
internal val KoFileDeclaration.isCommonMain: Boolean
    get() = sourceSet == "src" && isMultiplatform(moduleDir)
