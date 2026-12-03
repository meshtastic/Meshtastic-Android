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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A ViewModel bound only through an assisted factory is absent from the plain ViewModel map, so resolving it with the
 * plain `metroViewModel` compiles but throws `Unknown model class` when the screen opens. Every plain call must name
 * its type (type argument or declared type) so this rule can see it, and that type must not be an assisted ViewModel.
 */
class ViewModelResolutionTest {

    private val sourceFiles = Konsist.scopeFromProject().files.filterNot { it.isNestedAgentWorktree() }

    private val assistedViewModels =
        Konsist.scopeFromProject()
            .classes()
            .filter { cls ->
                cls.hasAnnotationWithName("AssistedInject") && cls.parents().any { it.name.endsWith("ViewModel") }
            }
            .map { it.name }
            .toSet()

    private val plainCalls = sourceFiles.flatMap { file -> plainCallsIn(file.text, file.scanPath) }

    @Test
    fun `the scan finds assisted ViewModels and plain calls`() {
        assertTrue(sourceFiles.isNotEmpty(), emptyScanMessage("project-wide scan"))
        assertTrue("RadioConfigViewModel" in assistedViewModels, "assisted ViewModels found: $assistedViewModels")
        assertTrue(plainCalls.size > 10, "expected many plain calls; found ${plainCalls.size}")
    }

    private val call = "metro" + "ViewModel"

    @Test
    fun `the scan reads a type argument wrapped across lines`() {
        val calls = plainCallsIn("val vm =\n    $call<\n        RadioConfigViewModel\n    >()\n", "Wrapped.kt")
        assertEquals(listOf("RadioConfigViewModel"), calls.map { it.type })
        assertEquals(2, calls.single().line)
    }

    @Test
    fun `a typed call does not name the type of another call on its line`() {
        val calls = plainCallsIn("val a = $call<SettingsViewModel>(); consume($call())\n", "Two.kt")
        assertEquals(listOf("SettingsViewModel", null), calls.map { it.type })
    }

    @Test
    fun `the scan reads the declared type a call is assigned to`() {
        val calls = plainCallsIn("val vm: SettingsViewModel = $call()\n", "Declared.kt")
        assertEquals(listOf("SettingsViewModel"), calls.map { it.type })
    }

    @Test
    fun `plain calls do not resolve assisted ViewModels`() {
        val offenders = plainCalls.flatMap { call ->
            assistedViewModels
                .filter { name -> call.type?.let { Regex("\\b${Regex.escape(name)}\\b").containsMatchIn(it) } == true }
                .map { "${call.path}:${call.line}: $it resolved with plain call: ${call.code}" }
        }

        assertTrue(
            offenders.isEmpty(),
            "Resolve assisted ViewModels with assistedMetroViewModel, not the plain call:\n" +
                offenders.joinToString("\n"),
        )
    }

    @Test
    fun `plain calls name their ViewModel type`() {
        val offenders = plainCalls.filter { it.type == null }.map { "${it.path}:${it.line}: ${it.code}" }

        assertTrue(
            offenders.isEmpty(),
            "Give the call an explicit type argument or a declared type on the same line:\n" +
                offenders.joinToString("\n"),
        )
    }
}

internal data class PlainViewModelCall(val path: String, val line: Int, val type: String?, val code: String)

// Assembled so this file does not match its own rule.
private val plainCall = Regex("(?<![\\w.])" + "metro" + "ViewModel" + "(?=\\s*[(<])")
private val declaredTypeBeforeCall = Regex(":\\s*([A-Z][\\w.]*(?:<[^=]*>)?)\\??\\s*=\\s*$")

/** Every plain call in [text], each with its own type argument, or the declared type it is assigned to. */
internal fun plainCallsIn(text: String, path: String): List<PlainViewModelCall> =
    plainCall
        .findAll(text)
        .mapNotNull { match ->
            val lineStart = text.lastIndexOf('\n', match.range.first) + 1
            val lineEnd = text.indexOf('\n', match.range.first).let { if (it < 0) text.length else it }
            val code = text.substring(lineStart, lineEnd).trim()
            val isComment = code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")
            if (isComment) return@mapNotNull null
            val type =
                typeArgumentAt(text, match.range.last + 1)
                    ?: declaredTypeBeforeCall.find(text.substring(lineStart, match.range.first))?.groupValues?.get(1)
            PlainViewModelCall(path, text.substring(0, match.range.first).count { it == '\n' } + 1, type, code)
        }
        .toList()

private fun typeArgumentAt(text: String, from: Int): String? {
    var start = from
    while (start < text.length && text[start].isWhitespace()) start++
    if (start >= text.length || text[start] != '<') return null
    var depth = 0
    for (index in start until text.length) {
        when (text[index]) {
            '<' -> depth++
            '>' -> if (--depth == 0) return text.substring(start + 1, index).trim()
        }
    }
    return null
}
