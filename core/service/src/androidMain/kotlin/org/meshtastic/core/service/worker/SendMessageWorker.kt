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
package org.meshtastic.core.service.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.service.QueuedPacketClaims
import org.meshtastic.core.service.SendQueuedMessage
import org.meshtastic.core.service.WorkOutcome

@AssistedInject
class SendMessageWorker(
    context: Context,
    @Assisted params: WorkerParameters,
    packetRepository: PacketRepository,
    radioController: RadioController,
) : CoroutineWorker(context, params) {

    @WorkerKey(SendMessageWorker::class)
    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<SendMessageWorker>

    // A failed or cancelled send rolls its claim back (NonCancellable in the repository); cancellation is rethrown.
    private val sender =
        SendQueuedMessage(
            object : QueuedPacketClaims {
                override suspend fun claimQueuedPacket(id: PersistedPacketId) = packetRepository.claimQueuedPacket(id)

                override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int) =
                    packetRepository.claimQueuedPacketByPacketIdIfUnique(packetId)

                override suspend fun rollbackEnroutePacket(id: PersistedPacketId) =
                    packetRepository.rollbackEnroutePacket(id)
            },
            radioController,
        )

    override suspend fun doWork(): Result {
        @Suppress("DEPRECATION")
        val legacyPacketId = inputData.getInt(KEY_PACKET_ID, 0)
        return when (
            sender.run(
                persistedUuid = inputData.getLong(KEY_PACKET_UUID, 0L),
                myNodeNum = inputData.getInt(KEY_MY_NODE_NUM, 0),
                legacyPacketId = legacyPacketId,
            )
        ) {
            WorkOutcome.Success -> Result.success()
            WorkOutcome.Failure -> Result.failure()
            WorkOutcome.Retry -> Result.retry()
        }
    }

    companion object {
        const val KEY_PACKET_UUID = "packet_uuid"
        const val KEY_MY_NODE_NUM = "my_node_num"

        /** Input key retained only so WorkManager jobs persisted by older app versions can finish after an upgrade. */
        @Deprecated("New work must use KEY_PACKET_UUID and KEY_MY_NODE_NUM")
        const val KEY_PACKET_ID = "packet_id"

        const val WORK_NAME_PREFIX = "send_message_uuid_"
    }
}
