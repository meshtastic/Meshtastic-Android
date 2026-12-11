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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.voc_elevated
import org.meshtastic.core.resources.voc_high
import org.meshtastic.core.resources.voc_normal
import org.meshtastic.core.ui.theme.AqiSeverityColors
import kotlin.math.roundToInt

/**
 * Bands for the Sensirion VOC Index (1-500), the thresholds the firmware's device screen uses. The index is relative to
 * the sensor's own learned baseline of 100, so Normal covers it; the band name is always shown with the value.
 */
@Stable
@Suppress("MagicNumber")
enum class VocSeverity(
    @Stable val tones: AqiSeverityColors.Tones,
    @Stable val labelRes: StringResource,
    val range: IntRange,
    /** Swatch and index bar color; text uses [tones]. */
    val fill: Color,
) {
    NORMAL(AqiSeverityColors.Good, Res.string.voc_normal, 0..150, Color(0xFF00E400)),
    ELEVATED(AqiSeverityColors.Moderate, Res.string.voc_elevated, 151..300, Color(0xFFFFFF00)),
    HIGH(AqiSeverityColors.Unhealthy, Res.string.voc_high, 301..Int.MAX_VALUE, Color(0xFFFF0000)),
    ;

    fun colorFor(darkTheme: Boolean): Color = if (darkTheme) tones.dark else tones.light

    /** The band color for the applied theme, resolved from the surface in use as [PmAqiSeverity.color] is. */
    @Composable fun color(): Color = colorFor(MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE)

    companion object {
        private const val DARK_SURFACE_LUMINANCE = 0.5f

        /** The index as the whole number shown, or null when the radio sent a non-finite or negative value. */
        fun displayIndex(index: Float?): Int? = index?.takeIf { it.isFinite() && it >= 0f }?.roundToInt()

        /** The band for a [displayIndex] value, so the number shown and its band never disagree at an edge. */
        fun fromIndex(index: Int): VocSeverity = when {
            index <= NORMAL.range.last -> NORMAL
            index <= ELEVATED.range.last -> ELEVATED
            else -> HIGH
        }
    }
}
