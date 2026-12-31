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

import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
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
    val ownerToken: String? = null,
)

/**
 * Keyed per persisted row and owning storage. APPEND_OR_REPLACE, not KEEP: KEEP would silently drop a fresh enqueue
 * whenever an earlier chain with the same unique name is still pending or running — for example a re-enqueue after
 * timeout recovery — losing that send. APPEND runs a fresh send after the in-flight one instead, and REPLACE clears a
 * failed or cancelled chain so the worker's terminal outcomes never block later sends of the same row.
 */
fun sendMessageWorkSpec(persistedId: PersistedPacketId, ownerToken: String? = null) = SendMessageWorkSpec(
    uniqueName =
    "${SendMessageWorker.WORK_NAME_PREFIX}${persistedId.myNodeNum}_${persistedId.uuid}" +
        ownerToken?.let { "_$it" }.orEmpty(),
    existingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
    packetUuid = persistedId.uuid,
    myNodeNum = persistedId.myNodeNum,
    ownerToken = ownerToken,
)

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidMeshWorkerManager
internal constructor(
    private val schedule: (uniqueName: String, existingWorkPolicy: ExistingWorkPolicy, inputData: Data) -> Unit,
) : MeshWorkerManager {
    @Inject
    constructor(
        workManager: WorkManager,
    ) : this(
        schedule = { uniqueName, existingWorkPolicy, inputData ->
            val workRequest = OneTimeWorkRequestBuilder<SendMessageWorker>().setInputData(inputData).build()
            workManager.enqueueUniqueWork(uniqueName, existingWorkPolicy, workRequest)
        },
    )

    override fun enqueueSendMessage(persistedId: PersistedPacketId, ownerToken: String?) {
        // Every enqueue through this manager is new work and must carry its owning storage binding. Only jobs
        // persisted by older app versions lack the token; they reach SendQueuedMessage as a null token directly.
        if (ownerToken.isNullOrBlank()) {
            Logger.w { "Refusing to schedule queued packet ${persistedId.uuid} without an owning storage binding" }
            return
        }
        val spec = sendMessageWorkSpec(persistedId, ownerToken)
        val input =
            buildList<Pair<String, Any?>> {
                add(SendMessageWorker.KEY_PACKET_UUID to spec.packetUuid)
                add(SendMessageWorker.KEY_MY_NODE_NUM to spec.myNodeNum)
                spec.ownerToken?.let { add(SendMessageWorker.KEY_OWNER_TOKEN to it) }
            }
                .toTypedArray()
        schedule(spec.uniqueName, spec.existingWorkPolicy, workDataOf(*input))
    }
}
