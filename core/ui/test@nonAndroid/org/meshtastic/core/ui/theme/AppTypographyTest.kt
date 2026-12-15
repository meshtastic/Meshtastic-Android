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

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun Typography.emphasizedPairs(): Map<String, Pair<TextStyle, TextStyle>> = mapOf(
    "displayLarge" to (displayLarge to displayLargeEmphasized),
    "displayMedium" to (displayMedium to displayMediumEmphasized),
    "displaySmall" to (displaySmall to displaySmallEmphasized),
    "headlineLarge" to (headlineLarge to headlineLargeEmphasized),
    "headlineMedium" to (headlineMedium to headlineMediumEmphasized),
    "headlineSmall" to (headlineSmall to headlineSmallEmphasized),
    "titleLarge" to (titleLarge to titleLargeEmphasized),
    "titleMedium" to (titleMedium to titleMediumEmphasized),
    "titleSmall" to (titleSmall to titleSmallEmphasized),
    "bodyLarge" to (bodyLarge to bodyLargeEmphasized),
    "bodyMedium" to (bodyMedium to bodyMediumEmphasized),
    "bodySmall" to (bodySmall to bodySmallEmphasized),
    "labelLarge" to (labelLarge to labelLargeEmphasized),
    "labelMedium" to (labelMedium to labelMediumEmphasized),
    "labelSmall" to (labelSmall to labelSmallEmphasized),
)

class AppTypographyTest {

    @Test
    fun `every emphasized style is heavier than its base style`() {
        // Material's type scale sets each emphasized style one weight step above its base: Regular to Medium, or
        // Medium to Bold.
        AppTypography.emphasizedPairs().forEach { (name, styles) ->
            val (base, emphasized) = styles
            val baseWeight = (base.fontWeight ?: FontWeight.Normal).weight
            val emphasizedWeight = (emphasized.fontWeight ?: FontWeight.Normal).weight
            assertTrue(emphasizedWeight > baseWeight, "$name: emphasized $emphasizedWeight is not above $baseWeight")
        }
    }

    @Test
    fun `body text stays at 16sp with or without emphasis`() {
        // Design standards section 5: default body text is 16px.
        assertEquals(16.sp, AppTypography.bodyLarge.fontSize)
        assertEquals(16.sp, AppTypography.bodyMedium.fontSize)
        assertEquals(16.sp, AppTypography.bodyLargeEmphasized.fontSize)
        assertEquals(16.sp, AppTypography.bodyMediumEmphasized.fontSize)
    }

    @Test
    fun `event fonts reach the emphasized styles`() {
        val typography =
            AppTypography.withEventFonts(EventFonts(heading = FontFamily.Serif, body = FontFamily.Monospace))

        assertEquals(FontFamily.Serif, typography.titleLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Serif, typography.displaySmallEmphasized.fontFamily)
        assertEquals(FontFamily.Monospace, typography.bodyLargeEmphasized.fontFamily)
        assertEquals(FontFamily.Monospace, typography.labelSmallEmphasized.fontFamily)
    }
}
