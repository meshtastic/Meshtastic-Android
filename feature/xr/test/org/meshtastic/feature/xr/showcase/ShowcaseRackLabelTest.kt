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
package org.meshtastic.feature.xr.showcase

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

// WCAG: luminance of sRGB 0.72 is ((0.72 + 0.055) / 1.055)^2.4 = 0.479, times 0.7152 for green = 0.343.
class ShowcaseRackLabelTest {
    @Test
    fun `a mid green cell takes black for 7_8 to 1 contrast over white's 2_7`() {
        assertEquals(Color.Black, rackLabelColor(Color(0f, 0.72f, 0f)))
    }

    @Test
    fun `a dark offline cell keeps a white label`() {
        assertEquals(Color.White, rackLabelColor(Color(0.2f, 0.2f, 0.2f)))
    }
}
