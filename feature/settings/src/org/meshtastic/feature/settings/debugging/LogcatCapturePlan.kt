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

/**
 * Builds the logcat argv for an app-side capture. Pure Kotlin so the capture contract is unit-testable on every target;
 * the Android actual ([captureAppLogcat]) turns the argv into a bounded process run.
 */
internal object LogcatCapturePlan {

    /**
     * A deterministic, diagnosis-grade capture of this process's log entries.
     *
     * The buffer set is named explicitly because logcat's implicit default is whatever the capturing OS release happens
     * to pick, which lets two exports of the same incident disagree on what was collected. `events` is included
     * deliberately: without READ_LOGS an unprivileged reader only ever sees this process's own entries, so requesting
     * it adds deterministic context without widening what a shared export can leak; `kernel` is not readable
     * unprivileged and is not requested. `-v threadtime` is the bugreport-standard format — every entry carries its
     * thread id, which the reconnect and ANR analysis of an export needs to correlate callers.
     */
    fun argv(pid: Int, lineCap: Int): List<String> = listOf(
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
        "--pid=$pid",
        "-t",
        "$lineCap",
    )

    /**
     * Classifies a finished capture from its exit code and merged output. A nonzero exit is almost always an invalid
     * flag set — a programming error that must stay loud rather than export as plausible-looking silence. Output with
     * no entry line at a zero exit is the restarted-process shape: a fresh pid has no history. The buffer dividers
     * logcat prints between buffers are not entries, so output carrying only them classifies as empty rather than
     * exporting divider-only silence as a capture.
     */
    fun classify(exitCode: Int, output: String): LogcatCaptureOutcome = when {
        exitCode != 0 -> LogcatCaptureOutcome.Failed(exitCode, output)
        hasEntryLines(output) -> LogcatCaptureOutcome.Ok(output)
        else -> LogcatCaptureOutcome.Empty
    }

    /** True when [output] carries at least one entry line: non-blank and not a buffer divider. */
    private fun hasEntryLines(output: String) =
        output.lineSequence().any { it.isNotBlank() && !BUFFER_DIVIDER.containsMatchIn(it) }

    /** Loud single-line marker exported in place of a capture that produced no entries. */
    fun emptyCaptureMarker(pid: Int): String =
        "$MARKER_PREFIX pid=$pid exit=0: no entries for this process (restarted or rotated)"

    /**
     * Summarizes a failed capture with the first non-blank line after skipping buffer dividers. In the merged stream an
     * entry can precede logcat's own diagnostic, so [failedCaptureExport] retains the full output after the marker.
     */
    fun failedCaptureMarker(pid: Int, exitCode: Int, output: String): String {
        val detail =
            output.lineSequence().firstOrNull { it.isNotBlank() && !BUFFER_DIVIDER.containsMatchIn(it) }?.trim()
                ?: "no diagnostic output"
        return "$MARKER_PREFIX pid=$pid exit=$exitCode: $detail"
    }

    /**
     * Loud single-line marker for a capture whose wait ended without logcat finishing. The wording stays neutral
     * between an expired wait and an interrupted one because the capture result carries neither distinction — only that
     * the child was alive at the stop and termination was requested.
     */
    fun timedOutCaptureMarker(pid: Int, timeoutSeconds: Long): String =
        "$MARKER_PREFIX pid=$pid: logcat did not finish; its ${timeoutSeconds}s wait expired or was interrupted, " +
            "and termination was requested"

    /** Loud single-line marker exported in place of a capture whose reader did not finish draining the stream. */
    fun incompleteCaptureMarker(pid: Int): String =
        "$MARKER_PREFIX pid=$pid: the capture's reader did not finish; the entries below may be truncated"

    /**
     * The incomplete capture's export text: the loud marker line first, then the merged stream verbatim — the entries
     * collected before the grace ran out are the incident's evidence and keep their place in the export instead of
     * vanishing behind the marker or exporting as a clean capture.
     */
    fun incompleteCaptureExport(pid: Int, output: String): String {
        val marker = incompleteCaptureMarker(pid)
        return if (output.isBlank()) marker else "$marker\n$output"
    }

    /**
     * The failed capture's export text: the loud marker line first, then the merged stream verbatim — a capture that
     * exited nonzero after producing entries keeps them for diagnosis instead of exporting as a bare marker.
     */
    fun failedCaptureExport(pid: Int, exitCode: Int, output: String): String {
        val marker = failedCaptureMarker(pid, exitCode, output)
        return if (output.isBlank()) marker else "$marker\n$output"
    }

    /**
     * The timed-out capture's export text: the loud marker line first, then the merged stream verbatim — the entries
     * logcat produced before the capture ended are the incident's evidence and keep their place in the export instead
     * of vanishing behind the marker.
     */
    fun timedOutCaptureExport(pid: Int, timeoutSeconds: Long, output: String): String {
        val marker = timedOutCaptureMarker(pid, timeoutSeconds)
        return if (output.isBlank()) marker else "$marker\n$output"
    }

    /** A `--------- beginning of <buffer>` section divider printed between buffers during a capture. */
    private val BUFFER_DIVIDER = Regex("^\\s*-{5,}\\s+beginning of\\b")

    private const val MARKER_PREFIX = "logcat capture failed:"
}

/** Outcome of classifying a finished logcat capture. */
internal sealed interface LogcatCaptureOutcome {
    /** logcat exited 0 and produced at least one non-blank line; [output] exports verbatim. */
    data class Ok(val output: String) : LogcatCaptureOutcome

    /** logcat exited 0 but produced no entries — a fresh pid (restarted process, rotated logs) has no history. */
    data object Empty : LogcatCaptureOutcome

    /**
     * logcat exited nonzero, almost always because the flag set is invalid on this OS release. [output] is the merged
     * stream (stderr is redirected into it) and usually carries logcat's diagnostic line.
     */
    data class Failed(val exitCode: Int, val output: String) : LogcatCaptureOutcome
}
