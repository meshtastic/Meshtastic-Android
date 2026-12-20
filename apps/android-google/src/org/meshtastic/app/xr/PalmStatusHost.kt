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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.feature.xr.PalmStatusSource
import org.meshtastic.feature.xr.palmStatus

/**
 * Keeps the XR palm card's contents current: the connected radio, its link and battery, and the unread total. Reads the
 * repositories only while a spatial session's card collects the status, so a phone never does.
 */
@SingleIn(AppScope::class)
@Inject
class PalmStatusHost(
    private val serviceRepository: ServiceRepository,
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val palmStatusSource: PalmStatusSource,
    private val scope: ApplicationCoroutineScope,
) {
    private var job: Job? = null

    /** Starts feeding the palm card; a second call does nothing. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        if (job != null) return
        val status = palmStatusSource.status
        job = scope.launch {
            status.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .flatMapLatest { watched -> if (watched) statuses() else emptyFlow() }
                .collect { status.value = it }
        }
    }

    private fun statuses() = combine(
        nodeRepository.ourNodeInfo,
        serviceRepository.connectionState,
        packetRepository.getUnreadCountTotal(),
    ) { ours, connection, unread ->
        palmStatus(ours?.effectiveLongName, ours?.batteryLevel, connection, unread)
    }
        .distinctUntilChanged()
}
