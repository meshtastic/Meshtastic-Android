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

/**
 * A 50 mm round label is a circle of 200 dots radius centered on a 384 x 396 canvas, and ink keeps 10 dots inside it.
 * No reference draws this label: positions are worked by hand from that circle with [FixedWidthMeasurer]'s rule.
 */
class LabelRoundTest {
    private val keyedQr = FittedQr("", QrModules(45, BooleanArray(45 * 45)), dotsPerModule = 4)
    private val wanderer = NameTagContent("WPG", "Wandering Pack Goblin", "!deadbeef")

    private fun LabelLayout.texts() = ops.filterIsInstance<LabelOp.Text>()

    /** The corners of every line of text and of the QR, as squared distances from the center of the circle. */
    private fun LabelLayout.reach(): List<Int> {
        val boxes =
            texts().map {
                val wide = (it.text.length * it.size * 0.6f).toInt()
                listOf(it.x, it.yCenter - it.size / 2, it.x + wide, it.yCenter + it.size / 2)
            } +
                ops.filterIsInstance<LabelOp.Qr>().map {
                    val side = it.modules.size * it.dotsPerModule
                    listOf(it.x, it.y, it.x + side, it.y + side)
                }
        return boxes.flatMap { (left, top, right, bottom) ->
            listOf(left to top, right to top, left to bottom, right to bottom).map { (x, y) ->
                (x - width / 2) * (x - width / 2) + (y - height / 2) * (y - height / 2)
            }
        }
    }

    // Characterization: the mark is 54 dots wide at 28 tall, centered in the cap, and the cap's words sit in its lower
    // 40 dots, where the chord is 260 dots, and each line is
    // centered: WPG is 72 wide at 40, the long name 214 at 17 in a 222 chord, the node ID 86 at 16.
    @Test
    fun `a round name tag centers the short name over the QR and the long name and node ID under it`() {
        val layout = roundNameLayout(wanderer, keyedQr, "HELLO MY NODE IS", FixedWidthMeasurer)

        assertEquals(
            LabelLayout(
                width = 384,
                height = 396,
                ops =
                listOf(
                    LabelOp.Band(0, 0, 384, 52, "", size = 24, condensed = false),
                    LabelOp.Mark(right = 219, bottom = 46, height = 28, white = true),
                    LabelOp.Band(0, 52, 384, 40, "HELLO MY NODE IS", size = 24, side = 62, condensed = false),
                    LabelOp.Qr(keyedQr.modules, x = 102, y = 146, dotsPerModule = 4),
                    LabelOp.Text("WPG", x = 156, yCenter = 118, size = 40),
                    LabelOp.Text("Wandering Pack Goblin", x = 85, yCenter = 342, size = 17),
                    LabelOp.Text("!deadbeef", x = 149, yCenter = 366, size = 16),
                ),
                headDots = 384,
                acrossHead = true,
                inkToEdge = true,
                clipRadius = 190,
            ),
            layout,
        )
    }

    @Test
    fun `text too long for a round label is cut to the circle at its own height`() {
        val long = "W".repeat(60)
        val name = roundNameLayout(NameTagContent(long, long, long), keyedQr, long, FixedWidthMeasurer)
        val channel = roundChannelLayout(ChannelLabelContent(long, long, long), keyedQr, long, FixedWidthMeasurer)

        assertEquals(emptyList(), (name.reach() + channel.reach()).filter { it > 190 * 190 })
    }

    // The bottom chord is 142 dots, 14 characters at the bottom line's size.
    @Test
    fun `a connect label's bottom line is the longest footer that fits the circle there`() {
        val footers = listOf("!deadbeef · Bluetooth", "Bluetooth")

        val layout = roundNameLayout(wanderer, keyedQr, "SCAN TO CONNECT", FixedWidthMeasurer, footers)

        assertEquals(LabelOp.Text("Bluetooth", x = 149, yCenter = 366, size = 16), layout.texts().last())
    }

    @Test
    fun `a round channel label has the channel name over the QR and the radio and action under it`() {
        val content = ChannelLabelContent("LongFast", "US · Default", "Scan to add")

        val layout = roundChannelLayout(content, keyedQr, "JOIN MY MESH", FixedWidthMeasurer)

        assertEquals(
            listOf(
                LabelOp.Text("LongFast", x = 96, yCenter = 118, size = 40),
                LabelOp.Text("US · Default", x = 120, yCenter = 342, size = 20),
                LabelOp.Text("Scan to add", x = 139, yCenter = 366, size = 16),
            ),
            layout.texts(),
        )
    }
}
