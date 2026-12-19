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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShowcaseCatalogTest {

    private fun device(target: String, name: String, tag: String, images: List<String>, supportLevel: Int? = null) =
        DeviceHardware(
            platformioTarget = target,
            displayName = name,
            tags = listOf(tag),
            images = images,
            supportLevel = supportLevel,
        )

    private val hardware =
        listOf(
            device("rak4631", "RAK WisBlock 4631", "RAK", listOf("rak4631.svg", "rak4631_case.svg")),
            device("rak_wismesh_pocket", "RAK WisMesh Pocket V3", "RAK", listOf("rak4631.svg")),
            device("thinknode_m1", "ThinkNode M1", "Elecrow", listOf("thinknode_m1.svg")),
            device("thinknode_m5", "ThinkNode M5", "Elecrow", listOf("thinknode_m1.svg")),
            device("tracker-t1000-e", "Seeed Card Tracker T1000-E", "Seeed", listOf("tracker-t1000-e.svg")),
            device("station-g2", "B&Q Station G2", "B&Q", listOf("station-g2.svg")),
            device(
                "seeed_wio_tracker_L1_Pro_1W",
                "Seeed Wio Tracker L1 Pro 1W",
                "Seeed",
                listOf("wio_tracker_l1_case.svg"),
            ),
            device(
                "elecrow-adv-24-28-tft",
                "Crowpanel Adv 2.4/2.8 TFT",
                "Elecrow",
                listOf("crowpanel_2_4.svg", "crowpanel_2_8.svg"),
            ),
        )

    private fun List<ShowcaseItem>.byId(id: String) = first { it.id == id }

    @Test
    fun `a model lists the devices drawn with it and makers run from the front table back`() {
        val models =
            setOf(
                "rak4631",
                "rak4631_case",
                "rak_wismesh_pocket",
                "thinknode_m1",
                "tracker-t1000-e",
                "station-g2",
                "orphan",
            )

        val items = ShowcaseCatalog.items(models, hardware)

        assertEquals(
            listOf("rak4631", "rak4631_case", "rak_wismesh_pocket", "tracker-t1000-e", "thinknode_m1"),
            items.map { it.id },
        )
        assertEquals("RAK WisBlock 4631 (case)", items.byId("rak4631_case").title)
        assertEquals(listOf("RAK WisBlock 4631"), items.byId("rak4631").deviceNames)
        assertEquals(listOf("rak4631"), items.byId("rak4631").targets)
        assertEquals(listOf("RAK WisMesh Pocket V3"), items.byId("rak_wismesh_pocket").deviceNames)
        assertEquals(listOf("ThinkNode M1", "ThinkNode M5"), items.byId("thinknode_m1").deviceNames)
    }

    @Test
    fun `a firmware target matches its model whatever its case and models of one device are told apart`() {
        val items =
            ShowcaseCatalog.items(setOf("seeed_wio_tracker_l1_pro_1w", "crowpanel_2_4", "crowpanel_2_8"), hardware)

        assertEquals("Seeed Wio Tracker L1 Pro 1W", items.byId("seeed_wio_tracker_l1_pro_1w").title)
        assertEquals("Crowpanel Adv 2.4/2.8 TFT (2.4)", items.byId("crowpanel_2_4").title)
        assertEquals("Crowpanel Adv 2.4/2.8 TFT (2.8)", items.byId("crowpanel_2_8").title)
        assertEquals(listOf(null, "case"), ShowcaseCatalog.variants(listOf("rak4631", "rak4631_case")))
        assertEquals(listOf("5.0", "7.0"), ShowcaseCatalog.variants(listOf("crowpanel_5_0", "crowpanel_7_0")))
    }

    @Test
    fun `legacy and discontinued devices are left off the tables`() {
        val levels =
            listOf(
                device("thinknode_m1", "ThinkNode M1", "Elecrow", listOf("thinknode_m1.svg"), supportLevel = 1),
                device("thinknode_m5", "ThinkNode M5", "Elecrow", listOf("thinknode_m1.svg"), supportLevel = 2),
                device("rak11200", "RAK WisBlock 11200", "RAK", listOf("rak11200.svg"), supportLevel = 3),
                device("rak11310", "RAK WisBlock 11310", "RAK", listOf("rak11310.svg"), supportLevel = 0),
                device("tracker-t1000-e", "Seeed Card Tracker T1000-E", "Seeed", listOf("t.svg"), supportLevel = 99),
            )

        val items = ShowcaseCatalog.items(setOf("thinknode_m1", "rak11200", "rak11310", "tracker-t1000-e"), levels)

        assertEquals(listOf("tracker-t1000-e", "thinknode_m1"), items.map { it.id })
    }

    @Test
    fun `a card name leaves off the maker only when the device name starts with it`() {
        val items = ShowcaseCatalog.items(setOf("rak4631", "tracker-t1000-e", "thinknode_m1"), hardware)

        assertEquals("WisBlock 4631", items.byId("rak4631").nameWithoutMaker)
        assertEquals("Card Tracker T1000-E", items.byId("tracker-t1000-e").nameWithoutMaker)
        assertEquals("ThinkNode M1", items.byId("thinknode_m1").nameWithoutMaker)
    }

    @Test
    fun `a maker is found by tag in any case and by model name when untagged`() {
        assertEquals(ShowcaseVendor.MUZI, ShowcaseVendor.from(listOf("MUZI"), "r1_neo"))
        assertEquals(ShowcaseVendor.LILYGO, ShowcaseVendor.from(listOf("LilyGo"), "t-deck"))
        assertEquals(ShowcaseVendor.MUZI, ShowcaseVendor.from(emptyList(), "muzi_base"))
        assertEquals(ShowcaseVendor.HELTEC, ShowcaseVendor.from(emptyList(), "heltec-wsl-v3"))
        assertEquals(ShowcaseVendor.LILYGO, ShowcaseVendor.from(emptyList(), "tbeam-s3-core"))
        assertEquals(ShowcaseVendor.SEEED, ShowcaseVendor.from(emptyList(), "tracker-t1000-e"))
        assertEquals(ShowcaseVendor.ELECROW, ShowcaseVendor.from(emptyList(), "thinknode_m1"))
        assertNull(ShowcaseVendor.from(listOf("B&Q"), "station-g2"))
    }

    @Test
    fun `titles with numbers sort by the number not digit by digit`() {
        val numbered =
            listOf(
                device("thinknode_m10", "ThinkNode M10", "Elecrow", listOf("thinknode_m10.svg")),
                device("thinknode_m2", "ThinkNode M2", "Elecrow", listOf("thinknode_m2.svg")),
            )

        val items = ShowcaseCatalog.items(setOf("thinknode_m10", "thinknode_m2"), numbered)

        assertEquals(listOf("thinknode_m2", "thinknode_m10"), items.map { it.id })
    }

    @Test
    fun `only shown makers and supported devices are asked for and a target is asked for in lowercase`() {
        val listed =
            hardware + device("rak11200", "RAK WisBlock 11200", "RAK", listOf("rak11200.svg"), supportLevel = 3)

        assertEquals(
            setOf(
                "rak4631",
                "rak4631_case",
                "rak_wismesh_pocket",
                "thinknode_m1",
                "thinknode_m5",
                "tracker-t1000-e",
                "wio_tracker_l1_case",
                "seeed_wio_tracker_l1_pro_1w",
                "crowpanel_2_4",
                "crowpanel_2_8",
                "elecrow-adv-24-28-tft",
            ),
            ShowcaseCatalog.modelCandidates(listed),
        )
    }

    @Test
    fun `models share a row's spare room evenly between them and at the ends`() {
        val centers = ShowcaseRowPacking.centers(listOf(0.1f, 0.2f, 0.1f), length = 1.0f)

        // 0.6 m spare over four gaps is 0.15 m each.
        assertEquals(3, centers.size)
        assertEquals(-0.5f + 0.15f + 0.05f, centers[0], TOLERANCE)
        assertEquals(0f, centers[1], TOLERANCE)
        assertEquals(0.5f - 0.15f - 0.05f, centers[2], TOLERANCE)
    }

    @Test
    fun `models too wide for the row touch and stay centered`() {
        val crowded = ShowcaseRowPacking.centers(listOf(0.6f, 0.6f), length = 1.0f)

        assertEquals(-0.3f, crowded[0], TOLERANCE)
        assertEquals(0.3f, crowded[1], TOLERANCE)
    }

    @Test
    fun `a row stands its models on the table top offset along and across it`() {
        val table = ShowcasePose(ShowcaseVec3(-0.25f, 0.95f, -0.985f))
        val row = ShowcaseDisplayRow(ShowcaseAnchor.TABLE_1, depthOffset = 0.05f, height = 0.02f, centerX = 0.1f)

        // 1.8 m of table less 0.4 m of models leaves 1.4 m over four gaps: 0.35 m each, so centers at -0.5, 0, 0.5.
        val positions = row.place(table, listOf(0.1f, 0.2f, 0.1f))

        assertEquals(listOf(-0.65f, -0.15f, 0.35f), positions.map { it.x.rounded() })
        assertEquals(listOf(0.97f, 0.97f, 0.97f), positions.map { it.y.rounded() })
        assertEquals(listOf(-0.935f, -0.935f, -0.935f), positions.map { it.z.rounded() })
    }

    private fun Float.rounded(): Float = kotlin.math.round(this * 1000f) / 1000f

    private companion object {
        const val TOLERANCE = 1e-5f
    }
}
