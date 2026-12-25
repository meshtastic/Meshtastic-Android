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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.event_use_event_theme
import org.meshtastic.core.ui.icon.CalendarMonth
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.LinkIcon
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Place
import org.meshtastic.core.ui.theme.LocalEventThemeToggle
import org.meshtastic.core.ui.theme.pickLegible
import org.meshtastic.core.ui.util.EventBrandingIcon
import org.meshtastic.core.ui.util.accentColorOrNull
import org.meshtastic.core.ui.util.brandHighlightOrNull
import org.meshtastic.core.ui.util.brandPalette
import org.meshtastic.core.ui.util.safeLinks

/**
 * Bottom sheet shown when the user taps the event card on the Connections screen. Surfaces the event metadata the
 * bundled `event_firmware.json` carries — welcome message, location, dates, and links — themed with the edition's
 * accent color.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventInfoSheet(edition: EventFirmwareEdition, onDismiss: () -> Unit) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    val uriHandler = LocalUriHandler.current
    val accent = edition.accentColorOrNull()
    val palette = edition.brandPalette()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            EventHeader(edition, accent, palette)
            EventDetails(edition = edition, palette = palette, onOpenUri = uriHandler::openUri)
        }
    }
}

/** Welcome message, theme tagline, venue/dates, links, and the ambient-theme opt-out. */
@Composable
private fun EventDetails(edition: EventFirmwareEdition, palette: List<Color>, onOpenUri: (String) -> Unit) {
    Column(
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (edition.welcomeMessage.isNotBlank()) {
            Text(text = edition.welcomeMessage, style = MaterialTheme.typography.bodyLarge)
        }

        edition.theme
            ?.tagline
            ?.takeIf { it.isNotBlank() }
            ?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

        // Brand colors are authored for the event's own materials, not for our light *and* dark surfaces — pick the
        // loudest one that still reads here, preferring the highlight, then the rest of the palette.
        val surface = MaterialTheme.colorScheme.surface
        val fallbackTint = MaterialTheme.colorScheme.onSurfaceVariant
        val iconTint =
            remember(edition, surface, fallbackTint) {
                pickLegible(
                    candidates = listOfNotNull(edition.brandHighlightOrNull()) + palette,
                    background = surface,
                    fallback = fallbackTint,
                )
            }
        edition.location?.takeIf { it.isNotBlank() }?.let { InfoRow(MeshtasticIcons.Place, it, iconTint) }
        dateRange(edition)?.let { InfoRow(MeshtasticIcons.CalendarMonth, it, iconTint) }

        // safeLinks() drops anything that isn't an https URL — the manifest is remote, and these go to the URI handler.
        val links = edition.safeLinks()
        if (links.isNotEmpty()) {
            HorizontalDivider()
            links.forEach { link ->
                LinkRow(label = link.label.ifBlank { link.url }, tint = iconTint) { onOpenUri(link.url) }
            }
        }

        HorizontalDivider()
        EventThemeToggleRow()
    }
}

/**
 * Opt-out for the ambient event theme (accent wash, brand rule, and app-wide fonts). Always shown — the sheet only
 * opens for an active event, so there's always a theme to govern.
 */
@Composable
private fun EventThemeToggleRow() {
    val themeToggle = LocalEventThemeToggle.current
    Row(
        modifier =
        Modifier.fillMaxWidth()
            .toggleable(value = themeToggle.enabled, onValueChange = themeToggle.onChange, role = Role.Switch)
            .minimumInteractiveComponentSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(Res.string.event_use_event_theme),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        // Row owns the toggle; null keeps the Switch visual-only (no double-fire).
        Switch(checked = themeToggle.enabled, onCheckedChange = null)
    }
}

/**
 * Accent-colored header band with the event icon, display name, and theme name ("Agency" for DEF CON 34), closed by a
 * gradient edge of the edition's full [palette]. The band is foil held to the luminance the title needs; the palette at
 * full strength gets its own strip rather than running under the text.
 */
@Composable
private fun EventHeader(edition: EventFirmwareEdition, accent: Color?, palette: List<Color>) {
    val background = accent ?: MaterialTheme.colorScheme.surfaceVariant
    val foreground = accent?.contentColorFor() ?: MaterialTheme.colorScheme.onSurfaceVariant
    // The foil's contrast limits assume black or white text, which only an accent guarantees.
    val band =
        if (accent != null) {
            Modifier.eventFoil(accent, palette, legibleUnder = foreground)
        } else {
            Modifier.background(background)
        }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().then(band).padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EventBrandingIcon(
                edition = edition,
                modifier = Modifier.size(48.dp).clip(CircleShape),
                contentDescription = null,
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = edition.displayName,
                    style = MaterialTheme.typography.headlineSmall,
                    color = foreground,
                    modifier = Modifier.semantics { heading() },
                )
                edition.theme
                    ?.name
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelLarge,
                            color = foreground.copy(alpha = THEME_NAME_ALPHA),
                        )
                    }
            }
        }
        EventPaletteStrip(palette = palette, height = PALETTE_STRIP_HEIGHT)
    }
}

@Composable
private fun InfoRow(icon: ImageVector, text: String, tint: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = tint)
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LinkRow(label: String, tint: Color, onClick: () -> Unit) {
    Row(
        modifier =
        Modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .minimumInteractiveComponentSize()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MeshtasticIcons.LinkIcon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = tint,
        )
        Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Icon(
            imageVector = MeshtasticIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Dates as displayed: a `start – end` range, a single date, or `null` when neither is set. Raw ISO (no l10n parse). */
private fun dateRange(edition: EventFirmwareEdition): String? {
    val start = edition.eventStart
    val end = edition.eventEnd
    return when {
        start != null && end != null && start != end -> "$start – $end"
        start != null -> start
        else -> end
    }
}

/** Black or white, whichever reads against this background color. */
private fun Color.contentColorFor(): Color = if (luminance() > LUMINANCE_MIDPOINT) Color.Black else Color.White

private const val LUMINANCE_MIDPOINT = 0.5f

/** The theme name is a subtitle to the event name — dimmed, but still well clear of the AA text threshold. */
private const val THEME_NAME_ALPHA = 0.8f

/** Height of the brand palette strip closing the header band. */
private val PALETTE_STRIP_HEIGHT = 6.dp
