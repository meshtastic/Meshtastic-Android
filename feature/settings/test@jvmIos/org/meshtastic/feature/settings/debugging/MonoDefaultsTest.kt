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
package org.meshtastic.feature.settings.debugging

import androidx.compose.ui.graphics.Color
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.ScreenColors
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.sdk.DisplayImage
import kotlin.test.Test
import kotlin.test.assertEquals

class MonoDefaultsTest {

    private val model = ScreenColors(on = 0xFF000000.toInt(), off = 0xFFCBCCCB.toInt())
    private val palette = DisplayPalette.Builder().also { it.default_on_color = 0xF800 }.build()

    @Test
    fun `a frame that references no palette takes the model's panel colors`() {
        assertEquals(Color(model.on) to Color(model.off), monoDefaults(0, null, model))
    }

    @Test
    fun `a frame's own palette wins over the model's colors`() {
        val (on, _) = monoDefaults(paletteSignature = 42, palette = palette, modelColors = model)

        assertEquals(Color.Red, on)
    }

    @Test
    fun `a frame whose palette never arrived is not painted in the model's colors`() {
        assertEquals(Color.White to Color.Black, monoDefaults(42, null, model))
    }

    @Test
    fun `without a model the frame stays white on black`() {
        assertEquals(Color.White to Color.Black, monoDefaults(0, null, null))
    }

    @Test
    fun `a set pixel is drawn in the model's on color and a clear one in its off color`() {
        val frame = DisplayImage(8, 8, DisplayFrame.Format.MONO_VLSB, 1, 0, ByteArray(8) { 0x01 }.toByteString())

        val bitmap = renderFrame(frame, palette = null, modelColors = model)

        val pixels = IntArray(64)
        bitmap.readPixels(pixels, width = 8, height = 8)
        assertEquals(model.on, pixels[0])
        assertEquals(model.off, pixels[8])
    }
}
