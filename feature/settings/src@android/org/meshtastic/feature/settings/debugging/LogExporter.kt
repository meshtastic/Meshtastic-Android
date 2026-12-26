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
 * Captures this app's logcat with the explicit buffers and format from [LogcatCapturePlan.argv], scoped to this process
 * id via `--pid` (API 24+, minSdk is 26). [captureLogcat] drains the merged stdout/stderr stream concurrently while the
 * process runs and waits up to the capture deadline on the caller thread; at the deadline it requests termination and
 * runs a separate bounded reap and drain cleanup. A successful capture exports logcat's output verbatim; an empty
 * capture exports one marker line, and failed, timed-out or incomplete captures export a marker followed by the output
 * collected before the capture ended.
 */
internal actual fun captureAppLogcat(): LogcatCapture = captureLogcat(
    pid = android.os.Process.myPid(),
    timeoutSeconds = LOGCAT_TIMEOUT_SECONDS,
    lineCap = LOGCAT_LINE_CAP,
)

private const val LOGCAT_LINE_CAP = 5000

private const val LOGCAT_TIMEOUT_SECONDS = 5L
