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
package org.meshtastic.core.ui.viewmodel

import org.meshtastic.proto.ChannelSet
import kotlin.test.Test
import kotlin.test.assertNotEquals

class PendingAppRequestsTest {

    @Test
    fun `the same channel link delivered twice is a new request`() {
        val requests = PendingAppRequests()
        val link = ChannelSet.Builder().build()

        requests.setChannelSet(link)
        val first = requests.channelRequestId.value
        requests.setChannelSet(link)

        assertNotEquals(first, requests.channelRequestId.value)
    }
}
