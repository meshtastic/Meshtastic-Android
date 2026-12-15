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

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import java.io.File
import java.nio.file.Files

/** Makes project-relative path rules independent of the host filesystem separator. */
internal fun String.normalizedProjectPath(): String = replace('\\', '/')

/**
 * The checkout being scanned: the nearest directory above the test's working directory that holds `project.yaml`.
 *
 * Konsist's own root detection looks for a Gradle settings file or a `.git` directory, so from a git worktree (where
 * `.git` is a file) it climbs out to the checkout that holds the worktree and scans that one instead.
 */
internal val repoRoot: File by lazy {
    generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "project.yaml").isFile }
        ?: error("no project.yaml above ${System.getProperty("user.dir")}")
}

/**
 * Every Kotlin file of the checkout being scanned, except symbolic links.
 *
 * `apps/android-*` link the code both apps share file by file from `androidApp` and `feature/widget`; counting the
 * links would scan that code twice. Scanning the directory as an external one keeps the result the same from a worktree
 * and from a plain clone.
 */
internal fun repoFiles(): List<KoFileDeclaration> = scannedFiles

// Parsed once: every test class asks for the files, and a parsed tree per class does not fit the test heap.
private val scannedFiles: List<KoFileDeclaration> by lazy {
    Konsist.scopeFromExternalDirectory(repoRoot.path)
        .files
        .filterNot { Files.isSymbolicLink(File(it.path).toPath()) }
        .filterNot { it.isNestedAgentWorktree() }
        .filterNot { "build" in it.moduleDir.split('/') }
}

/**
 * Path relative to the checkout being scanned, e.g. `/core/ble/src@android/org/meshtastic/core/ble/Foo.kt`.
 *
 * Every path rule here must key off this rather than the absolute [KoFileDeclaration.path]: agent sessions run from
 * worktrees under `<main checkout>/.claude/worktrees/<name>`, so an absolute path carries `.claude` for every file in
 * the checkout.
 */
internal val KoFileDeclaration.scanPath: String
    get() = "/" + File(path).canonicalFile.relativeTo(repoRoot.canonicalFile).invariantSeparatorsPath

/**
 * A file belonging to an agent worktree nested inside the checkout being scanned.
 *
 * This matches only at the root of the scanned checkout, so a scan that itself runs from a worktree still sees its own
 * sources.
 */
internal fun KoFileDeclaration.isNestedAgentWorktree(): Boolean = scanPath.removePrefix("/").startsWith(".claude/")

/**
 * Failure message for a scope that matched nothing.
 *
 * Names the historical cause up front: a too-broad `.claude` exclusion silently emptied the whole scan for worktree
 * sessions, and the empty result is the only symptom.
 */
internal fun emptyScanMessage(scopeDescription: String): String =
    "$scopeDescription matched no files at all, so this rule verified nothing. " +
        "Check the path filters in ProjectPath.kt — an exclusion that matches the whole checkout (rather than a " +
        "directory relative to its root) empties the scan without any other symptom."
