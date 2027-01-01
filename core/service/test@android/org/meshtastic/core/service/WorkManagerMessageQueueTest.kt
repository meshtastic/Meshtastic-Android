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

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.testing.platform.FakeMeshWorkerManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkManagerMessageQueueTest {
    private val workerManager = FakeMeshWorkerManager()
    private val queue = WorkManagerMessageQueue(workerManager)

    @Test
    fun `an explicit null owner token submits no worker`() = runTest {
        queue.enqueue(QUEUED_ID, null)
        assertTrue(workerManager.sendMessageRequests.isEmpty())
        assertTrue(workerManager.enqueuedSendMessages.isEmpty())
        assertTrue(workerManager.enqueuedSendOwners.isEmpty())
    }

    @Test
    fun `an empty owner token submits no worker`() = runTest {
        queue.enqueue(QUEUED_ID, "")
        assertTrue(workerManager.sendMessageRequests.isEmpty())
        assertTrue(workerManager.enqueuedSendMessages.isEmpty())
        assertTrue(workerManager.enqueuedSendOwners.isEmpty())
    }

    @Test
    fun `a whitespace owner token submits no worker`() = runTest {
        queue.enqueue(QUEUED_ID, "   ")
        assertTrue(workerManager.sendMessageRequests.isEmpty())
        assertTrue(workerManager.enqueuedSendMessages.isEmpty())
        assertTrue(workerManager.enqueuedSendOwners.isEmpty())
    }

    @Test
    fun `a valid owner token forwards the row and its owner exactly once`() = runTest {
        queue.enqueue(QUEUED_ID, OWNER_TOKEN)
        assertEquals(
            listOf<Pair<PersistedPacketId, String?>>(QUEUED_ID to OWNER_TOKEN),
            workerManager.sendMessageRequests,
        )
        assertEquals(listOf(QUEUED_ID), workerManager.enqueuedSendMessages)
        assertEquals(listOf<String?>(OWNER_TOKEN), workerManager.enqueuedSendOwners)
    }

    private companion object {
        // High bits set so an Int-width truncation of the row id fails the forwarding assertion.
        val QUEUED_ID = PersistedPacketId(myNodeNum = 263402341, uuid = 6_830_387_612_489_905_319L)
        const val OWNER_TOKEN = "owner-a3f1c9d27b64"
    }
}
