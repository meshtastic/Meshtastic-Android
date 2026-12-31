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
package org.meshtastic.core.testing.platform

import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.PersistedPacketId

class FakeMeshWorkerManager : MeshWorkerManager {
    /** Every [enqueueSendMessage] invocation before admission, including refused null or blank tokens. */
    val sendMessageRequests = mutableListOf<Pair<PersistedPacketId, String?>>()

    val enqueuedSendMessages = mutableListOf<PersistedPacketId>()

    /** The owner binding aligned with [enqueuedSendMessages], in call order. */
    val enqueuedSendOwners = mutableListOf<String?>()

    override fun enqueueSendMessage(persistedId: PersistedPacketId, ownerToken: String?) {
        sendMessageRequests += persistedId to ownerToken
        // Mirrors the real schedulers' admission: a blank token is no owning storage binding and schedules nothing.
        if (ownerToken.isNullOrBlank()) return
        enqueuedSendMessages += persistedId
        enqueuedSendOwners += ownerToken
    }
}
