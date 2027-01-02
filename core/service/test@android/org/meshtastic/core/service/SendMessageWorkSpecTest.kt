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
import org.meshtastic.core.repository.PersistedPacketId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SendMessageWorkSpecTest {
    @Test
    fun `scheduling a row is unique per node row and owning storage and appends behind finishing work`() {
        val spec = sendMessageWorkSpec(PersistedPacketId(myNodeNum = 42, uuid = 99L), ownerToken = "owner-a")

        assertEquals("send_message_uuid_42_99_owner-a", spec.uniqueName)
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, spec.existingWorkPolicy)
        assertEquals(99L, spec.packetUuid)
        assertEquals(42, spec.myNodeNum)
        assertEquals("owner-a", spec.ownerToken)
    }

    @Test
    fun `pre-existing work without an owner keeps its legacy unique name and scope`() {
        val spec = sendMessageWorkSpec(PersistedPacketId(myNodeNum = 42, uuid = 99L))

        assertEquals("send_message_uuid_42_99", spec.uniqueName)
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, spec.existingWorkPolicy)
        assertEquals(null, spec.ownerToken)
    }

    @Test
    fun `the same row and owner maps to the same unique name while colliding storages never share one`() {
        val row = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        assertEquals(
            sendMessageWorkSpec(row, "owner-a").uniqueName,
            sendMessageWorkSpec(row.copy(), "owner-a").uniqueName,
        )
        assertNotEquals(
            sendMessageWorkSpec(row, "owner-a").uniqueName,
            sendMessageWorkSpec(row.copy(uuid = 100L), "owner-a").uniqueName,
        )
        assertNotEquals(
            sendMessageWorkSpec(row, "owner-a").uniqueName,
            sendMessageWorkSpec(row.copy(myNodeNum = 43), "owner-a").uniqueName,
        )
        assertNotEquals(
            sendMessageWorkSpec(row, "owner-a").uniqueName,
            sendMessageWorkSpec(row, "owner-b").uniqueName,
        )
    }
}
