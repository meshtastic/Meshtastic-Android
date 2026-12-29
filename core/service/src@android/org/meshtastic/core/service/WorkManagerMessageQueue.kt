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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.PersistedPacketId

/** Android [MessageQueue] that hands each persisted message to [MeshWorkerManager] for background transmission. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class WorkManagerMessageQueue(private val workerManager: MeshWorkerManager) : MessageQueue {

    override suspend fun enqueue(persistedId: PersistedPacketId, ownerToken: String?) {
        // The token is the row's owning storage binding: without it the send could be claimed by any database pool,
        // so it is refused loudly instead of dropped silently (the token value itself is never logged).
        if (ownerToken.isNullOrEmpty()) {
            Logger.w { "Refusing to schedule queued packet ${persistedId.uuid} without an owning storage binding" }
            return
        }
        workerManager.enqueueSendMessage(persistedId, ownerToken)
    }
}
