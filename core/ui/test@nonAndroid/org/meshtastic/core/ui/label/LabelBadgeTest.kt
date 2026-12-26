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
package org.meshtastic.core.ui.label

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Expected positions and sizes are what labeltastic's `_Badge` draws on 50 x 70 mm stock, 556 dots along the feed and
 * 384 across the head, with its text measurement replaced by [FixedWidthMeasurer]'s rule. The band and the strip leave
 * a body from row 142 to row 338; a 45-module code gets 4 dots per module in the 188 dots at its right, so it sits 4
 * dots inside that square and the column beside it is 324 dots wide from the 16-dot margin.
 */
class LabelBadgeTest {
    private val keyedQr = FittedQr("", QrModules(45, BooleanArray(45 * 45)), dotsPerModule = 4)
    private val wanderer = NameTagContent("WPG", "Wandering Pack Goblin", "!deadbeef")
    private val hiking = ChannelLabelContent("Hiking", "EU_868 · LongFast", "Adds 2 channels")

    private fun LabelLayout.texts() = ops.filterIsInstance<LabelOp.Text>()

    @Test
    fun `a name badge has the band's words over the long name the short name by the QR and the node ID in the strip`() {
        val layout = nameBadgeLayout(wanderer, keyedQr, "HELLO MY NODE IS", FixedWidthMeasurer)

        assertEquals(
            LabelLayout(
                width = 556,
                height = 384,
                ops =
                listOf(
                    LabelOp.Block(x = 16, y = 8, width = 524, height = 84, radius = 14),
                    LabelOp.Text("HELLO", x = 209, yCenter = 38, size = 46, white = true),
                    LabelOp.Text("MY NODE IS", x = 200, yCenter = 74, size = 26, white = true),
                    LabelOp.Block(x = 16, y = 338, width = 524, height = 38, radius = 14),
                    LabelOp.Mark(right = 528, bottom = 368, height = 22, white = true),
                    LabelOp.Text("!deadbeef", x = 28, yCenter = 357, size = 28, white = true),
                    LabelOp.Text("Wandering Pack Goblin", x = 20, yCenter = 119, size = 41),
                    LabelOp.Qr(keyedQr.modules, x = 356, y = 150, dotsPerModule = 4),
                    LabelOp.Text("WPG", x = 79, yCenter = 240, size = 110),
                ),
                headDots = 384,
                acrossHead = false,
                inkToEdge = true,
            ),
            layout,
        )
    }

    // `render_connect_badge` starts the short name at 96 and stacks how scanning connects 10 dots under it.
    @Test
    fun `a connect badge says how it connects under a smaller short name`() {
        val link = "meshtastic://meshtastic/connections?address=xAA:BB:CC:DD:EE:FF"
        val connect = LabelSpec.Connect(wanderer, "$link&pin=123456", link, "SCAN TO CONNECT", "Bluetooth", "PIN")

        val layout = assertNotNull(connect.cardLayout(FixedWidthMeasurer, 70) { QrModules(45, BooleanArray(45 * 45)) })

        assertEquals(
            listOf(
                LabelOp.Text("WPG", x = 92, yCenter = 225, size = 96),
                LabelOp.Text("Bluetooth · PIN", x = 88, yCenter = 293, size = 20),
            ),
            layout.texts().takeLast(2),
        )
    }

    @Test
    fun `a channel badge has the radio under the band the name by the QR and what scanning does in the strip`() {
        val layout = channelBadgeLayout(hiking, keyedQr, "JOIN MY MESH", FixedWidthMeasurer)

        assertEquals(
            listOf(
                LabelOp.Text("JOIN", x = 223, yCenter = 38, size = 46, white = true),
                LabelOp.Text("MY MESH", x = 223, yCenter = 74, size = 26, white = true),
                LabelOp.Text("Adds 2 channels", x = 28, yCenter = 357, size = 28, white = true),
                LabelOp.Text("EU_868 · LongFast", x = 64, yCenter = 119, size = 42),
                LabelOp.Text("Hiking", x = 48, yCenter = 240, size = 72),
            ),
            layout.texts(),
        )
    }

    // One line of this name fits the column only at 27, under the 32 `render_channel_badge` wraps below, and its two
    // lines fit at the 44 a wrapped name starts from, 4 dots apart.
    @Test
    fun `a name too long for one line by the QR is set on two`() {
        val layout =
            channelBadgeLayout(hiking.copy(title = "Mountain Rescue Team"), keyedQr, "JOIN MY MESH", FixedWidthMeasurer)

        assertEquals(
            listOf(
                LabelOp.Text("Mountain", x = 72, yCenter = 216, size = 44),
                LabelOp.Text("Rescue Team", x = 33, yCenter = 264, size = 44),
            ),
            layout.texts().takeLast(2),
        )
    }

    // The band is one translated string, and the Japanese one has no space to part it at: it is the band's only line,
    // in the middle of the 84 dots from row 8.
    @Test
    fun `a band without a space is one line in the middle of the band`() {
        val layout = nameBadgeLayout(wanderer, keyedQr, "わたしのノードは", FixedWidthMeasurer)

        assertEquals(
            listOf(
                LabelOp.Text("わたしのノードは", x = 168, yCenter = 50, size = 46, white = true),
                LabelOp.Text("!deadbeef", x = 28, yCenter = 357, size = 28, white = true),
            ),
            layout.texts().filter { it.white },
        )
    }
}
