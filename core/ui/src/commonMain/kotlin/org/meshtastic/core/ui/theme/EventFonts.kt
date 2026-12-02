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
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import org.meshtastic.core.model.EventFirmwareFonts

/**
 * Resolved heading/body typefaces for an active event edition. Either component may be `null` (fall back to default).
 */
data class EventFonts(val heading: FontFamily? = null, val body: FontFamily? = null)

/**
 * The ambient event branding to apply **app-wide** — a subtle [accent] wash, the event [palette], and/or the event
 * [fonts]. Populated at the composition root only when a device is on event firmware and the user hasn't opted out via
 * [LocalEventThemeToggle]; `null` everywhere else. [AppTheme] reads [fonts] to swap [AppTypography]; the app bar reads
 * [accent] for its wash and [palette] for its brand rule. The event info sheet and branding icon are driven separately
 * by [LocalEventBranding][org.meshtastic.core.ui.util.LocalEventBranding] so they stay available even when opted out.
 *
 * @param accent the edition's primary — calm enough to sit behind title text as a low-alpha wash.
 * @param highlight the edition's loud detail color, for small marks that need to pop rather than recede.
 * @param palette every brand color the edition publishes, in authored order; empty when it publishes none.
 */
data class EventTheme(
    val accent: Color? = null,
    val highlight: Color? = null,
    val palette: List<Color> = emptyList(),
    val fonts: EventFonts? = null,
)

/**
 * Resolves an edition's [EventFirmwareFonts] (Google Font *family names*, e.g. `Lato`) into loadable [FontFamily]s.
 *
 * The default binding returns `null` (no custom fonts). The **Google** flavor binds a downloadable-fonts
 * implementation; **F-Droid** keeps the null default (no Play font provider). Resolved from the app graph and applied
 * at the app theme via [LocalEventTheme].
 */
fun interface EventFontResolver {
    fun resolve(fonts: EventFirmwareFonts?): EventFonts?
}

/** The applied ambient event theme, or `null` for the default look. See [EventTheme]. */
@Suppress("CompositionLocalAllowlist")
val LocalEventTheme = compositionLocalOf<EventTheme?> { null }

/**
 * Sheet-level opt-out for the ambient event theme (accent wash + fonts). Shown whenever the event info sheet is open
 * (which only happens for an active event, and every event carries an accent), so no availability gating is needed.
 */
data class EventThemeToggle(val enabled: Boolean = true, val onChange: (Boolean) -> Unit = {})

@Suppress("CompositionLocalAllowlist")
val LocalEventThemeToggle = compositionLocalOf { EventThemeToggle() }

private fun TextStyle.family(family: FontFamily?): TextStyle = if (family != null) copy(fontFamily = family) else this

/**
 * Applies [fonts] across the full M3 typescale: [EventFonts.heading] to display/headline/title styles,
 * [EventFonts.body] to body/label styles. A `null` component leaves those styles unchanged.
 */
fun Typography.withEventFonts(fonts: EventFonts): Typography {
    val h = fonts.heading
    val b = fonts.body
    return copy(
        displayLarge = displayLarge.family(h),
        displayMedium = displayMedium.family(h),
        displaySmall = displaySmall.family(h),
        headlineLarge = headlineLarge.family(h),
        headlineMedium = headlineMedium.family(h),
        headlineSmall = headlineSmall.family(h),
        titleLarge = titleLarge.family(h),
        titleMedium = titleMedium.family(h),
        titleSmall = titleSmall.family(h),
        bodyLarge = bodyLarge.family(b),
        bodyMedium = bodyMedium.family(b),
        bodySmall = bodySmall.family(b),
        labelLarge = labelLarge.family(b),
        labelMedium = labelMedium.family(b),
        labelSmall = labelSmall.family(b),
        displayLargeEmphasized = displayLargeEmphasized.family(h),
        displayMediumEmphasized = displayMediumEmphasized.family(h),
        displaySmallEmphasized = displaySmallEmphasized.family(h),
        headlineLargeEmphasized = headlineLargeEmphasized.family(h),
        headlineMediumEmphasized = headlineMediumEmphasized.family(h),
        headlineSmallEmphasized = headlineSmallEmphasized.family(h),
        titleLargeEmphasized = titleLargeEmphasized.family(h),
        titleMediumEmphasized = titleMediumEmphasized.family(h),
        titleSmallEmphasized = titleSmallEmphasized.family(h),
        bodyLargeEmphasized = bodyLargeEmphasized.family(b),
        bodyMediumEmphasized = bodyMediumEmphasized.family(b),
        bodySmallEmphasized = bodySmallEmphasized.family(b),
        labelLargeEmphasized = labelLargeEmphasized.family(b),
        labelMediumEmphasized = labelMediumEmphasized.family(b),
        labelSmallEmphasized = labelSmallEmphasized.family(b),
    )
}
