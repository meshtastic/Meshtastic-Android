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
package org.meshtastic.feature.node.domain.usecase

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.feature.node.list.NodeFilterState

/** Answers every filter and sort with [nodes], and records each ask in [requests]. */
class FakeGetFilteredNodesUseCase : GetFilteredNodesUseCase(FakeNodeRepository()) {
    var nodes: Flow<List<Node>> = MutableStateFlow(emptyList())
    val requests = mutableListOf<Pair<NodeFilterState, NodeSortOption>>()

    override fun invoke(filter: NodeFilterState, sort: NodeSortOption): Flow<List<Node>> {
        requests += filter to sort
        return nodes
    }
}
