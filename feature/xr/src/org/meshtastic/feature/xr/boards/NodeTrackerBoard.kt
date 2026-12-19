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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.battery
import org.meshtastic.core.resources.distance
import org.meshtastic.core.resources.hops_away
import org.meshtastic.core.resources.node_sort_last_heard
import org.meshtastic.core.resources.powered
import org.meshtastic.core.resources.rssi
import org.meshtastic.core.resources.snr
import org.meshtastic.core.resources.traceroute_direct
import org.meshtastic.core.resources.widget_node_tracker_title
import org.meshtastic.core.resources.xr_board_tracker_empty
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.PinDrop
import org.meshtastic.core.ui.util.formatAgo

/** Firmware reports 101 for a node on external power. */
private const val MAX_BATTERY_PERCENT = 100

/** The Node Tracker wall board: the Node Tracker widget's readings for one node, dimmed once they are stale. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NodeTrackerBoard(state: NodeTrackerWidgetState, isConnected: Boolean, modifier: Modifier = Modifier) {
    val tracking = state as? NodeTrackerWidgetState.Tracking
    BoardFrame(
        icon = MeshtasticIcons.PinDrop,
        title = tracking?.longName ?: stringResource(Res.string.widget_node_tracker_title),
        modifier = modifier,
        subtitle = tracking?.shortName,
    ) {
        if (tracking == null) {
            BoardEmpty(
                isConnected = isConnected,
                icon = MeshtasticIcons.PinDrop,
                title = stringResource(Res.string.xr_board_tracker_empty),
            )
        } else {
            val color = with(MaterialTheme.colorScheme) { if (tracking.isStale) onSurfaceVariant else onSurface }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(48.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                trackerReadings(tracking).forEach { (label, value) -> BoardStat(label, value, valueColor = color) }
            }
        }
    }
}

/** The widget's readings in its order, with the battery the widget draws in its header last. */
@Composable
private fun trackerReadings(state: NodeTrackerWidgetState.Tracking): List<Pair<String, String>> = buildList {
    add(stringResource(Res.string.node_sort_last_heard) to formatAgo(state.lastHeard))
    state.hopsAway?.let {
        add(
            stringResource(Res.string.hops_away) to
                if (it == 0) {
                    stringResource(Res.string.traceroute_direct)
                } else {
                    "$it"
                },
        )
    }
    state.distance?.let { add(stringResource(Res.string.distance) to it.meters.toDistanceString(it.units)) }
    state.snr?.let { add(stringResource(Res.string.snr) to MetricFormatter.snr(it)) }
    state.rssi?.let { add(stringResource(Res.string.rssi) to MetricFormatter.rssi(it)) }
    state.batteryLevel?.let {
        val value = if (it > MAX_BATTERY_PERCENT) stringResource(Res.string.powered) else MetricFormatter.percent(it)
        add(stringResource(Res.string.battery) to value)
    }
}
