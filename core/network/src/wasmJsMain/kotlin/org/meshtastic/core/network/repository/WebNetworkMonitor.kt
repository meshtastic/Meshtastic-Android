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
package org.meshtastic.core.network.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.browser.window
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.w3c.dom.events.Event

/**
 * Backed by `navigator.onLine` plus the `window` `online`/`offline` events
 * (https://developer.mozilla.org/en-US/docs/Web/API/Navigator/onLine), both provided by `kotlinx-browser`.
 *
 * Each listener is held in a `val` so `removeEventListener` receives the same reference `addEventListener` did.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class WebNetworkMonitor : NetworkMonitor {
    override val networkAvailable: Flow<Boolean> = callbackFlow {
        trySend(window.navigator.onLine)
        val onOnline: (Event) -> Unit = { trySend(true) }
        val onOffline: (Event) -> Unit = { trySend(false) }
        window.addEventListener("online", onOnline)
        window.addEventListener("offline", onOffline)
        awaitClose {
            window.removeEventListener("online", onOnline)
            window.removeEventListener("offline", onOffline)
        }
    }
}
