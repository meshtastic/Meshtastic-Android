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
import kotlin.test.assertTrue

class LogcatCapturePlanTest {

    @Test
    fun `argv names the explicit buffer set threadtime format pid scoping and the line cap in order`() {
        val argv = LogcatCapturePlan.argv(pid = 4321, lineCap = 5000)

        assertEquals(
            listOf(
                "logcat",
                "-b",
                "main",
                "-b",
                "system",
                "-b",
                "crash",
                "-b",
                "events",
                "-d",
                "-v",
                "threadtime",
                "--pid=4321",
                "-t",
                "5000",
            ),
            argv,
            "the capture contract must be explicit: buffers, format, dump-once, pid scope, cap",
        )
    }

    @Test
    fun `argv carries the requested pid and line cap rather than fixed values`() {
        val argv = LogcatCapturePlan.argv(pid = 99, lineCap = 200)

        assertTrue(argv.contains("--pid=99"), "every buffer must stay scoped to the requested pid")
        assertEquals("200", argv[argv.indexOf("-t") + 1], "the capture must carry the requested line cap")
    }

    @Test
    fun `classify reads a nonzero-exit capture with lines as failed not ok`() {
        val output = "logcat: Invalid option '--z'"

        assertEquals(
            LogcatCaptureOutcome.Failed(exitCode = 1, output = output),
            LogcatCapturePlan.classify(exitCode = 1, output = output),
        )
    }

    @Test
    fun `classify reads a killed capture's nonzero exit as failed regardless of sign`() {
        assertEquals(
            LogcatCaptureOutcome.Failed(exitCode = -1, output = ""),
            LogcatCapturePlan.classify(exitCode = -1, output = ""),
        )
        assertEquals(
            LogcatCaptureOutcome.Failed(exitCode = 137, output = "partial line"),
            LogcatCapturePlan.classify(exitCode = 137, output = "partial line"),
        )
    }

    @Test
    fun `classify reads a successful capture with lines as ok and keeps the output verbatim`() {
        val output = "12-13 10:00:00.123  4321  4321 D NodeDb: hello\n"

        assertEquals(LogcatCaptureOutcome.Ok(output), LogcatCapturePlan.classify(exitCode = 0, output = output))
    }

    @Test
    fun `classify reads a zero-line capture as empty including whitespace-only output`() {
        assertEquals(LogcatCaptureOutcome.Empty, LogcatCapturePlan.classify(exitCode = 0, output = ""))
        assertEquals(LogcatCaptureOutcome.Empty, LogcatCapturePlan.classify(exitCode = 0, output = "\n \n"))
    }

    @Test
    fun `classify reads divider-only output as empty not ok`() {
        val output = "--------- beginning of main\n--------- beginning of system\n--------- beginning of crash\n"

        assertEquals(
            LogcatCaptureOutcome.Empty,
            LogcatCapturePlan.classify(exitCode = 0, output = output),
        )
    }

    @Test
    fun `classify reads the entries past a capture's dividers as ok`() {
        val output = "--------- beginning of main\n12-13 10:00:00.123  4321  4321 D NodeDb: hello\n"

        assertEquals(LogcatCaptureOutcome.Ok(output), LogcatCapturePlan.classify(exitCode = 0, output = output))
    }

    @Test
    fun `empty marker names the pid exit code and restarted-process reason`() {
        val marker = LogcatCapturePlan.emptyCaptureMarker(pid = 4321)

        assertTrue(marker.startsWith("logcat capture failed:"), "markers follow the existing failure-marker style")
        assertTrue(marker.contains("pid=4321"))
        assertTrue(marker.contains("exit=0"))
        assertTrue(marker.contains("no entries for this process (restarted or rotated)"))
    }

    @Test
    fun `failed marker carries the pid exit code and logcat's diagnostic line`() {
        val marker = LogcatCapturePlan.failedCaptureMarker(pid = 4321, exitCode = 1, output = "logcat: bad flag\n")

        assertTrue(marker.startsWith("logcat capture failed:"), "markers follow the existing failure-marker style")
        assertTrue(marker.contains("pid=4321"))
        assertTrue(marker.contains("exit=1"))
        assertTrue(marker.contains("logcat: bad flag"))
    }

    @Test
    fun `failed marker falls back to a generic reason when logcat printed nothing`() {
        val marker = LogcatCapturePlan.failedCaptureMarker(pid = 4321, exitCode = 2, output = " \n")

        assertTrue(marker.contains("pid=4321"))
        assertTrue(marker.contains("exit=2"))
        assertTrue(marker.contains("no diagnostic output"))
        assertFalse(marker.contains("\n"), "a marker is a single export-file line")
    }

