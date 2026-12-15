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
package org.meshtastic.core.testing.location

import kotlinx.coroutines.CoroutineScope
import org.meshtastic.core.repository.MeshLocationManager
import org.meshtastic.proto.Position

/** Counting [MeshLocationManager]: no location source runs. */
class FakeMeshLocationManager : MeshLocationManager {
    var startCount = 0
        private set

    var restartCount = 0
        private set

    var stopCount = 0
        private set

    /** The send function handed to the latest [start]; a test calls it to play the location source's fix. */
    var sendPosition: (suspend (Position) -> Boolean)? = null
        private set

    override fun start(scope: CoroutineScope, sendPositionFn: suspend (Position) -> Boolean) {
        startCount++
        sendPosition = sendPositionFn
    }

    override fun restart() {
        restartCount++
    }

    override fun stop() {
        stopCount++
    }
}
