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
package org.meshtastic.desktop.windows

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import org.meshtastic.core.datastore.di.CorePreferencesDataStore
import org.meshtastic.core.navigation.PanelTarget
import java.io.IOException

/** What the desktop windows beside the main one looked like at the last quit. */
internal data class SavedWindows(
    val panels: List<PanelTarget>,
    val panelBounds: Map<PanelTarget, SavedBounds>,
    val boards: List<BoardKind>,
    val boardPlacements: Map<BoardKind, BoardPlacement>,
)

/** Persists the open panel windows, the pinned boards and each one's geometry. */
@SingleIn(AppScope::class)
@Inject
class DesktopWindowStore(private val dataStore: CorePreferencesDataStore) {

    internal suspend fun load(): SavedWindows {
        // An unreadable store reopens nothing rather than failing the launch.
        val prefs =
            try {
                dataStore.data.first()
            } catch (e: IOException) {
                Logger.w(e) { "Could not read saved desktop windows" }
                emptyPreferences()
            }
        val panels = prefs[OPEN_PANELS].orEmpty().lines().mapNotNull(::panelTargetOf)
        val boards =
            prefs[OPEN_BOARDS].orEmpty().split(",").mapNotNull { name ->
                BoardKind.entries.firstOrNull { it.name == name }
            }
        return SavedWindows(
            panels = panels,
            panelBounds = savedPanelBounds(prefs),
            boards = boards,
            boardPlacements = BoardKind.entries.associateWith { BoardPlacement.decode(prefs[boardKey(it)]) },
        )
    }

    private fun savedPanelBounds(prefs: Preferences): Map<PanelTarget, SavedBounds> = prefs
        .asMap()
        .entries
        .mapNotNull { (key, value) ->
            val target = key.name.takeIf { it.startsWith(PANEL_BOUNDS_PREFIX) }?.removePrefix(PANEL_BOUNDS_PREFIX)
            val bounds = SavedBounds.decode(value as? String)
            target?.let(::panelTargetOf)?.let { t -> bounds?.let { t to it } }
        }
        .toMap()

    internal suspend fun setOpenPanels(panels: List<PanelTarget>) = write {
        it[OPEN_PANELS] = panels.joinToString("\n") { p -> p.deepLinkPath }
        val kept = panels.mapTo(mutableSetOf()) { p -> panelBoundsKey(p).name }
        it.asMap()
            .keys
            .filter { key -> key.name.startsWith(PANEL_BOUNDS_PREFIX) && key.name !in kept }
            .forEach { key -> it.remove(key) }
    }

    internal suspend fun setPanelBounds(target: PanelTarget, bounds: SavedBounds) = write {
        it[panelBoundsKey(target)] = bounds.encode()
    }

    internal suspend fun setOpenBoards(boards: Collection<BoardKind>) = write {
        it[OPEN_BOARDS] = boards.joinToString(",") { b -> b.name }
    }

    internal suspend fun setBoardPlacement(kind: BoardKind, placement: BoardPlacement) = write {
        it[boardKey(kind)] = placement.encode()
    }

    private suspend fun write(change: suspend (MutablePreferences) -> Unit) {
        try {
            dataStore.edit(change)
        } catch (e: IOException) {
            Logger.w(e) { "Could not save desktop windows" }
        }
    }

    private companion object {
        val OPEN_PANELS = stringPreferencesKey("desktop_open_panels")
        val OPEN_BOARDS = stringPreferencesKey("desktop_open_boards")
        const val PANEL_BOUNDS_PREFIX = "desktop_panel_bounds_"

        fun panelBoundsKey(target: PanelTarget): Preferences.Key<String> =
            stringPreferencesKey(PANEL_BOUNDS_PREFIX + target.deepLinkPath)

        fun boardKey(kind: BoardKind): Preferences.Key<String> = stringPreferencesKey("desktop_board_${kind.name}")
    }
}
