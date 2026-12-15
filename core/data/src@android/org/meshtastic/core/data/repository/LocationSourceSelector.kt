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
package org.meshtastic.core.data.repository

/**
 * Chooses between Play services' fused provider and the platform's. [startFused] returns what stops it, null when Play
 * services cannot serve, and reports a refusal that arrives after it returned to its argument; that refusal starts the
 * platform unless [stop] has run.
 */
internal class LocationSourceSelector(
    private val startFused: (onFailure: (Exception) -> Unit) -> AutoCloseable?,
    private val onFusedServing: () -> Unit,
    private val startPlatform: () -> Unit,
    private val stopPlatform: () -> Unit,
    private val onError: (Exception) -> Unit,
) {
    // A late Play services refusal may start the platform providers, so starting and stopping them share a lock.
    private val platformLock = Any()
    private var stopped = false
    private var fusedHandle: AutoCloseable? = null

    @Suppress("TooGenericExceptionCaught")
    fun start() {
        try {
            fusedHandle = startFused { requestPlatform() }
            if (fusedHandle != null) onFusedServing() else requestPlatform()
        } catch (e: Exception) {
            onError(e)
        }
    }

    fun stop() {
        fusedHandle?.close()
        synchronized(platformLock) {
            stopped = true
            stopPlatform()
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun requestPlatform() = synchronized(platformLock) {
        if (stopped) return@synchronized
        try {
            startPlatform()
        } catch (e: Exception) {
            onError(e)
        }
    }
}
