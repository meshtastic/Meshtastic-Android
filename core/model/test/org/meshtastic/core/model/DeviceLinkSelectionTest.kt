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
package org.meshtastic.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The rules are Meshtastic-Apple's `DeviceLinkEntity.isVisible` and the sort in `ShowcaseSpace.links(for:)`. */
class DeviceLinkSelectionTest {

    private fun vendor(code: String, vararg targets: String, description: String? = null) =
        DeviceLink(shortCode = code, description = description, isVendor = true, targets = targets.toList())

    private fun shop(code: String, target: String, regions: List<String>?, description: String? = null) =
        DeviceLink(shortCode = code, description = description, regions = regions, targets = listOf(target))

    @Test
    fun `a link shows only for a target it lists`() {
        val link = vendor("rak4631", "rak4631")

        assertTrue(link.isVisibleFor("rak4631", "DE"))
        assertFalse(link.isVisibleFor("heltec_v3", "DE"))
        assertFalse(DeviceLink(shortCode = "untriaged", isVendor = true).isVisibleFor("rak4631", "DE"))
    }

    @Test
    fun `a shop with shipping regions shows only in them`() {
        val shop = shop("rokland-rak4631", "rak4631", regions = listOf("US", "CA"))

        assertTrue(shop.isVisibleFor("rak4631", "US"))
        assertFalse(shop.isVisibleFor("rak4631", "DE"))
        assertFalse(shop.isVisibleFor("rak4631", ""))
        assertTrue(vendor("rak4631", "rak4631").copy(regions = listOf("US")).isVisibleFor("rak4631", "DE"))
    }

    @Test
    fun `a worldwide shop shows in every region`() {
        assertTrue(shop("aliexpress-rak4631", "rak4631", regions = emptyList()).isVisibleFor("rak4631", "JP"))
        assertTrue(shop("aliexpress-rak4631", "rak4631", regions = null).isVisibleFor("rak4631", "US"))
    }

    @Test
    fun `a region with no shop still gets the maker link and the worldwide shop`() {
        val links =
            listOf(
                shop("rokland-rak4631", "rak4631", regions = listOf("US")),
                shop("aliexpress-rak4631", "rak4631", regions = emptyList()),
                vendor("rak4631", "rak4631"),
            )

        assertEquals(
            listOf("rak4631", "aliexpress-rak4631"),
            links.visibleFor(listOf("rak4631"), "BR").map { it.shortCode },
        )
    }

    @Test
    fun `maker links come first then shops and each group is in label order`() {
        val links =
            listOf(
                shop("c-shop", "t", regions = null, description = "Zed Shop"),
                vendor("a-maker", "t", description = "Beta Board"),
                shop("b-shop", "t", regions = null),
                vendor("b-maker", "t", description = "Alpha Board"),
            )

        // "Zed Shop" sorts by its description, "b-shop" by its short code: 'Z' (0x5A) is before 'b' (0x62).
        assertEquals(
            listOf("b-maker", "a-maker", "c-shop", "b-shop"),
            links.visibleFor(listOf("t"), "US").map { it.shortCode },
        )
    }

    @Test
    fun `a model drawn for several devices gets the links of each device once`() {
        val links =
            listOf(
                vendor("board", "board"),
                vendor("kit", "board", "board_kit"),
                vendor("other", "other"),
            )

        assertEquals(
            listOf("board", "kit"),
            links.visibleFor(listOf("board", "board_kit"), "US").map { it.shortCode },
        )
    }

    @Test
    fun `the limit drops shops before maker links`() {
        val links =
            listOf(
                shop("shop-a", "t", regions = null),
                shop("shop-b", "t", regions = null),
                vendor("maker", "t"),
            )

        assertEquals(listOf("maker", "shop-a"), links.visibleFor(listOf("t"), "US", limit = 2).map { it.shortCode })
    }

    @Test
    fun `no matching link gives an empty list`() {
        assertEquals(emptyList(), listOf(vendor("rak4631", "rak4631")).visibleFor(listOf("t-deck"), "US"))
        assertEquals(emptyList(), emptyList<DeviceLink>().visibleFor(listOf("t-deck"), "US"))
    }
}
