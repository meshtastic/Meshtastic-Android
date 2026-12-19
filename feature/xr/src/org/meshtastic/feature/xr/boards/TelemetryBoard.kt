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
package org.meshtastic.feature.xr.boards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.widget_telemetry_no_readings
import org.meshtastic.core.resources.widget_telemetry_stale
import org.meshtastic.core.resources.widget_telemetry_title
import org.meshtastic.core.resources.widget_telemetry_updated
import org.meshtastic.core.resources.xr_board_telemetry_empty
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Temperature
import org.meshtastic.core.ui.telemetry.TELEMETRY_MISSING_VALUE
import org.meshtastic.core.ui.telemetry.resolve
import org.meshtastic.core.ui.telemetry.telemetryReadingText
import org.meshtastic.core.ui.util.formatAgo

/** The Telemetry wall board: every reading the Telemetry widget shows for one node, dimmed once they are stale. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TelemetryBoard(state: TelemetryWidgetState, isConnected: Boolean, modifier: Modifier = Modifier) {
    val showing = state as? TelemetryWidgetState.Showing
    BoardFrame(
        icon = MeshtasticIcons.Temperature,
        title = stringResource(Res.string.widget_telemetry_title),
        modifier = modifier,
        subtitle = showing?.let { listOfNotNull(it.shortName, freshness(it)).joinToString(" · ") },
    ) {
        when {
            showing == null ->
                BoardEmpty(
                    isConnected = isConnected,
                    icon = MeshtasticIcons.Temperature,
                    title = stringResource(Res.string.xr_board_telemetry_empty),
                )

            showing.readings.isEmpty() ->
                BoardEmpty(
                    isConnected = true,
                    icon = MeshtasticIcons.Temperature,
                    title = stringResource(Res.string.widget_telemetry_no_readings),
                )

            else -> {
                val color = with(MaterialTheme.colorScheme) { if (showing.isStale) onSurfaceVariant else onSurface }
                FlowRow(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(48.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    showing.readings.forEach { reading ->
                        val text = telemetryReadingText(reading, showing)
                        Column {
                            BoardStat(
                                label = text.label.resolve(),
                                value = text.value?.resolve() ?: TELEMETRY_MISSING_VALUE,
                                valueColor = color,
                            )
                            text.detail?.let {
                                Text(
                                    it.resolve(),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** How old the readings are, as the widget words it. */
@Composable
private fun freshness(state: TelemetryWidgetState.Showing): String? = when {
    state.isStale -> stringResource(Res.string.widget_telemetry_stale)
    else -> state.updatedAt?.let { stringResource(Res.string.widget_telemetry_updated, formatAgo(it)) }
}
