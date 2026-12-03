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
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A ViewModel bound only through an assisted factory is absent from the plain ViewModel map, so resolving it with the
 * plain `metroViewModel` compiles but throws `Unknown model class` when the screen opens. Every plain call must name
 * its type (type argument or declared type) so this rule can see it, and that type must not be an assisted ViewModel.
 */
class ViewModelResolutionTest {

    // Assembled so this file does not match its own rule.
    private val plainCall = Regex("(?<![\\w.])" + "metro" + "ViewModel" + "(?=\\s*[(<])")
    private val typeArgument = Regex("(?<![\\w.])" + "metro" + "ViewModel" + "\\s*<")
    private val declaredType = Regex(":\\s*[A-Z][\\w.]*(<[^=]*>)?\\??\\s*=\\s*" + "metro" + "ViewModel")

    private val sourceFiles = Konsist.scopeFromProject().files.filterNot { it.isNestedAgentWorktree() }

    private val assistedViewModels =
        Konsist.scopeFromProject()
            .classes()
            .filter { cls ->
                cls.hasAnnotationWithName("AssistedInject") && cls.parents().any { it.name.endsWith("ViewModel") }
            }
            .map { it.name }
            .toSet()

    private val plainCallLines = sourceFiles.flatMap { file ->
        file.text.lines().withIndex().mapNotNull { (index, line) ->
            val code = line.trim()
            val isComment = code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")
            if (!isComment && plainCall.containsMatchIn(line)) Triple(file.scanPath, index + 1, line) else null
        }
    }

    @Test
    fun `the scan finds assisted ViewModels and plain calls`() {
        assertTrue(sourceFiles.isNotEmpty(), emptyScanMessage("project-wide scan"))
        assertTrue("RadioConfigViewModel" in assistedViewModels, "assisted ViewModels found: $assistedViewModels")
        assertTrue(plainCallLines.size > 10, "expected many plain calls; found ${plainCallLines.size}")
    }

    @Test
    fun `plain calls do not resolve assisted ViewModels`() {
        val offenders = plainCallLines.flatMap { (path, number, line) ->
            assistedViewModels
                .filter { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(line) }
                .map { "$path:$number: $it resolved with plain call: ${line.trim()}" }
        }

        assertTrue(
            offenders.isEmpty(),
            "Resolve assisted ViewModels with assistedMetroViewModel, not the plain call:\n" +
                offenders.joinToString("\n"),
        )
    }

    @Test
    fun `plain calls name their ViewModel type`() {
        val offenders =
            plainCallLines
                .filterNot { (_, _, line) -> typeArgument.containsMatchIn(line) || declaredType.containsMatchIn(line) }
                .map { (path, number, line) -> "$path:$number: ${line.trim()}" }

        assertTrue(
            offenders.isEmpty(),
            "Give the call an explicit type argument or a declared type on the same line:\n" +
                offenders.joinToString("\n"),
        )
    }
}
