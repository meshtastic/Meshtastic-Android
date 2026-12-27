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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.meshtastic.core.ui.theme.AqiSeverityColors

private const val DARK_SURFACE_LUMINANCE = 0.5f

/**
 * CO₂ severity bands, each from [minPpm] up to the next one's, per meshtastic/design#53. [color] is for fills only:
 * most of them fail as text, so text uses [tones].
 */
@Suppress("MagicNumber")
enum class Co2Severity(val color: Color, val label: String, val minPpm: Int) {
    GOOD(Color(0xFF4CAF50), "Good", 0),
    STUFFY(Color(0xFFFFC107), "Stuffy", 1000),
    POOR(Color(0xFFFF9800), "Poor", 2000),
    UNSAFE(Color(0xFFF44336), "Unsafe", 5000),
    EVACUATE(Color(0xFFB71C1C), "Evacuate", 30000),
    ;

    val tones: AqiSeverityColors.Tones
        get() =
            when (this) {
                GOOD -> AqiSeverityColors.Good
                STUFFY -> AqiSeverityColors.Moderate
                POOR -> AqiSeverityColors.UnhealthySensitive
                UNSAFE -> AqiSeverityColors.Unhealthy
                EVACUATE -> AqiSeverityColors.Hazardous
            }

    /** The text color for the applied theme, which can differ from the system's. */
    @Composable
    fun textColor(): Color =
        if (MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE) tones.dark else tones.light

    companion object {
        /** Returns the [Co2Severity] for the given [ppm] value, or null if ppm is 0 or negative. */
        fun fromPpm(ppm: Int): Co2Severity? = if (ppm <= 0) null else entries.last { ppm >= it.minPpm }
    }
}
