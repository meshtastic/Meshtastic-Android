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

import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.fullRouteDiscovery
import org.meshtastic.core.model.util.GeoConstants.DEG_D
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteEntry
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteRecord
import org.meshtastic.proto.Position

/**
 * The trace route answers among [logs] as the picker's records, each with the positions recorded beside its log in
 * [positions]. A node is named from [names], else by its id.
 */
fun spatialRouteRecords(
    logs: List<MeshLog>,
    positions: Map<String, Map<Int, Position>>,
    names: Map<Int, String>,
): List<SpatialRouteRecord> = logs.mapNotNull { log ->
    val discovery = log.fromRadio.packet?.fullRouteDiscovery ?: return@mapNotNull null
    fun name(num: Int) = names[num]?.takeIf { it.isNotBlank() } ?: NodeAddress.numToDefaultId(num)
    SpatialRouteRecord(
        id = log.uuid,
        timeMillis = log.received_date,
        originName = name(discovery.route.first()),
        targetName = name(discovery.route.last()),
        forward = discovery.route.map(Int::toLong),
        back = discovery.route_back.map(Int::toLong),
        positions =
        positions[log.uuid]
            .orEmpty()
            .mapNotNull { (num, position) ->
                val latitude = position.latitude_i ?: return@mapNotNull null
                val longitude = position.longitude_i ?: return@mapNotNull null
                num.toLong() to LatLon(latitude * DEG_D, longitude * DEG_D)
            }
            .toMap(),
    )
}

/** The route as the table draws it: the positioned hops each way, by node. */
fun SpatialRouteEntry.toTerrainRoute(): TerrainRoute = TerrainRoute(forward.map { it.num }, back.map { it.num })

/** Which trace route the table draws. */
sealed interface TerrainRoutePick {
    /** The newest answer to a trace this app ran. */
    data object Latest : TerrainRoutePick

    /** One the user picked from the list, by its id. */
    data class Stored(val id: String) : TerrainRoutePick

    /** None: the user cleared it. */
    data object None : TerrainRoutePick
}

/** The route to draw for [pick]: a stored one that has left [entries] draws nothing, never [latest] in its place. */
fun terrainRouteFor(pick: TerrainRoutePick, latest: TerrainRoute?, entries: List<SpatialRouteEntry>): TerrainRoute? =
    when (pick) {
        TerrainRoutePick.Latest -> latest
        is TerrainRoutePick.Stored -> entries.firstOrNull { it.id == pick.id }?.toTerrainRoute()
        TerrainRoutePick.None -> null
    }
