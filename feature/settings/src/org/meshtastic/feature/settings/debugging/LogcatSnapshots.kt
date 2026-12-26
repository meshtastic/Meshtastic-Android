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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Owns the logcat viewer's refreshes and the snapshot they publish. Starting a refresh supersedes the one in flight
 * twice over: its job is cancelled, and a refresh publishes only while its ticket is the newest — a capture that cannot
 * be interrupted (the blocking capture run on its I/O dispatcher ignores cancellation) keeps running to its own bounded
 * end, and its result is dropped instead of published. While the newest capture is in flight the snapshot holds the
 * last published capture.
 *
 * The mutable state is touched only on [scope]'s dispatcher: [refresh] must be called from that dispatcher (the
 * viewer's composition scope and the tests' dispatcher both satisfy this), and the publish path runs on it through
 * [launch].
 *
 * An exception from [capture] propagates to the scope as any launched failure; the class adds no error handling.
 */
internal class LogcatSnapshots(private val scope: CoroutineScope, private val capture: suspend () -> LogcatCapture) {
    private val _snapshot = MutableStateFlow<LogcatCapture?>(null)

    /** The last published capture, null until a refresh lands. */
    val snapshot: StateFlow<LogcatCapture?> = _snapshot

    /** The ticket of the refresh started most recently; a superseded refresh's ticket can never catch up. */
    private var newestTicket = 0

    private var inFlight: Job? = null

    /** Starts a refresh, superseding the one in flight. */
    fun refresh() {
        inFlight?.cancel()
        val ticket = ++newestTicket
        inFlight = scope.launch {
            val captured = capture()
            if (ticket == newestTicket) _snapshot.value = captured
        }
    }
}
