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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.model.isEffectivelyUnmessageable
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.feature.node.list.NodeFilterState
import org.meshtastic.proto.Config

@SingleIn(AppScope::class)
@Inject
open class GetFilteredNodesUseCase(private val nodeRepository: NodeRepository) {
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    open operator fun invoke(filter: NodeFilterState, sort: NodeSortOption): Flow<List<Node>> = nodeRepository
        .getNodes(
            sort = sort,
            filter = filter.filterText,
            includeUnknown = filter.includeUnknown,
            onlyOnline = filter.onlyOnline,
            onlyDirect = filter.onlyDirect,
        )
        .combine(nodeRepository.myNodeInfo) { list, myNodeInfo -> list to myNodeInfo?.myNodeNum }
        .map { (list, ourNum) ->
            list
                .filter { node -> node.isIgnored == filter.showIgnored }
                .filter { node ->
                    if (filter.excludeInfrastructure) {
                        val role = node.user.role

                        @Suppress("DEPRECATION")
                        val infrastructureRoles =
                            listOf(
                                Config.DeviceConfig.Role.ROUTER,
                                Config.DeviceConfig.Role.REPEATER,
                                Config.DeviceConfig.Role.ROUTER_LATE,
                                Config.DeviceConfig.Role.CLIENT_BASE,
                            )
                        role !in infrastructureRoles && !node.isEffectivelyUnmessageable
                    } else {
                        true
                    }
                }
                // The raw signing flag, not the version-gated indicator: the filter answers "has the radio verified
                // this node's signature", which is what the badge beside it claims.
                .filter { node -> if (filter.onlySigned) node.signsPackets else true }
                .filter { node -> if (filter.onlyEncrypted) node.hasPKC && !node.mismatchKey else true }
                .filter { node -> if (filter.excludeMqtt) !node.viaMqtt else true }
                // The connected node is never unreachable from itself, and both row renderers already exempt it.
                .filter { node ->
                    if (filter.excludeUnheard) !node.isUnheardOnCurrentLora || node.num == ourNum else true
                }
        }
}
