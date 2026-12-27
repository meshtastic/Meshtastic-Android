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
}
