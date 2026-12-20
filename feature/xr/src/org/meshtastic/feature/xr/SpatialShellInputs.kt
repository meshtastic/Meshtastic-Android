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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CoroutineDispatcher
import org.meshtastic.core.navigation.DockedPanel
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.xr.showcase.ShowcaseSource

/** What [SpatialShell] draws from: the mesh, the map's sources and settings, and the dispatchers its work runs on. */
@Immutable
data class SpatialShellInputs(
    val nodes: List<SpatialNodeSnapshot>,
    val waypoints: List<SpatialWaypointSnapshot>,
    val imagery: List<TerrainImagery>,
    val buildings: TerrainBuildingSource?,
    val route: TerrainRoute?,
    val contourUnits: ContourUnits,
    val buildDispatcher: CoroutineDispatcher,
    val ioDispatcher: CoroutineDispatcher,
    val terrainRegions: suspend () -> List<RegionTerrain>,
    val frequencyMHz: Double,
    val unreadMessages: UnreadMessages?,
    val meshLinks: List<TerrainLink>,
    /** What the table's node card and route picker show; null leaves them off. */
    val cards: TableCardSource? = null,
    /** Draws a docked panel's back stack; null docks nothing. */
    val panelContent: (@Composable (DockedPanel) -> Unit)? = null,
    /** What the Showcase shows; null leaves its button off. */
    val showcase: ShowcaseSource? = null,
)
