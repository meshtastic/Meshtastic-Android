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
package org.meshtastic.desktop.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.meshtastic.core.datastore.di.CorePreferencesDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import java.io.IOException

/**
 * Persists and restores desktop window geometry (position and size) across application restarts.
 *
 * Backed by the `CorePreferencesDataStore` [DataStore] instance. Window bounds are written atomically via
 * [setWindowBounds] and read back with [savedWindowBounds].
 */
@SingleIn(AppScope::class)
@Inject
class DesktopPreferencesDataSource(private val dataStore: CorePreferencesDataStore, dispatchers: CoroutineDispatchers) {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)

    /** Window geometry in dp; [x] and [y] are NaN when no position is saved. */
    data class WindowBounds(val width: Float, val height: Float, val x: Float, val y: Float)

    /** Reads the store itself: a StateFlow seeded with defaults would hand those back before the store has loaded. */
    suspend fun savedWindowBounds(): WindowBounds {
        // An unreadable store opens the window at the defaults rather than not at all.
        val prefs =
            try {
                dataStore.data.first()
            } catch (e: IOException) {
                Logger.w(e) { "Could not read saved window bounds; using defaults" }
                emptyPreferences()
            }
        return WindowBounds(
            width = prefs[WINDOW_WIDTH] ?: DEFAULT_WIDTH,
            height = prefs[WINDOW_HEIGHT] ?: DEFAULT_HEIGHT,
            x = prefs[WINDOW_X] ?: Float.NaN,
            y = prefs[WINDOW_Y] ?: Float.NaN,
        )
    }

    fun setWindowBounds(width: Float, height: Float, x: Float, y: Float) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[WINDOW_WIDTH] = width
                prefs[WINDOW_HEIGHT] = height
                prefs[WINDOW_X] = x
                prefs[WINDOW_Y] = y
            }
        }
    }

    companion object {
        val WINDOW_WIDTH = floatPreferencesKey("window_width")
        val WINDOW_HEIGHT = floatPreferencesKey("window_height")
        val WINDOW_X = floatPreferencesKey("window_x")
        val WINDOW_Y = floatPreferencesKey("window_y")
        private const val DEFAULT_WIDTH = 1024f
        private const val DEFAULT_HEIGHT = 768f
    }
}
