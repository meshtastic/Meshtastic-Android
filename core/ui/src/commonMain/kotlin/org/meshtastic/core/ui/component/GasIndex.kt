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
import org.meshtastic.core.resources.gas_index_high
import org.meshtastic.core.resources.gas_index_moderate
import org.meshtastic.core.resources.gas_index_normal
import org.meshtastic.core.resources.gas_index_very_high
import org.meshtastic.core.ui.theme.AqiSeverityColors
import kotlin.math.roundToInt

/** The bands the Sensirion VOC and NOx indexes share; [GasIndex] holds each index's edges. */
@Stable
@Suppress("MagicNumber")
enum class GasIndexSeverity(
    @Stable val tones: AqiSeverityColors.Tones,
    @Stable val labelRes: StringResource,
    /** Swatch and index bar color; text uses [tones]. */
    val fill: Color,
) {
    NORMAL(AqiSeverityColors.Good, Res.string.gas_index_normal, Color(0xFF00E400)),
    MODERATE(AqiSeverityColors.Moderate, Res.string.gas_index_moderate, Color(0xFFFFFF00)),
    HIGH(AqiSeverityColors.UnhealthySensitive, Res.string.gas_index_high, Color(0xFFFF7E00)),
    VERY_HIGH(AqiSeverityColors.Unhealthy, Res.string.gas_index_very_high, Color(0xFFFF0000)),
    ;

    fun colorFor(darkTheme: Boolean): Color = if (darkTheme) tones.dark else tones.light

    /** The band color for the applied theme, resolved from the surface in use as [PmAqiSeverity.color] is. */
    @Composable fun color(): Color = colorFor(MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE)

    private companion object {
        const val DARK_SURFACE_LUMINANCE = 0.5f
    }
}

/**
 * A Sensirion gas index (1-500) and the last value of each of its bands but the open-ended last one, per
 * meshtastic/design#53. Both indexes are relative to the sensor's own baseline, so the bands are cut-offs rather than
 * health limits and the band name is always shown with the value.
 */
@Suppress("MagicNumber")
enum class GasIndex(private val normalMax: Int, private val moderateMax: Int, private val highMax: Int) {
    VOC(normalMax = 100, moderateMax = 250, highMax = 400),
    NOX(normalMax = 20, moderateMax = 150, highMax = 300),
    ;

    /** The band for a [displayIndex] value, so the number shown and its band never disagree at an edge. */
    fun severity(index: Int): GasIndexSeverity = when {
        index <= normalMax -> GasIndexSeverity.NORMAL
        index <= moderateMax -> GasIndexSeverity.MODERATE
        index <= highMax -> GasIndexSeverity.HIGH
        else -> GasIndexSeverity.VERY_HIGH
    }

    /** The values [severity] covers on this index. */
    fun range(severity: GasIndexSeverity): IntRange = when (severity) {
        GasIndexSeverity.NORMAL -> 0..normalMax
        GasIndexSeverity.MODERATE -> normalMax + 1..moderateMax
        GasIndexSeverity.HIGH -> moderateMax + 1..highMax
        GasIndexSeverity.VERY_HIGH -> highMax + 1..Int.MAX_VALUE
    }

    companion object {
        /** The index as the whole number shown, or null when the radio sent a non-finite or negative value. */
        fun displayIndex(index: Float?): Int? = index?.takeIf { it.isFinite() && it >= 0f }?.roundToInt()
    }
}
