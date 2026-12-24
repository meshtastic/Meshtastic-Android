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
package org.meshtastic.app.map.component

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.meshtastic.app.map.offline.pmtiles.OfflineRegion
import org.meshtastic.core.model.Node
import org.meshtastic.feature.coverage.LinkProfileHost
import org.meshtastic.feature.coverage.rememberLinkProfiler
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.TerrainTileStore
import org.meshtastic.proto.ChannelSet

/** The line of sight sheet for the Google map, reading the terrain of downloaded [regions] with no connection. */
@Composable
internal fun LinkProfileSlot(
    link: LinkProfileNodes,
    regions: List<OfflineRegion>,
    terrainStore: (String) -> TerrainTileStore,
    onDismiss: () -> Unit,
) {
    val offlineTerrain =
        remember(regions) {
            regions
                .filter { it.hasTerrain }
                .map {
                    RegionTerrain(
                        store = terrainStore(it.id),
                        bounds = GeoBounds(it.southLat, it.westLon, it.northLat, it.eastLon),
                    )
                }
        }
    LinkProfileHost(link.nodes, link.ourNode, link.channelSet, rememberLinkProfiler(offlineTerrain), onDismiss)
}

/** What the sheet picks between: the nodes with a position, ours, and the channels the frequency comes from. */
internal class LinkProfileNodes(val nodes: List<Node>, val ourNode: Node?, val channelSet: ChannelSet?)
