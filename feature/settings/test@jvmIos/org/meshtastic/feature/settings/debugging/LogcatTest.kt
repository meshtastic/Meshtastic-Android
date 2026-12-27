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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test
    fun `displayText sanitises a partial capture like the export and carries no export markers`() {
        val hex = "aa11bb22cc33dd44"
        val entries =
            "01-02 03:04:05.678 D/Tag(  123): session_passkey=[hex=$hex]\n" +
                "01-02 03:04:05.679 E/Tag(  123): payload=[size=120 hex=$hex"
        val capture =
            LogcatCapture(LogcatCaptureStatus.TimedOut, entries, "logcat capture failed: pid=42: marker\n$entries")

        val display = capture.displayText
        assertFalse(display.contains(hex), "neither the key hex nor the cut payload hex may reach a selection")
        assertTrue(display.contains("session_passkey=<redacted>"), "named fields stay redacted on screen")
        assertTrue(display.contains("payload=<suppressed>"), "the cut payload rendering is suppressed on screen")
        assertFalse(display.contains("logcat capture failed"), "the English export markers stay out of the viewer")
    }

    @Test
    fun `displayText suppresses payload bytes on a plain capture too`() {
        val hex = "0123456789abcdef"
        val capture = LogcatCapture.plain("01-02 03:04:05.678 D/Tag(  123): payload=[hex=$hex] speed=12")

        assertFalse(capture.displayText.contains(hex))
        assertTrue(
            capture.displayText.contains("payload=<suppressed> speed=12"),
            "the field after the rendering survives",
        )
    }

    @Test
    fun `a query cannot resurface a suppressed payload rendering from the display lines`() {
        // okio's hex rendering is one compact lowercase run: the query targets bytes inside a suppressed field.
        val hex = "deadbeef12345678"
        val raw =
            "01-02 03:04:05.678 D/Tag(  123): payload=[hex=$hex] after\n" + "01-02 03:04:05.679 E/Tag(  123): boom"

        assertEquals(
            listOf("01-02 03:04:05.678 D/Tag(  123): payload=[hex=$hex] after"),
            filterLogcat(raw, LogLevel.entries.toSet(), "beef"),
            "the query matches the raw entry, so the display search can only come up empty through sanitisation",
        )

        val display = LogcatCapture.plain(raw).displayText
        assertTrue(
            filterLogcat(display, LogLevel.entries.toSet(), "beef").isEmpty(),
            "a query inside the suppressed bytes matches nothing",
        )
        assertEquals(
            1,
            filterLogcat(display, LogLevel.entries.toSet(), "after").size,
            "the line's surviving text stays searchable",
        )
        assertEquals(
            listOf("01-02 03:04:05.679 E/Tag(  123): boom"),
            filterLogcat(display, LogLevel.entries.toSet() - LogLevel.DEBUG, "boom"),
        )
    }

    @Test
    fun `display lines keep crlf-separated entries as separate sanitised lines`() {
        val hex = "aa00ff11ee22cc33"
        val capture =
            LogcatCapture(
                LogcatCaptureStatus.Incomplete,
                "01-02 03:04:05.678 D/Tag(  123): payload=[size=9 hex=$hex\r\n01-02 03:04:05.679 E/Tag(  123): tail",
                "",
            )

        val display = capture.displayText
        assertFalse(display.contains(hex))
        assertTrue(display.contains("payload=<suppressed>"))
        assertTrue(display.contains("tail"))
        assertEquals(2, display.lineSequence().count(), "the crlf boundary stays a line boundary")
    }

    @Test
    fun `display redaction covers named keys across lines and keeps the rest`() {
        val capture =
            LogcatCapture.plain("D/x: session_passkey=[hex=dd8042fa0cfd7d17]\nD/x: region=US\nD/x: private_key: bb")

        val display = capture.displayText
        assertFalse(display.contains("dd8042fa0cfd7d17"), "hex secret must not survive")
        assertFalse(display.contains(": bb"), "bare-token secret must not survive")
        assertTrue(display.contains("session_passkey=<redacted>"))
        assertTrue(display.contains("private_key:<redacted>"), "the bare-token value is replaced, separator kept")
        assertTrue(display.contains("region=US"))
    }

    @Test
    fun `a cut admin key list leaves no second key in the display lines`() {
        val capture =
            LogcatCapture(
                LogcatCaptureStatus.Failed(exitCode = 1),
                "02-13 10:00:00.123  4321  4321 W Sec: admin_key=[[aabbccdd], [hex=11223344]",
                "",
            )

        val display = capture.displayText
        assertFalse(display.contains("11223344"), "the second key of a cut list is redacted with the rest of the line")
        assertTrue(display.contains("admin_key=<redacted>"))
    }

    @Test
    fun `a mixed admin key list leaves no tail in the display lines and its search matches nothing`() {
        // A hex rendering followed by a text rendering whose content holds `]]`: the list is ambiguous, so the
        // display line masks to its end. The tail must not be searchable even though the raw entry carries it, and
        // the neighbouring diagnostics and their anchors survive.
        val keyHex = "a1a2a3a4a5a6a7a8"
        val raw =
            "02-13 10:00:00.123  4321  4321 W Sec: admin_key=[[hex=$keyHex], [text=a]]b]] is_managed=false\n" +
                "02-13 10:00:01.123  4321  4321 D Mesh: payload=[hex=deadbeef] boot complete"
        val capture = LogcatCapture(LogcatCaptureStatus.Incomplete, raw, "")

        assertEquals(
            listOf("02-13 10:00:00.123  4321  4321 W Sec: admin_key=[[hex=$keyHex], [text=a]]b]] is_managed=false"),
            filterLogcat(raw, LogLevel.entries.toSet(), "b]]"),
            "the query matches the raw entry, so the display search can only come up empty through sanitisation",
        )

        val display = capture.displayText
        assertFalse(display.contains(keyHex), "the key rendering may not reach a selection")
        assertFalse(display.contains("b]]"), "the text tail behind the ambiguous list may not reach a selection")
        assertFalse(display.contains("is_managed"), "the suffix behind the masked list is gone on screen")
        assertTrue(display.contains("admin_key=<redacted>"), "the redaction anchor stays")
        assertTrue(display.contains("payload=<suppressed>"), "the payload anchor stays")
        assertTrue(display.contains("boot complete"), "the neighbouring diagnostics stay")

        assertTrue(
            filterLogcat(display, LogLevel.entries.toSet(), "b]]").isEmpty(),
            "a query for the masked tail matches nothing on the display lines",
        )
        assertEquals(
            listOf("02-13 10:00:01.123  4321  4321 D Mesh: payload=<suppressed> boot complete"),
            filterLogcat(display, LogLevel.entries.toSet(), "boot complete"),
            "the surviving neighbour stays searchable",
        )
    }
}
