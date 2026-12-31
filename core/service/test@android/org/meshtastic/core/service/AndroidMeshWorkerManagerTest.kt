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
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.service.worker.SendMessageWorker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidMeshWorkerManagerTest {
    private val scheduled = mutableListOf<ScheduledWork>()
    private val manager = AndroidMeshWorkerManager { uniqueName, existingWorkPolicy, inputData ->
        scheduled += ScheduledWork(uniqueName, existingWorkPolicy, inputData)
    }

    @Test
    fun `an explicit null owner token schedules no work`() {
        manager.enqueueSendMessage(PERSISTED_ID, null)

        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun `an empty owner token schedules no work`() {
        manager.enqueueSendMessage(PERSISTED_ID, "")

        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun `a whitespace owner token schedules no work`() {
        manager.enqueueSendMessage(PERSISTED_ID, "   ")

        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun `a non-empty owner token schedules one work request carrying the row owner and policy`() {
        manager.enqueueSendMessage(PERSISTED_ID, OWNER_TOKEN)

        assertEquals(1, scheduled.size)
        val work = scheduled.single()
        assertEquals("send_message_uuid_42_7654321098_owner-storage-7", work.uniqueName)
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, work.existingWorkPolicy)
        assertEquals("owner-storage-7", work.inputData.getString(SendMessageWorker.KEY_OWNER_TOKEN))
        assertEquals(7_654_321_098L, work.inputData.getLong(SendMessageWorker.KEY_PACKET_UUID, -1L))
        assertEquals(42, work.inputData.getInt(SendMessageWorker.KEY_MY_NODE_NUM, -1))
    }

    private data class ScheduledWork(
        val uniqueName: String,
        val existingWorkPolicy: ExistingWorkPolicy,
        val inputData: Data,
    )

    private companion object {
        val PERSISTED_ID = PersistedPacketId(myNodeNum = 42, uuid = 7_654_321_098L)
        const val OWNER_TOKEN = "owner-storage-7"
    }
}
