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

import org.meshtastic.core.ble.niimbot.LabelPrinterModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Expected positions and sizes are what labeltastic's `_card` and `render_channel_card` draw on 50 x 30 mm stock with
 * their text measurement replaced by [FixedWidthMeasurer]'s rule. A 45-module code gets 4 dots per module in the 188
 * dots under the band, so it sits 4 dots inside that square and the text column is 156 dots wide.
 */
class LabelCardTest {
    private val keyedQr = FittedQr("", QrModules(45, BooleanArray(45 * 45)), dotsPerModule = 4)
    private val wanderer = NameTagContent("WPG", "Wandering Pack Goblin", "!deadbeef")

    private fun LabelLayout.texts() = ops.filterIsInstance<LabelOp.Text>()

    @Test
    fun `a name card has the band and mark on top the QR on the right and the names and node ID on the left`() {
        val layout = nameCardLayout(wanderer, keyedQr, "HELLO MY NODE IS", FixedWidthMeasurer)

        assertEquals(
            listOf(384, 236, 384, true),
            listOf(layout.width, layout.height, layout.headDots, layout.acrossHead),
        )
        assertEquals(
            listOf(
                LabelOp.Band(0, 0, 384, 40, "HELLO MY NODE IS", size = 24, side = 78, condensed = false),
                LabelOp.Mark(right = 70, bottom = 34, height = 28, white = true),
                LabelOp.Qr(keyedQr.modules, x = 184, y = 48, dotsPerModule = 4),
                LabelOp.Text("WPG", x = 16, yCenter = 92, size = 56),
                LabelOp.Text("Wandering", x = 16, yCenter = 146, size = 20),
                LabelOp.Text("Pack Goblin", x = 16, yCenter = 168, size = 20),
                LabelOp.Text("!deadbeef", x = 16, yCenter = 208, size = 20),
            ),
            layout.ops,
        )
    }

    // No reference draws this one: it is the 30 mm card with every measure scaled by 384/236 and rounded, on a canvas
    // 636 dots long. The values are that rule worked by hand, so this pins the scaling and is not a port.
    @Test
    fun `an 80 mm card is the 30 mm card scaled to the head and read along the feed`() {
        val qr = FittedQr("", QrModules(45, BooleanArray(45 * 45)), dotsPerModule = 6)

        val layout = nameCardLayout(wanderer, qr, "HELLO MY NODE IS", FixedWidthMeasurer, size = CardSize.of(80))

        assertEquals(
            LabelLayout(
                width = 636,
                height = 384,
                ops =
                listOf(
                    LabelOp.Band(0, 0, 636, 65, "HELLO MY NODE IS", size = 39, side = 127, condensed = false),
                    LabelOp.Mark(right = 114, bottom = 55, height = 46, white = true),
                    LabelOp.Qr(qr.modules, x = 322, y = 89, dotsPerModule = 6),
                    LabelOp.Text("WPG", x = 26, yCenter = 150, size = 91),
                    LabelOp.Text("Wandering", x = 26, yCenter = 237, size = 33),
                    LabelOp.Text("Pack Goblin", x = 26, yCenter = 273, size = 33),
                    LabelOp.Text("!deadbeef", x = 26, yCenter = 338, size = 33),
                ),
                headDots = 384,
                acrossHead = false,
                inkToEdge = true,
            ),
            layout,
        )
    }

    // The length is remembered once for every printer, and a D110's 40 mm is not a B1 length nor a B1's 80 a D110's.
    @Test
    fun `a remembered length the printer does not print falls back to one it does`() {
        assertEquals(
            listOf(30, 80, 50, 40, 30, 30),
            listOf(
                LabelPrinterModel.B1.lengthOrDefault(40),
                LabelPrinterModel.B1.lengthOrDefault(80),
                LabelPrinterModel.B1.lengthOrDefault(50),
                LabelPrinterModel.D110.lengthOrDefault(80),
                LabelPrinterModel.D110.lengthOrDefault(30),
                // The CTP-500 has no round labels.
                LabelPrinterModel.CTP500.lengthOrDefault(50),
            ),
        )
    }

    @Test
    fun `a long name that fits one line prints on it`() {
        assertEquals(
            LabelOp.Text("Goblin", x = 16, yCenter = 160, size = 24),
            nameCardLayout(wanderer.copy(longName = "Goblin"), keyedQr, "", FixedWidthMeasurer).texts()[1],
        )
    }

    @Test
    fun `a connect card lifts the names and the node ID to say how it connects under them`() {
        val link = "meshtastic://meshtastic/connections?address=xAA:BB:CC:DD:EE:FF"
        val connect = LabelSpec.Connect(wanderer, "$link&pin=123456", link, "SCAN TO CONNECT", "Bluetooth", "PIN")

        val layout = assertNotNull(connect.cardLayout(FixedWidthMeasurer) { QrModules(45, BooleanArray(45 * 45)) })

        assertEquals(
            listOf(
                LabelOp.Text("WPG", x = 16, yCenter = 82, size = 48),
                LabelOp.Text("Wandering", x = 16, yCenter = 126, size = 20),
                LabelOp.Text("Pack Goblin", x = 16, yCenter = 148, size = 20),
                LabelOp.Text("!deadbeef", x = 16, yCenter = 188, size = 20),
                LabelOp.Text("Bluetooth · PIN", x = 16, yCenter = 214, size = 16),
            ),
            layout.texts(),
        )
    }

    @Test
    fun `a channel card stacks the name the radio and what scanning does beside the QR`() {
        val content = ChannelLabelContent("Hiking", "EU_868 · LongFast", "Adds 2 channels")

        val layout = channelCardLayout(content, keyedQr, "JOIN MY MESH", FixedWidthMeasurer)

        assertEquals(
            listOf(
                LabelOp.Text("Hiking", x = 16, yCenter = 90, size = 43),
                LabelOp.Text("EU_868 · LongFast", x = 16, yCenter = 152, size = 15),
                LabelOp.Text("Adds 2 channels", x = 16, yCenter = 210, size = 17),
            ),
            layout.texts(),
        )
    }
}
