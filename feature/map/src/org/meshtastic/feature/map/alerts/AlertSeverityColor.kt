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
package org.meshtastic.feature.map.alerts

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import org.meshtastic.core.model.alert.AlertSeverity
import org.meshtastic.core.ui.icon.Dangerous
import org.meshtastic.core.ui.icon.ErrorOutline
import org.meshtastic.core.ui.icon.HelpOutline
import org.meshtastic.core.ui.icon.Info
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.core.ui.theme.ErrorPalette
import org.meshtastic.core.ui.theme.GraphColors
import org.meshtastic.core.ui.theme.NeutralPalette

/** A cue for the severity only: the word and [severityIcon] carry the meaning too. */
fun alertSeverityColor(severity: AlertSeverity): Color = when (severity) {
    AlertSeverity.Extreme -> ErrorPalette.E500
    AlertSeverity.Severe -> GraphColors.Orange
    AlertSeverity.Moderate -> GraphColors.Amber
    AlertSeverity.Minor -> GraphColors.Blue
    AlertSeverity.Unknown -> NeutralPalette.N500
}

@Composable
internal fun severityIcon(severity: AlertSeverity): ImageVector = when (severity) {
    AlertSeverity.Extreme -> MeshtasticIcons.Dangerous
    AlertSeverity.Severe -> MeshtasticIcons.Warning
    AlertSeverity.Moderate -> MeshtasticIcons.ErrorOutline
    AlertSeverity.Minor -> MeshtasticIcons.Info
    AlertSeverity.Unknown -> MeshtasticIcons.HelpOutline
}
