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
package org.meshtastic.feature.firmware

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeRadioController
import org.meshtastic.core.testing.TestDataFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadioMeshLinkTest {

    private val radio = FakeRadioController()
    private val requests = mutableListOf<Int>()

    init {
        radio.onRequestRebootOta = { destNum, _, _ -> requests += destNum }
    }

    @Test
    fun `an OTA request goes to the node the app is connected to`() = runTest {
        val nodes = FakeNodeRepository().apply { setMyNodeInfo(TestDataFactory.createMyNodeInfo(myNodeNum = 42)) }

        RadioMeshLink(radio, nodes).requestOtaReboot(mode = 1, hash = null)

        assertEquals(listOf(42), requests)
    }

    @Test
    fun `an unknown node number sends no OTA request`() = runTest {
        RadioMeshLink(radio, FakeNodeRepository()).requestOtaReboot(mode = 1, hash = null)

        assertTrue(requests.isEmpty())
    }
}
