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
package org.meshtastic.core.testing.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.repository.TakServerIntegration

/**
 * Counting [TakServerIntegration]: [isRunning] only changes when a test assigns it, as a failed start would leave it.
 */
class FakeTakServerIntegration : TakServerIntegration {
    override var isRunning: StateFlow<Boolean> = MutableStateFlow(false)

    var startCount = 0
        private set

    var stopCount = 0
        private set

    /** Runs inside every [start] after it is counted. */
    var onStart: (CoroutineScope) -> Unit = {}

    /** Runs inside every [stop] after it is counted. */
    var onStop: () -> Unit = {}

    override fun start(scope: CoroutineScope) {
        startCount++
        onStart(scope)
    }

    override fun stop() {
        stopCount++
        onStop()
    }
}
