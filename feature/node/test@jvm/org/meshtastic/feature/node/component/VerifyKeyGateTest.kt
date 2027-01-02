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
package org.meshtastic.feature.node.component

import org.meshtastic.core.model.Node
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The handshake runs on the connected radio, and firmware turns it down in licensed mode. */
class VerifyKeyGateTest {

    private fun node(num: Int, firmware: String? = null, licensed: Boolean = false) = Node(
        num = num,
        user = User.Builder().also { it.is_licensed = licensed }.build(),
        metadata = firmware?.let { DeviceMetadata.Builder().also { wb -> wb.firmware_version = it }.build() },
    )

    @Test
    fun `verifying is offered from 2_8_4 on this radio whatever the other one reports`() {
        assertTrue(canVerifyKeyFrom(node(1, "2.8.4"), node(2)))
        assertFalse(canVerifyKeyFrom(node(1, "2.8.3"), node(2, "2.8.4")))
    }

    @Test
    fun `verifying is not offered when either radio is licensed`() {
        assertFalse(canVerifyKeyFrom(node(1, "2.8.4", licensed = true), node(2)))
        assertFalse(canVerifyKeyFrom(node(1, "2.8.4"), node(2, licensed = true)))
    }
}
