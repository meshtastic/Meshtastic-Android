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
package org.meshtastic.core.testing.message

import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.PersistedPacketId

/**
 * Recording [MessageQueue]: every enqueue attempt is kept in order — including one [failure] makes throw, so a caller's
 * retry behavior stays observable — and [failure] additionally makes the attempt throw after being recorded.
 */
class FakeMessageQueue : MessageQueue {
    val enqueued = mutableListOf<PersistedPacketId>()

    /** The owning storage token aligned with [enqueued], in call order. */
    val enqueuedOwners = mutableListOf<String?>()
    var failure: Throwable? = null

    override suspend fun enqueue(persistedId: PersistedPacketId, ownerToken: String?) {
        // Mirrors the real queues' admission: a blank token is no owning storage binding and schedules nothing.
        if (ownerToken.isNullOrBlank()) return
        enqueued += persistedId
        enqueuedOwners += ownerToken
        failure?.let { throw it }
    }
}
