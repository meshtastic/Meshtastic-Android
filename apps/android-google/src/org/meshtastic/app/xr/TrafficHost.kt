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
import kotlinx.coroutines.flow.mapNotNull
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialPacketEvent
import org.meshtastic.feature.xr.TableTrafficFeed
import org.meshtastic.feature.xr.TableTrafficPacket
import org.meshtastic.feature.xr.TableTrafficSource

/** Feeds the 3D table's traffic overlay the packets the radio hears live, with where the sender and radio stand. */
@SingleIn(AppScope::class)
@Inject
class TrafficHost(
    private val serviceRepository: ServiceRepository,
    private val nodeRepository: NodeRepository,
    private val trafficSource: TableTrafficSource,
) : TableTrafficFeed {
    /** Hands this to the 3D table. */
    fun start() {
        trafficSource.feed.value = this
    }

    override fun packets(): Flow<TableTrafficPacket> = serviceRepository.meshPacketFlow.mapNotNull { packet ->
        SpatialPacketEvent.liveOrNull(packet)?.let { event ->
            val ours = nodeRepository.ourNodeInfo.value
            val sender = nodeRepository.nodeDBbyNum.value[event.from]
            TableTrafficPacket(event, sender?.coordinate(), ours?.num, ours?.coordinate())
        }
    }
}

private fun Node.coordinate(): LatLon? = validPosition?.let { LatLon(latitude, longitude) }
