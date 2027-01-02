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
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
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

    // A definite pre-send refusal rolls its claim back non-cancellably; an ambiguous result leaves it ENROUTE.
    private val sender = SendQueuedMessage(packetRepositoryClaims(packetRepository), radioController)

    override suspend fun doWork(): Result = runSendMessageWorker(inputData, sender)

    companion object {
        const val KEY_PACKET_UUID = "packet_uuid"
        const val KEY_MY_NODE_NUM = "my_node_num"
        const val KEY_OWNER_TOKEN = "owner_token"

        /** Input key retained only so WorkManager jobs persisted by older app versions can finish after an upgrade. */
        @Deprecated("New work must use KEY_PACKET_UUID and KEY_MY_NODE_NUM")
        const val KEY_PACKET_ID = "packet_id"

        const val WORK_NAME_PREFIX = "send_message_uuid_"
    }
}

internal fun packetRepositoryClaims(packetRepository: PacketRepository): QueuedPacketClaims =
    object : QueuedPacketClaims {
        override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?) =
            packetRepository.claimQueuedPacket(id, expectedOwner)

        override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?) =
            packetRepository.claimQueuedPacketByPacketIdIfUnique(packetId, expectedOwner)

        override suspend fun getQueuedPackets() = packetRepository.getQueuedPackets()

        override suspend fun rollbackEnroutePacket(claim: QueuedClaim.Claimed, refusedBeforeSend: Boolean) =
            packetRepository.rollbackEnroutePacket(claim, refusedBeforeSend)

        override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed) =
            packetRepository.markQueuedPacketFailed(claim)
    }

/**
 * Runs one WorkManager send input through [SendQueuedMessage] and maps its [WorkOutcome] onto the WorkManager result.
 * Kept free of the Android worker context so the Android test suite exercises the real input parsing and result mapping
 * on the JVM.
 *
 * A terminal [WorkOutcome.Failure] ends this job successfully so a failed link cannot block later sends in the same
 * unique-work chain. This says nothing about delivery: a refused or unavailable send needs no further work here, while
 * an ambiguous submission stays ENROUTE for ACK or timeout reconciliation rather than risking a duplicate.
 */
internal suspend fun runSendMessageWorker(inputData: Data, sender: SendQueuedMessage): ListenableWorker.Result {
    @Suppress("DEPRECATION")
    val legacyPacketId = inputData.getInt(SendMessageWorker.KEY_PACKET_ID, 0)
    // A job persisted before owning storage tokens has no KEY_OWNER_TOKEN and keeps its legacy fallback; every newly
    // scheduled job carries a non-empty token, so a blank token fails closed in SendQueuedMessage instead of falling
    // back to an unbounded claim.
    return when (
        sender.run(
            persistedUuid = inputData.getLong(SendMessageWorker.KEY_PACKET_UUID, 0L),
            myNodeNum = inputData.getInt(SendMessageWorker.KEY_MY_NODE_NUM, 0),
            legacyPacketId = legacyPacketId,
            ownerToken = inputData.getString(SendMessageWorker.KEY_OWNER_TOKEN),
        )
    ) {
        WorkOutcome.Success -> ListenableWorker.Result.success()
        WorkOutcome.Failure -> ListenableWorker.Result.success()
        WorkOutcome.Retry -> ListenableWorker.Result.retry()
    }
}
