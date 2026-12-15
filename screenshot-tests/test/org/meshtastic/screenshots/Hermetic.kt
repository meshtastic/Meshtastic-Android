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

package org.meshtastic.screenshots

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import org.meshtastic.core.common.util.appClock
import org.meshtastic.core.ui.theme.EventFonts
import org.meshtastic.core.ui.theme.EventTheme
import kotlin.time.Clock
import kotlin.time.Instant

/** Host-independent inputs: bundled typefaces (`testResources/fonts`, see `VERSION` there) and a pinned clock. */
object Hermetic {
    // 2h after the `lastHeard = 1700000000` the node previews carry, so "Last heard" reads about 2 hours.
    val NOW: Instant = Instant.fromEpochSeconds(1_700_000_000L + 2 * 3600)

    private fun face(name: String, weight: FontWeight, style: FontStyle = FontStyle.Normal) = Font(
        identity = name,
        data =
        checkNotNull(Hermetic::class.java.getResourceAsStream("/fonts/$name.ttf")) { "missing font $name" }
            .use { it.readBytes() },
        weight = weight,
        style = style,
    )

    val roboto: FontFamily by lazy {
        FontFamily(
            face("Roboto-Regular", FontWeight.Normal),
            face("Roboto-Italic", FontWeight.Normal, FontStyle.Italic),
            face("Roboto-Medium", FontWeight.Medium),
            face("Roboto-MediumItalic", FontWeight.Medium, FontStyle.Italic),
            face("Roboto-Bold", FontWeight.Bold),
            face("Roboto-BoldItalic", FontWeight.Bold, FontStyle.Italic),
        )
    }

    val robotoMono: FontFamily by lazy {
        FontFamily(
            face("RobotoMono-Regular", FontWeight.Normal),
            face("RobotoMono-Italic", FontWeight.Normal, FontStyle.Italic),
            face("RobotoMono-Bold", FontWeight.Bold),
            face("RobotoMono-BoldItalic", FontWeight.Bold, FontStyle.Italic),
        )
    }

    val eventTheme: EventTheme by lazy { EventTheme(fonts = EventFonts(heading = roboto, body = roboto)) }

    fun pinClock() {
        appClock =
            object : Clock {
                override fun now(): Instant = NOW
            }
    }
}
