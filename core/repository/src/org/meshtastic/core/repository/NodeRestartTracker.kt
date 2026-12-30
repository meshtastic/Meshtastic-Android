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
package org.meshtastic.core.repository

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Tracks the windows in which the locally connected node is expected to restart (a config save the firmware applies
 * with a reboot, or an explicit reboot command). While any window is open, an observed transport disconnect is the
 * expected consequence of a restart — the UI presents "restarting" instead of the alarming disconnected state, and the
 * foreground-service notification stays on a connecting presentation.
 *
 * Windows are independent: every [expectRestart] call opens its own window with its own lifetime, so overlapping
 * actions (say, a settings reboot still pending when a firmware flow arms its own window and then refuses it) do not
 * extend, re-base, or erase each other. A window closes when its own action turns out not to restart the node
 * ([RestartWindow.cancel]), when its own lifetime runs out, or when the node comes back and [onConnected] closes all of
 * them — after that, a persisting disconnect is a real problem and is shown as one.
 */
class NodeRestartTracker(private val scope: CoroutineScope) {

    private val _restartExpected = MutableStateFlow(false)

    /** True while any node restart (and its transport disconnect) is expected. */
    val restartExpected: StateFlow<Boolean> = _restartExpected.asStateFlow()

    // Serializes the windows' non-suspending transitions on every platform. Publication stays inside the monitor so
    // concurrent arm/cancel/expiry transitions cannot publish a stale value, while the reentrant monitor lets an
    // inline StateFlow collector call back into the tracker without deadlocking. Expiry jobs are started outside the
    // transition, and an expiry re-entering through a nested callback only takes the same reentrant monitor.
    private val windowLock = SynchronizedObject()

    /** The open windows: token -> expiry job. Tokens are never reused, so a token identifies exactly one window. */
    private val openWindows = HashMap<Long, Job>()

    private var nextToken = 0L

    /**
     * Opens an independent expected-restart window. Call at the moment the restart-causing action is sent. Returns the
     * window this call opened: [RestartWindow.cancel] closes it again when this action turned out not to restart the
     * node, without touching any other open window — a later call neither extends this window's lifetime nor makes this
     * handle able to close that later one.
     */
    fun expectRestart(window: Duration = DEFAULT_WINDOW): RestartWindow {
        val (token, expiry) =
            synchronized(windowLock) {
                val newToken = ++nextToken
                val expiryJob =
                    scope.launch(start = CoroutineStart.LAZY) {
                        delay(window)
                        closeWindow(newToken)
                    }
                openWindows[newToken] = expiryJob
                _restartExpected.value = true
                newToken to expiryJob
            }
        expiry.start()
        return RestartWindow(token)
    }

    /** Closes every open window; call when the node is fully back online (config handshake complete). */
    fun onConnected() {
        val expiries =
            synchronized(windowLock) {
                val expiries = openWindows.values.toList()
                openWindows.clear()
                _restartExpected.value = false
                expiries
            }
        expiries.forEach { it.cancel() }
    }

    /**
     * Closes the window [token] opened, if it is still open, and settles the state; returns the closed window's expiry
     * job so the caller can stop it outside the guard. Returns null when the window already closed — a stale handle or
     * a stale expiry must not close what it did not open, or flip the state under a remaining window.
     */
    private fun closeWindow(token: Long): Job? = synchronized(windowLock) {
        val expiry = openWindows.remove(token)
        if (expiry != null && openWindows.isEmpty()) {
            _restartExpected.value = false
        }
        expiry
    }

    /** The expected-restart window one [expectRestart] call opened. */
    inner class RestartWindow(private val token: Long) {
        /** Closes the window this handle opened; every other window stays open with its own lifetime. */
        fun cancel() {
            closeWindow(token)?.cancel()
        }
    }

    companion object {
        /** Covers reboot delay (~5s), boot (~10-25s), reconnect and config sync (~10-30s) with headroom. */
        val DEFAULT_WINDOW = 90.seconds
    }
}
