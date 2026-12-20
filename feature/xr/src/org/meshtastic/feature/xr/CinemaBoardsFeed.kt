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
package org.meshtastic.feature.xr

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.ui.board.BoardsSnapshot

/** Where the cinema's wall boards read live mesh data; the app hands one to [CinemaBoardsSource]. */
fun interface CinemaBoardsFeed {
    /** The boards' data as it changes, following [focusNodeNum] when the user picked a node. */
    fun boards(focusNodeNum: Int?): Flow<BoardsSnapshot>
}

/** The feed the wall boards read, set by the app; with none the cinema shows no boards. */
@SingleIn(AppScope::class)
@Inject
class CinemaBoardsSource {
    val feed = MutableStateFlow<CinemaBoardsFeed?>(null)
}
