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

private val BodyLarge =
    TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.5.sp,
    )

private val BodyMedium =
    TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.25.sp,
    )

/**
 * Complete expressive typescale for the Meshtastic application.
 *
 * Body text, emphasized or not, is at least 16.sp per design standards §5; Material's emphasized body tokens would drop
 * `bodyMediumEmphasized` to 14.sp. Every other style comes from Material's tokens.
 */
val AppTypography =
    // The fontFamily constructor fills unset styles from Material's tokens. Without it Kotlin picks the 15-style
    // constructor, which sets every emphasized style equal to its base style.
    Typography(
        fontFamily = FontFamily.SansSerif,
        bodyLarge = BodyLarge,
        bodyMedium = BodyMedium,
        bodyLargeEmphasized = BodyLarge.copy(fontWeight = FontWeight.Medium),
        bodyMediumEmphasized = BodyMedium.copy(fontWeight = FontWeight.Medium),
    )
