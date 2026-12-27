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
package org.meshtastic.feature.settings.debugging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogcatTest {

    private val sample =
        """
        01-02 03:04:05.678 D/Tag(  123): debug line
        01-02 03:04:05.679 E/Boom( 123): error line
        01-02 03:04:05.680 F/Fatal(123): fatal line
            at continuation.frame(File.kt:1)
        """
            .trimIndent()

    private val threadtimeSample =
        """
        12-13 10:00:00.123  4321  4321 D NodeDb: debug line
        12-13 10:00:00.124  4321  4321 E Mesh: error line
        12-13 10:00:00.125  4321  4321 W Radio: warn line
            at continuation.frame(File.kt:1)
        """
            .trimIndent()

    @Test
    fun `logcatLineLevel reads the priority letter`() {
        assertEquals('D', logcatLineLevel("01-02 03:04:05.678 D/Tag(  123): hi"))
        assertNull(logcatLineLevel("    at continuation.frame(File.kt:1)"))
    }

    @Test
    fun `logcatLineLevel reads the threadtime priority column`() {
        assertEquals('D', logcatLineLevel("12-13 10:00:00.123  4321  4321 D NodeDb: hello"))
        assertEquals('E', logcatLineLevel("12-13 10:00:00.124  4321  4321 E Mesh: boom"))
        assertNull(logcatLineLevel("    at continuation.frame(File.kt:1)"))
    }

    @Test
    fun `logcatLineLevel ignores a priority-shaped fragment in a continuation line`() {
        assertNull(logcatLineLevel("    E/Foo: continuation"))
        assertNull(logcatLineLevel("    I/O error opening socket"))
        // A header-shaped fragment behind real content is not a header either: only the line start can carry the
        // priority, in either capture format, and a dropped line-start anchor would read both fragments.
        assertNull(logcatLineLevel("pinned 01-02 03:04:05.678 E/Foo: quoted time-format line"))
        assertNull(logcatLineLevel("replay: 02-13 10:00:00.123  4321  4321 E Mesh: quoted threadtime line"))
    }

    @Test
    fun `logcatLineLevel reads a header's own priority even when its message names another level`() {
        assertEquals('E', logcatLineLevel("01-02 03:04:05.679 E/Boom( 123): saw  E/stuff in the pipe"))
        assertEquals('D', logcatLineLevel("D/tag: message about  I/O"))
    }

    @Test
    fun `logcatLineLevel keeps the desktop ring buffer shape`() {
        assertEquals('D', logcatLineLevel("D/tag: msg"))
    }

    @Test
    fun `filterLogcat levels work on threadtime captures`() {
        assertEquals(
            listOf(
                "12-13 10:00:00.123  4321  4321 D NodeDb: debug line",
                "12-13 10:00:00.124  4321  4321 E Mesh: error line",
                "12-13 10:00:00.125  4321  4321 W Radio: warn line",
                "    at continuation.frame(File.kt:1)",
            ),
            filterLogcat(threadtimeSample, LogLevel.entries.toSet(), ""),
            "every level selected keeps every line, in order",
        )

        val noDebug = filterLogcat(threadtimeSample, LogLevel.entries.toSet() - LogLevel.DEBUG, "")
        assertEquals(
            listOf(
                "12-13 10:00:00.124  4321  4321 E Mesh: error line",
                "12-13 10:00:00.125  4321  4321 W Radio: warn line",
                "    at continuation.frame(File.kt:1)",
            ),
            noDebug,
            "deselecting DEBUG hides exactly the debug line; the warn line and the continuation stay",
        )

        assertEquals(
            listOf("12-13 10:00:00.124  4321  4321 E Mesh: error line"),
            filterLogcat(threadtimeSample, LogLevel.entries.toSet(), "ERROR LINE"),
        )
    }

    @Test
    fun `logcatLineLevel reads a year-prefixed threadtime line`() {
        assertEquals('W', logcatLineLevel("2025-12-13 10:00:00.123 4321 4321 W Tag: msg"))
    }

    @Test
    fun `filterLogcat hides a deselected level on year-prefixed threadtime lines`() {
        val yearSample =
            """
            2025-12-13 10:00:00.123 4321 4321 D NodeDb: debug line
            2025-12-13 10:00:00.124 4321 4321 W Radio: warn line
            """
                .trimIndent()

        assertEquals(
            listOf("2025-12-13 10:00:00.124 4321 4321 W Radio: warn line"),
            filterLogcat(yearSample, LogLevel.entries.toSet() - LogLevel.DEBUG, ""),
            "the year prefix must not hide the threadtime priority column from the filter",
        )
    }

    @Test
    fun `threadtime columns tolerate the padding logcat inserts`() {
        assertEquals('D', logcatLineLevel("12-13 10:00:00.123  4321  4321  D NodeDb: two spaces before the letter"))
    }

    @Test
    fun `filterLogcat hides deselected known levels but keeps unknown and continuation lines`() {
        // Everything selected: all non-blank lines pass.
        assertEquals(4, filterLogcat(sample, LogLevel.entries.toSet(), "").size)

        // Deselect DEBUG: the D line drops; E, F (unknown toggle), and the continuation line stay.
        val noDebug = filterLogcat(sample, LogLevel.entries.toSet() - LogLevel.DEBUG, "")
        assertEquals(3, noDebug.size)
    }

    @Test
    fun `filterLogcat applies case-insensitive query`() {
        assertEquals(1, filterLogcat(sample, LogLevel.entries.toSet(), "ERROR LINE").size)
    }
}
