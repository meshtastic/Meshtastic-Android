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

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.service.worker.SendMessageWorker

/** The unique-work request for sending one persisted message: what to enqueue, as plain data. */
data class SendMessageWorkSpec(
    val uniqueName: String,
    val existingWorkPolicy: ExistingWorkPolicy,
    val packetUuid: Long,
    val myNodeNum: Int,
)

/** Keyed per persisted row and KEEP, so scheduling the same row twice never replaces a send that is already running. */
fun sendMessageWorkSpec(persistedId: PersistedPacketId) = SendMessageWorkSpec(
    uniqueName = "${SendMessageWorker.WORK_NAME_PREFIX}${persistedId.myNodeNum}_${persistedId.uuid}",
    existingWorkPolicy = ExistingWorkPolicy.KEEP,
    packetUuid = persistedId.uuid,
    myNodeNum = persistedId.myNodeNum,
)

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidMeshWorkerManager(private val workManager: WorkManager) : MeshWorkerManager {
    override fun enqueueSendMessage(persistedId: PersistedPacketId) {
        val spec = sendMessageWorkSpec(persistedId)
        val workRequest =
            OneTimeWorkRequestBuilder<SendMessageWorker>()
                .setInputData(
                    workDataOf(
                        SendMessageWorker.KEY_PACKET_UUID to spec.packetUuid,
                        SendMessageWorker.KEY_MY_NODE_NUM to spec.myNodeNum,
                    ),
                )
                .build()
        workManager.enqueueUniqueWork(spec.uniqueName, spec.existingWorkPolicy, workRequest)
    }
}
