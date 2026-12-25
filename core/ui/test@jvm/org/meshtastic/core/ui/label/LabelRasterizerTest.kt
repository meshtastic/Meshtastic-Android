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

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import org.meshtastic.core.ble.niimbot.LabelBitmap
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Draws with the bundled emoji font and the desktop's default text font, as the app does on a device. */
@OptIn(InternalComposeUiApi::class)
class LabelRasterizerTest {
    // Compose registers its text implementation when a scene starts, and nothing here starts one.
    init {
        registerSkikoComposeImplementation()
    }

    private val emojiFont = FontFamily(Font(File("../resources/composeResources/font/NotoEmoji-Regular.ttf")))
    private val rasterizer =
        LabelRasterizer(
            TextMeasurer(createFontFamilyResolver(), LocaleList("en-US"), Density(1f), LayoutDirection.Ltr),
            emojiFont,
        )

    /** Ink in reading orientation, undoing the quarter turn onto the head. */
    private fun LabelBitmap.inkAt(x: Int, y: Int) = isInk(x = width - 1 - y, y = x)

    // design#185 item 7: text 2 dots inside the top and bottom of 12 mm stock and 3 from each end.
    @Test
    fun `text and the mark never print outside the margins even when a layout puts them there`() {
        val layout =
            LabelLayout(
                width = 120,
                height = 96,
                ops =
                listOf(
                    LabelOp.Text("MMMMMMMMMMMMMMMM", x = -4, yCenter = 4, size = 30),
                    LabelOp.Text("MMMMMMMMMMMMMMMM", x = 0, yCenter = 92, size = 30),
                    LabelOp.Band(x = 0, y = 40, width = 120, height = 22, text = "MMMM", size = 21),
                    LabelOp.Mark(right = 122, bottom = 97, height = 18),
                ),
            )

        val bitmap = assertNotNull(rasterizer.render(layout)).bitmap

        val outside =
            (0 until 120)
                .flatMap { x -> (0 until 96).map { y -> x to y } }
                .filter { (x, y) -> x < 3 || x >= 117 || y < 2 || y >= 94 }
        assertEquals(emptyList(), outside.filter { (x, y) -> bitmap.inkAt(x, y) })
        val inkedRows = (0 until 96).filter { y -> (3 until 117).any { x -> bitmap.inkAt(x, y) } }
        assertEquals(2 to 93, inkedRows.first() to inkedRows.last(), "the text itself is drawn up to the margin")
    }

    // labeltastic's `card_band`: black from edge to edge of the head, the mark in white inside it, and its `_card`
    // canvas is already in printer orientation.
    @Test
    fun `a card prints as drawn with its band from edge to edge and the mark in white`() {
        val layout =
            LabelLayout(
                width = 384,
                height = 236,
                ops =
                listOf(
                    LabelOp.Band(0, 0, 384, 40, text = "", size = 24, side = 78, condensed = false),
                    LabelOp.Mark(right = 70, bottom = 34, height = 28, white = true),
                ),
                headDots = 384,
                acrossHead = true,
                inkToEdge = true,
            )

        val bitmap = assertNotNull(rasterizer.render(layout)).bitmap

        assertEquals(384 to 236, bitmap.width to bitmap.height)
        val white =
            (0 until 40).flatMap { y -> (0 until 384).filterNot { x -> bitmap.isInk(x, y) }.map { x -> x to y } }
        assertEquals(true, white.isNotEmpty() && white.all { (x, y) -> x in 16 until 70 && y in 6 until 34 })
        assertEquals(emptyList(), (40 until 236).filter { y -> (0 until 384).any { x -> bitmap.isInk(x, y) } })
    }

    // A round label's die cut is a circle, so a band drawn across the canvas prints only inside the layout's radius:
    // 184 dots from the center at (192, 198) reaches up to row 14 on the center line.
    @Test
    fun `a round label prints its band only inside the circle`() {
        val layout =
            LabelLayout(
                width = 384,
                height = 396,
                ops = listOf(LabelOp.Band(0, 0, 384, 84, text = "", size = 24, condensed = false)),
                headDots = 384,
                acrossHead = true,
                inkToEdge = true,
                clipRadius = 184,
            )

        val bitmap = assertNotNull(rasterizer.render(layout)).bitmap

        assertEquals(
            listOf(false, false, true, true, false, false),
            listOf(0 to 0, 192 to 10, 192 to 18, 100 to 80, 20 to 80, 192 to 90).map { (x, y) -> bitmap.isInk(x, y) },
        )
    }

    // labeltastic's `_Badge` draws its band and strip with `rounded_rectangle` and the words on them in white. A corner
    // of radius 14 leaves the block's corner dots white, and its arcs end 14 dots in from each side.
    @Test
    fun `a block prints black with its corners rounded and white text shows on it`() {
        val layout =
            LabelLayout(
                width = 120,
                height = 96,
                ops =
                listOf(
                    LabelOp.Block(x = 10, y = 20, width = 100, height = 56, radius = 14),
                    LabelOp.Text("MM", x = 40, yCenter = 48, size = 30, white = true),
                ),
                inkToEdge = true,
            )

        val bitmap = assertNotNull(rasterizer.render(layout)).bitmap

        val corners = listOf(10 to 20, 109 to 20, 10 to 75, 109 to 75)
        val sides = listOf(60 to 20, 60 to 75, 10 to 48, 109 to 48)
        assertEquals(List(4) { false } + List(4) { true }, (corners + sides).map { (x, y) -> bitmap.inkAt(x, y) })
        val betweenCorners = (24 until 96).flatMap { x -> (20 until 76).map { y -> x to y } }
        assertEquals(true, betweenCorners.any { (x, y) -> !bitmap.inkAt(x, y) }, "the words are white on the block")
    }

    // design#185 item 4 and item 7: whole dots per module, and the QR may use the full head height.
    @Test
    fun `a QR module prints as a square of whole dots and may reach the edge of the head`() {
        val modules = QrModules(2, booleanArrayOf(true, false, false, true))
        val layout = LabelLayout(60, 96, listOf(LabelOp.Qr(modules, x = 5, y = 0, dotsPerModule = 3)))

        val bitmap = assertNotNull(rasterizer.render(layout)).bitmap

        val ink = (0 until 60).flatMap { x -> (0 until 96).map { y -> x to y } }.filter { (x, y) -> bitmap.inkAt(x, y) }
        val square = { left: Int, top: Int ->
            (left until left + 3).flatMap { x -> (top until top + 3).map { x to it } }
        }
        assertEquals((square(5, 0) + square(8, 3)).toSet(), ink.toSet())
    }
}
