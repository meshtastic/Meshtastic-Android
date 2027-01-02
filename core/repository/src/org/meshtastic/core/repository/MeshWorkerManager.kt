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
package org.meshtastic.core.repository

/** Interface for managing background workers for mesh-related tasks. */
interface MeshWorkerManager {
    /**
     * Enqueues new work to send [persistedId] bound to its row's owning storage token [ownerToken]. New work must carry
     * that token: the enqueue refuses a null, empty, or whitespace token without scheduling, and the sender fails
     * closed on a blank token rather than falling back to an unbound claim. A null token exists only on a legacy job
     * restored from work input persisted before storage tokens existed; that job is passed directly to the sender and
     * never enqueued here.
     */
    fun enqueueSendMessage(persistedId: PersistedPacketId, ownerToken: String?)
}