    @Test
    fun `timeout marker names the pid and the wait bound`() {
        val marker = LogcatCapturePlan.timedOutCaptureMarker(pid = 4321, timeoutSeconds = 5)

        assertTrue(marker.startsWith("logcat capture failed:"), "markers follow the existing failure-marker style")
        assertTrue(marker.contains("pid=4321"))
        assertTrue(marker.contains("5s"))
        assertTrue(
            marker.contains("expired or was interrupted"),
            "the wait can end either way and the result carries neither distinction; the marker must not claim which",
        )
        assertTrue(marker.contains("termination was requested"))
    }

    @Test
    fun `failed marker skips dividers and quotes the first entry even when a diagnostic follows`() {
        val output =
            "--------- beginning of main\n12-13 10:00:00.123  4321  4321 D NodeDb: partial entry\nlogcat: read failed\n"

        val marker = LogcatCapturePlan.failedCaptureMarker(pid = 4321, exitCode = 1, output = output)

        assertFalse(marker.contains("beginning of"), "a buffer divider is not a diagnostic")
        assertTrue(
            "NodeDb: partial entry" in marker,
            "the first non-divider line supplies the marker detail",
        )
        assertFalse(marker.contains("\n"), "a marker is a single export-file line")
    }

    @Test
    fun `failed marker with only dividers falls back to a generic reason`() {
        val marker =
            LogcatCapturePlan.failedCaptureMarker(pid = 4321, exitCode = 2, output = "--------- beginning of main\n")

        assertFalse(marker.contains("beginning of"), "a buffer divider is not a diagnostic")
        assertTrue(marker.contains("no diagnostic output"))
    }

    @Test
    fun `failed export keeps the marker line and retains the merged output verbatim after it`() {
        val output =
            "--------- beginning of main\n12-13 10:00:00.123  4321  4321 D NodeDb: partial entry\nlogcat: read failed\n"

        val export = LogcatCapturePlan.failedCaptureExport(pid = 4321, exitCode = 1, output = output)

        assertEquals(
            "logcat capture failed: pid=4321 exit=1: 12-13 10:00:00.123  4321  4321 D NodeDb: partial entry\n$output",
            export,
            "the marker stays the loud first line; logcat's own output follows it",
        )
        assertEquals(
            "logcat capture failed: pid=4321 exit=2: no diagnostic output",
            LogcatCapturePlan.failedCaptureExport(pid = 4321, exitCode = 2, output = " \n"),
            "a blank output exports the marker alone",
        )
    }

    @Test
    fun `timed out export keeps the marker line and retains the partial output after it`() {
        val output = "--------- beginning of main\n12-13 10:00:00.123  4321  4321 D NodeDb: stalled entry\n"

        val export = LogcatCapturePlan.timedOutCaptureExport(pid = 4321, timeoutSeconds = 5, output = output)

        assertEquals(
            "logcat capture failed: pid=4321: logcat did not finish; its 5s wait expired or was interrupted, " +
                "and termination was requested\n$output",
            export,
            "the marker stays the loud first line; the entries produced before the stall follow it",
        )
        assertEquals(
            "logcat capture failed: pid=4321: logcat did not finish; its 5s wait expired or was interrupted, " +
                "and termination was requested",
            LogcatCapturePlan.timedOutCaptureExport(pid = 4321, timeoutSeconds = 5, output = " \n"),
            "a blank output exports the marker alone",
        )
    }

    @Test
    fun `incomplete marker names the pid and the truncation risk`() {
        val marker = LogcatCapturePlan.incompleteCaptureMarker(pid = 4321)

        assertTrue(marker.startsWith("logcat capture failed:"), "markers follow the existing failure-marker style")
        assertTrue(marker.contains("pid=4321"))
        assertTrue(marker.contains("truncated"), "the marker warns that the entries below it may be truncated")
        assertFalse(marker.contains("\n"), "a marker is a single export-file line")
    }

    @Test
    fun `incomplete export keeps the marker line and retains the collected output verbatim after it`() {
        val output = "--------- beginning of main\n12-13 10:00:00.123  4321  4321 D NodeDb: collected entry\n"

        val export = LogcatCapturePlan.incompleteCaptureExport(pid = 4321, output = output)

        assertEquals(
            "logcat capture failed: pid=4321: the capture's reader did not finish; the entries below may be truncated\n$output",
            export,
            "the marker stays the loud first line; the entries collected so far follow it",
        )
        assertEquals(
            "logcat capture failed: pid=4321: the capture's reader did not finish; the entries below may be truncated",
            LogcatCapturePlan.incompleteCaptureExport(pid = 4321, output = " \n"),
            "a blank output exports the marker alone",
        )
    }
}
