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
    fun `scheduling a row is unique per node and row and keeps work already running`() {
        val spec = sendMessageWorkSpec(PersistedPacketId(myNodeNum = 42, uuid = 99L))

        assertEquals("send_message_uuid_42_99", spec.uniqueName)
        assertEquals(ExistingWorkPolicy.KEEP, spec.existingWorkPolicy)
        assertEquals(99L, spec.packetUuid)
        assertEquals(42, spec.myNodeNum)
    }

    @Test
    fun `the same row always maps to the same unique name and different rows never share one`() {
        val row = PersistedPacketId(myNodeNum = 42, uuid = 99L)

        assertEquals(sendMessageWorkSpec(row).uniqueName, sendMessageWorkSpec(row.copy()).uniqueName)
        assertNotEquals(sendMessageWorkSpec(row).uniqueName, sendMessageWorkSpec(row.copy(uuid = 100L)).uniqueName)
        assertNotEquals(sendMessageWorkSpec(row).uniqueName, sendMessageWorkSpec(row.copy(myNodeNum = 43)).uniqueName)
    }
}
