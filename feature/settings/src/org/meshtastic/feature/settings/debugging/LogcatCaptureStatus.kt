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
 * What a finished app-log capture means to the viewer. A [Plain] capture lists its entries alone; every other status
 * renders a localized status line above the entries the capture collected, so the English export markers stay in the
 * exported file and never appear as on-screen text.
 */
internal sealed interface LogcatCaptureStatus {
    /** logcat exited 0 and produced entries: a plain capture with nothing to explain. */
    data object Plain : LogcatCaptureStatus

    /** logcat exited 0 but produced no entries — a fresh pid (restarted process, rotated logs) has no history. */
    data object Empty : LogcatCaptureStatus

    /** logcat exited nonzero, almost always because the flag set is invalid on this OS release. */
    data class Failed(val exitCode: Int) : LogcatCaptureStatus

    /** The capture could not be started (unknown command, closed descriptor). */
    data object Unstartable : LogcatCaptureStatus

    /**
     * The capture's wait ended without logcat finishing. The status shown for it stays neutral between an expired wait
     * and an interrupted one because [LogcatProcessResult.TimedOut] carries neither distinction.
     */
    data object TimedOut : LogcatCaptureStatus

    /** The capture's reader did not finish draining the stream; the entries collected so far may be truncated. */
    data object Incomplete : LogcatCaptureStatus
}
