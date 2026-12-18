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
import java.util.concurrent.TimeUnit

/**
 * Dumps this app's own logcat via [LogcatCapturePlan.argv]: explicit buffers (main, system, crash, events) in the
 * threadtime format, filtered to our process id via `--pid` (API 24+, minSdk is 26). Without READ_LOGS the OS already
 * limits us to our own entries, but `--pid` guarantees it even if that permission is ever granted (e.g. via adb on an
 * emulator) so a shared bug report can't leak other apps' logs — and it stays on regardless of which buffers are
 * requested. Best-effort: the capture outcome is classified via [LogcatCapturePlan.classify] — an empty capture (a
 * fresh pid after a restart has no history) and a nonzero logcat exit both export as loud single-line markers carrying
 * pid, exit code and reason, so a silent App Logcat section always means a quiet incident; a successful capture returns
 * logcat's output verbatim. ProcessBuilder with a merged stderr avoids a pipe-buffer deadlock, and the bounded wait
 * keeps a stuck capture from tying up the IO thread.
 */
actual fun captureAppLogcat(): String {
    val pid = android.os.Process.myPid()
    return try {
        val process = ProcessBuilder(LogcatCapturePlan.argv(pid, LOGCAT_LINE_CAP)).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(LOGCAT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            Logger.w { "Logcat capture for pid $pid outlived the $LOGCAT_TIMEOUT_SECONDS s wait" }
            LogcatCapturePlan.timedOutCaptureExport(pid, LOGCAT_TIMEOUT_SECONDS, output)
        } else {
            when (val outcome = LogcatCapturePlan.classify(exitCode = process.exitValue(), output = output)) {
                is LogcatCaptureOutcome.Ok -> outcome.output

                LogcatCaptureOutcome.Empty -> {
                    Logger.w { "Logcat capture returned no entries for pid $pid" }
                    LogcatCapturePlan.emptyCaptureMarker(pid)
                }

                is LogcatCaptureOutcome.Failed -> {
                    Logger.e { "Logcat exited ${outcome.exitCode} for pid $pid" }
                    LogcatCapturePlan.failedCaptureExport(pid, outcome.exitCode, outcome.output)
                }
            }
        }
    } catch (e: java.io.IOException) {
        Logger.e(e) { "Failed to capture logcat" }
        "logcat capture failed: pid=$pid: ${e.message}"
    }
}

private const val LOGCAT_LINE_CAP = 5000
private const val LOGCAT_TIMEOUT_SECONDS = 5L
