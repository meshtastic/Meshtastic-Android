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
package org.meshtastic.core.ui.theme

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Pins green text at WCAG AA contrast on the light surfaces it sits on, which Green 600 and Green 700 both miss. */
class GreenTextColorTest {

    private val light = lightColorScheme(primary = primaryLight, surface = surfaceLight)

    @Test
    fun primaryTextMeetsAaTextContrastOnEveryLightContainer() {
        listOf(surfaceLight, surfaceContainerLowLight, surfaceContainerHighLight, surfaceContainerHighestLight)
            .forEach {
                assertAaText(light.primaryText, it)
            }
    }

    @Test
    fun aThemeWithItsOwnPrimaryKeepsItForText() {
        val eventPrimary = Color(0xFF6A1B9A)
        assertEquals(eventPrimary, lightColorScheme(primary = eventPrimary, surface = surfaceLight).primaryText)
    }

    @Test
    fun onlineTintMeetsAaTextContrastOnTheLightSurfaceAndCard() {
        listOf(surfaceLight, surfaceContainerHighestLight).forEach { assertAaText(light.StatusGreen, it) }
    }

    private fun assertAaText(text: Color, surface: Color) {
        val ratio = contrastRatio(text, surface)
        assertTrue(ratio >= MIN_TEXT_CONTRAST, "text $text on $surface is $ratio:1, below $MIN_TEXT_CONTRAST:1")
    }
}
