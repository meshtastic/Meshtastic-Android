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
package org.meshtastic.core.data.repository

import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacketId

/**
 * A consistent read of the queued-send ownership registry for callers under the repository's queue mutex: the recorded
 * row and mesh packet-ID owners, and the row identities that still owe a pending settlement.
 */
internal class QueuedSendOwnershipSnapshot(
    private val packetOwners: Map<PersistedPacketId, DatabaseOwner>,
    private val meshPacketOwners: Map<Int, DatabaseOwner>,
    private val pendingRecoveryKeys: Set<QueuedRecoveryKey>,
) {
    /** The storage owner a row's queued-send dispatch was recorded under, or null before its registration. */
    fun rowOwner(id: PersistedPacketId): DatabaseOwner? = packetOwners[id]

    /** The storage owner a legacy packet-ID dispatch was recorded under, or null before its registration. */
    fun meshOwner(packetId: Int): DatabaseOwner? = meshPacketOwners[packetId]

    /** Whether a row/attempt pair already owes a pending settlement to [owner]. */
    fun hasPendingRecovery(id: PersistedPacketId, owner: DatabaseOwner): Boolean = pendingRecoveryKeys.any {
        it.id == id && it.owner == owner
    }
}
