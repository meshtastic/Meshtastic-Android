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
package org.meshtastic.core.ui.component

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.MIN_TEXT_CONTRAST
import org.meshtastic.core.ui.theme.contrastRatio
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class EventFoilTest {

    /** The event title sits on moving foil, so a bright band or glint must not wash it out at any tilt. */
    @Test
    fun foilNeverDropsTitleContrastBelowTheTextMinimum() = runComposeUiTest {
        for (
        (base, text) in
        listOf(NAVY to Color.White, RED to Color.White, ORANGE to Color.White, GOLD to Color.Black)
        ) {
            for (tilt in listOf(-0.6f, -0.2f, 0f, 0.3f, 0.6f)) {
                val pixels = render(base, listOf(base, Color.White, Color.Yellow, Color.Black), text, tilt).toPixelMap()
                val worst =
                    (0 until pixels.width).minOf { x ->
                        (0 until pixels.height).minOf { y ->
                            contrastRatio(text.copy(alpha = 0.8f).compositeOver(pixels[x, y]), pixels[x, y])
                        }
                    }
                // A brand color that already misses the minimum flat may stay where it was.
                val flat = contrastRatio(text.copy(alpha = 0.8f).compositeOver(base), base)
                assertTrue(worst >= minOf(flat, MIN_TEXT_CONTRAST) - ROUNDING, "$base at tilt $tilt: $worst")
            }
        }
    }

    /** A phone lying still reports a jittering gravity, which would otherwise redraw the shader at sensor rate. */
    @Test
    fun sensorNoiseAtRestDoesNotRedraw() {
        val filter = TiltFilter()
        assertNull(filter.update(Offset(0.1f, 0.7f)))
        repeat(200) { assertNull(filter.update(Offset(0.1f + if (it % 2 == 0) 0.003f else -0.003f, 0.7f))) }
    }

    @Test
    fun tiltIsRelativeToTheFirstReading() {
        val filter = TiltFilter()
        var tilt = Offset.Zero
        filter.update(Offset(0.1f, 0.7f))
        repeat(100) { filter.update(Offset(0.4f, 0.7f))?.let { tilt = it } }
        assertEquals(0.3f, tilt.x, 0.01f)
        assertEquals(0f, tilt.y, 0.01f)
    }

    private fun render(base: Color, palette: List<Color>, text: Color, tilt: Float): ImageBitmap {
        val foil = assertNotNull(foilShaderOrNull())
        foil.setFoil(base, palette, text)
        foil.uniform("size", WIDTH, HEIGHT)
        foil.uniform("pxPerDp", 1f)
        foil.uniform("tilt", tilt, tilt / 2)
        val image = ImageBitmap(WIDTH.toInt(), HEIGHT.toInt())
        val paint = Paint().apply { shader = foil.build() }
        Canvas(image).drawRect(0f, 0f, WIDTH, HEIGHT, paint)
        return image
    }

    private companion object {
        val NAVY = Color(0xFF0D294A)
        val RED = Color(0xFFBF1E2E)
        val ORANGE = Color(0xFFE94F1D)
        val GOLD = Color(0xFFF2C94C)
        const val WIDTH = 360f
        const val HEIGHT = 100f

        /** 8-bit pixels round the shader's limit. */
        const val ROUNDING = 0.05f
    }
}
