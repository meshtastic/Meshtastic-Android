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
package org.meshtastic.feature.node.showcase

import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShowcaseModelCardStateTest {

    private val board = DeviceHardware(platformioTarget = "board", architecture = "nrf52840")
    private val kit = DeviceHardware(platformioTarget = "board_kit", architecture = "nrf52840")
    private val unrelated = DeviceHardware(platformioTarget = "other", architecture = "esp32-s3")

    private fun card(
        deviceNames: List<String> = listOf("Board"),
        targets: List<String> = listOf("board"),
        hardware: List<DeviceHardware> = listOf(board, kit, unrelated),
        links: List<DeviceLink> = emptyList(),
        regionCode: String = "US",
    ) = ShowcaseModelCardState.of("Board", "Maker", deviceNames, targets, hardware, links, regionCode)

    @Test
    fun `the titled device is not repeated among the other devices`() {
        assertEquals(listOf("Board Kit", "Board Pro"), card(listOf("Board", "Board Kit", "Board Pro")).otherDeviceNames)
        assertEquals(emptyList(), card(listOf("Board")).otherDeviceNames)
    }

    @Test
    fun `the architecture is the one the devices of the model share`() {
        assertEquals("nrf52840", card(targets = listOf("board", "board_kit")).architecture)
    }

    @Test
    fun `devices that disagree on architecture show none`() {
        assertNull(card(targets = listOf("board", "other")).architecture)
        assertNull(card(targets = listOf("missing")).architecture)
    }

    @Test
    fun `a device with no hardware entry leaves the architecture unknown`() {
        assertNull(card(targets = listOf("board", "missing")).architecture)
    }

    @Test
    fun `the card offers the model's links for the user's region and no more than its cap`() {
        val makers = (1..7).map { DeviceLink(shortCode = "maker-$it", isVendor = true, targets = listOf("board")) }
        val links =
            makers +
                DeviceLink(shortCode = "de-shop", regions = listOf("DE"), targets = listOf("board")) +
                DeviceLink(shortCode = "elsewhere", isVendor = true, targets = listOf("other"))

        assertEquals((1..6).map { "maker-$it" }, card(links = links).links.map { it.shortCode })
        assertEquals(
            listOf("maker-1", "de-shop"),
            card(links = links.filter { it.shortCode in setOf("maker-1", "de-shop", "elsewhere") }, regionCode = "DE")
                .links
                .map { it.shortCode },
        )
    }
}
