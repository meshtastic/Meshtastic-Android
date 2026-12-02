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
import kotlinx.coroutines.flow.map
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.repository.EventFirmwareRepository

/** Serves the event editions in [editions], keyed by enum name; every other edition is unknown. */
class FixedEventFirmwareRepository(editions: Map<String, EventFirmwareEdition> = emptyMap()) : EventFirmwareRepository {
    private val known = MutableStateFlow(editions)

    /** Replaces the served editions, as a manifest refresh would. */
    fun publish(editions: Map<String, EventFirmwareEdition>) {
        known.value = editions
    }

    override suspend fun getEdition(editionName: String): EventFirmwareEdition? = known.value[editionName]

    override fun observeEdition(editionName: String): Flow<EventFirmwareEdition?> = known.map { it[editionName] }
}
