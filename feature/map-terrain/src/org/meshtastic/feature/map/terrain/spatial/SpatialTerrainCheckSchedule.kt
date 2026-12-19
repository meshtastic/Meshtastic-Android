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
package org.meshtastic.feature.map.terrain.spatial

/**
 * When the app checks the mesh's area for its offline terrain on its own: once soon after launch, once after each new
 * connection, then every [INTERVAL_MILLIS] while a radio is connected (the mesh only changes while one is).
 */
class SpatialTerrainCheckSchedule {
    var lastCheckMillis: Long? = null
        private set

    private var seenRadio: Int? = null
    private var connectedSinceCheck = false
    private var beforeCheck: Before? = null

    private class Before(val lastCheckMillis: Long?, val connectedSinceCheck: Boolean)

    /**
     * Called on every tick with the connected radio. True when the area should be checked now. [canCheck] is false
     * while a check could not act, and a check that came due meanwhile stays pending.
     */
    fun shouldCheck(nowMillis: Long, radio: Int?, canCheck: Boolean): Boolean {
        if (radio != seenRadio) {
            seenRadio = radio
            if (radio != null) connectedSinceCheck = true
        }
        val last = lastCheckMillis
        val due =
            canCheck && (last == null || connectedSinceCheck || (radio != null && nowMillis - last >= INTERVAL_MILLIS))
        if (due) {
            beforeCheck = Before(last, connectedSinceCheck)
            lastCheckMillis = nowMillis
            connectedSinceCheck = false
        }
        return due
    }

    /** Takes back the last check when it couldn't read the mesh, so the next tick tries again. */
    fun undoLastCheck() {
        val before = beforeCheck ?: return
        lastCheckMillis = before.lastCheckMillis
        connectedSinceCheck = connectedSinceCheck || before.connectedSinceCheck
        beforeCheck = null
    }

    companion object {
        const val INTERVAL_MILLIS = 300_000L
    }
}
