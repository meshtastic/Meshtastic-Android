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

import java.io.IOException

/** How a bounded logcat capture process run ended. */
internal sealed interface LogcatProcessResult {
    /** The process exited; [exitCode] and the merged [output] feed [LogcatCapturePlan.classify]. */
    data class Finished(val exitCode: Int, val output: String) : LogcatProcessResult

    /**
     * The capture's wait ended without the child exiting — it expired, or it was interrupted while the child was alive;
     * the type carries neither distinction. Termination was requested and the reap waits a bounded grace, so a returned
     * capture does not establish that the child exited; [output] is whatever it produced in time.
     */
    data class TimedOut(val output: String) : LogcatProcessResult

    /**
     * The reader never reached the end of the stream — it was still draining past its grace, or it stopped early on a
     * torn-down pipe; [output] is whatever was collected in time and may be truncated.
     */
    data class Incomplete(val output: String) : LogcatProcessResult

    /** The process could not be started (unknown command, closed descriptor). */
    data class LaunchFailed(val error: IOException) : LogcatProcessResult
}
