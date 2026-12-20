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
package org.meshtastic.app.xr

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.ui.board.BoardsSnapshot
import org.meshtastic.core.ui.board.BoardsSources
import org.meshtastic.core.ui.board.boardsFeed
import org.meshtastic.feature.xr.CinemaBoardsFeed
import org.meshtastic.feature.xr.CinemaBoardsSource

/** Feeds the cinema's wall boards from the shared boards feed. */
@SingleIn(AppScope::class)
@Inject
class CinemaBoardsHost(
    nodeRepository: NodeRepository,
    meshLogRepository: MeshLogRepository,
    connectionStateProvider: ConnectionStateProvider,
    localeUnitsProvider: LocaleUnitsProvider,
    private val boardsSource: CinemaBoardsSource,
    private val dispatchers: CoroutineDispatchers,
) : CinemaBoardsFeed {
    private val sources = BoardsSources(nodeRepository, meshLogRepository, connectionStateProvider, localeUnitsProvider)

    /** Hands this to the cinema. */
    fun start() {
        boardsSource.feed.value = this
    }

    override fun boards(focusNodeNum: Int?): Flow<BoardsSnapshot> =
        boardsFeed(sources, focusNodeNum = focusNodeNum).flowOn(dispatchers.default)
}
