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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import org.meshtastic.core.repository.LiveUpdateMode
import org.meshtastic.core.repository.LiveUpdatePrefs

/** Turns the Live Update mode off when the notification's Stop action arrives; any other action is ignored. */
class LiveUpdateStopHandler(private val prefs: LiveUpdatePrefs) {

    fun handle(action: String?) {
        if (action != ACTION_STOP) {
            Logger.w { "LiveUpdateStopReceiver: ignoring $action" }
            return
        }
        prefs.setMode(LiveUpdateMode.Off)
    }

    companion object {
        const val ACTION_STOP = "org.meshtastic.app.STOP_LIVE_UPDATE"
    }
}
