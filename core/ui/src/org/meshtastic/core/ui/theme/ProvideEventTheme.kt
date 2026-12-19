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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.ui.util.LocalEventBranding
import org.meshtastic.core.ui.util.accentColorOrNull
import org.meshtastic.core.ui.util.brandHighlightOrNull
import org.meshtastic.core.ui.util.brandPalette

/**
 * Provides the active [eventEdition] to [LocalEventBranding] and, while [enabled], the ambient [EventTheme] derived
 * from it to [LocalEventTheme], with the opt-out toggle on [LocalEventThemeToggle]. A host with no downloadable fonts
 * passes the default [fontResolver].
 */
@Composable
fun ProvideEventTheme(
    eventEdition: EventFirmwareEdition?,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    fontResolver: EventFontResolver = NoEventFonts,
    content: @Composable () -> Unit,
) {
    val eventTheme =
        remember(eventEdition, enabled, fontResolver) {
            eventEdition
                ?.takeIf { enabled }
                ?.let {
                    EventTheme(
                        accent = it.accentColorOrNull(),
                        highlight = it.brandHighlightOrNull(),
                        palette = it.brandPalette(),
                        fonts = fontResolver.resolve(it.theme?.fonts),
                    )
                }
        }
    CompositionLocalProvider(
        LocalEventBranding provides eventEdition,
        LocalEventTheme provides eventTheme,
        LocalEventThemeToggle provides EventThemeToggle(enabled = enabled, onChange = onEnabledChange),
        content = content,
    )
}

private val NoEventFonts = EventFontResolver { null }
