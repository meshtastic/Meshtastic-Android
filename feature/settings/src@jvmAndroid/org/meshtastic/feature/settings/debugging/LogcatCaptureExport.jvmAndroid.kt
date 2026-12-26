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

import co.touchlab.kermit.Logger

/**
 * The capture's wiring, parameterized on the launch so the JVM suite can exercise it end to end: the plan's
 * [LogcatCapturePlan.argv] is what executes at the requested timeout, and the result is diagnosed and mapped in a
 * single pass to the two views one capture yields — the [LogcatCaptureStatus] with the collected entries the viewer
 * shows, and the export text its contract states (logcat's output verbatim for a successful capture, one loud marker
 * line for a launch failure or an empty capture, and a marker followed by the collected output for failed, timed-out or
 * incomplete captures). A finished capture is classified once, feeding both views; the timed-out wording stays neutral
 * between an expired wait and an interrupted one because [LogcatProcessResult.TimedOut] carries neither distinction.
 */
internal fun captureLogcat(
    pid: Int,
    timeoutSeconds: Long,
    lineCap: Int,
    launch: (argv: List<String>, timeoutSeconds: Long) -> LogcatProcessResult = ::runBoundedLogcatCapture,
): LogcatCapture = when (val result = launch(LogcatCapturePlan.argv(pid, lineCap), timeoutSeconds)) {
    is LogcatProcessResult.LaunchFailed -> {
        Logger.e(result.error) { "Failed to capture logcat" }
        LogcatCapture(
            status = LogcatCaptureStatus.Unstartable,
            entries = "",
            exportText = "logcat capture failed: pid=$pid: ${result.error.message}",
        )
    }

    is LogcatProcessResult.TimedOut -> {
        Logger.w {
            "Logcat capture for pid $pid ended without finishing; its $timeoutSeconds s wait expired or was interrupted"
        }
        LogcatCapture(
            status = LogcatCaptureStatus.TimedOut,
            entries = result.output,
            exportText = LogcatCapturePlan.timedOutCaptureExport(pid, timeoutSeconds, result.output),
        )
    }

    is LogcatProcessResult.Incomplete -> {
        Logger.w { "Logcat capture for pid $pid ended with an unfinished reader" }
        LogcatCapture(
            status = LogcatCaptureStatus.Incomplete,
            entries = result.output,
            exportText = LogcatCapturePlan.incompleteCaptureExport(pid, result.output),
        )
    }

    is LogcatProcessResult.Finished ->
        when (val outcome = LogcatCapturePlan.classify(exitCode = result.exitCode, output = result.output)) {
            is LogcatCaptureOutcome.Ok -> LogcatCapture.plain(outcome.output)

            LogcatCaptureOutcome.Empty -> {
                Logger.w { "Logcat capture returned no entries for pid $pid" }
                LogcatCapture(
                    status = LogcatCaptureStatus.Empty,
                    entries = "",
                    exportText = LogcatCapturePlan.emptyCaptureMarker(pid),
                )
            }

            is LogcatCaptureOutcome.Failed -> {
                Logger.e { "Logcat exited ${outcome.exitCode} for pid $pid" }
                LogcatCapture(
                    status = LogcatCaptureStatus.Failed(outcome.exitCode),
                    entries = outcome.output,
                    exportText = LogcatCapturePlan.failedCaptureExport(pid, outcome.exitCode, outcome.output),
                )
            }
        }
}
