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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.RadioController
import org.meshtastic.sdk.ConnectionState

/** The queue claims [SendQueuedMessage] needs from the packet store. */
interface QueuedPacketClaims {
    suspend fun claimQueuedPacket(id: PersistedPacketId): PersistedPacket?

    /** Legacy lookup by mesh packet id; null unless the id identifies exactly one row. */
    suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int): PersistedPacket?

    suspend fun rollbackEnroutePacket(id: PersistedPacketId): Boolean
}

/** Sends one persisted queued message once the radio is connected, as run by the send-message background job. */
class SendQueuedMessage(private val claims: QueuedPacketClaims, private val radioController: RadioController) {

    /** A [persistedUuid] of 0 or less means a legacy job that carries only [legacyPacketId]. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException", "ReturnCount", "SuspendFunSwallowedCancellation")
    suspend fun run(persistedUuid: Long, myNodeNum: Int, legacyPacketId: Int): WorkOutcome {
        val persistedId = persistedUuid.takeIf { it > 0L }?.let { PersistedPacketId(myNodeNum = myNodeNum, uuid = it) }
        val legacyId = if (persistedId == null) legacyPacketId else 0
        if (persistedId == null && legacyId == 0) return WorkOutcome.Failure

        if (radioController.connectionState.value != ConnectionState.Connected) {
            return WorkOutcome.Retry
        }

        // A committed QUEUED to ENROUTE claim must reach the send's rollback, so cancellation cannot interrupt it.
        val claimed = withContext(NonCancellable) { claim(persistedId, legacyId) } ?: return WorkOutcome.Failure
        if (claimed.packet.status != MessageStatus.QUEUED) return WorkOutcome.Success

        return try {
            radioController.sendMessage(claimed.packet, claimed.source)
            WorkOutcome.Success
        } catch (e: Exception) {
            claims.rollbackEnroutePacket(claimed.id)
            if (e is CancellationException) throw e
            WorkOutcome.Retry
        }
    }

    private suspend fun claim(id: PersistedPacketId?, legacyPacketId: Int): PersistedPacket? = if (id != null) {
        claims.claimQueuedPacket(id)
    } else {
        claims.claimQueuedPacketByPacketIdIfUnique(legacyPacketId)
    }
}
