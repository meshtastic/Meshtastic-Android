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
package org.meshtastic.core.ui.board

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.mqtt
import org.meshtastic.core.resources.trace_route
import org.meshtastic.core.resources.traceroute_forward_hops
import org.meshtastic.core.resources.traceroute_observed
import org.meshtastic.core.resources.traceroute_outgoing_route
import org.meshtastic.core.resources.traceroute_return_hops
import org.meshtastic.core.resources.traceroute_return_route
import org.meshtastic.core.resources.traceroute_round_trip
import org.meshtastic.core.resources.traceroute_unknown_hop
import org.meshtastic.core.resources.xr_board_no_return_route
import org.meshtastic.core.resources.xr_board_no_routes_hint
import org.meshtastic.core.resources.xr_board_no_routes_title
import org.meshtastic.core.resources.xr_board_seconds
import org.meshtastic.core.resources.xr_board_signal_unknown
import org.meshtastic.core.resources.xr_link_title
import org.meshtastic.core.ui.component.determineSignalQuality
import org.meshtastic.core.ui.component.textColor
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Route
import org.meshtastic.core.ui.util.LocalSnrLimit

private const val MILLIS_PER_SECOND = 1000f

/**
 * The Trace Route wall board: the newest route's hop counts, round trip and both hop chains with each hop's SNR; each
 * hop row is at least [hopMinHeight] tall.
 */
@Composable
fun TraceRouteBoard(
    state: TraceRouteBoardState,
    isConnected: Boolean,
    modifier: Modifier = Modifier,
    hopMinHeight: Dp = 48.dp,
    onNodeClick: ((nodeNum: Int) -> Unit)? = null,
) {
    val showing = state as? TraceRouteBoardState.Showing
    val ends = showing?.let { stopName(it.forward.first()) to stopName(it.forward.last()) }
    BoardFrame(
        icon = MeshtasticIcons.Route,
        title = stringResource(Res.string.trace_route),
        modifier = modifier,
        subtitle = ends?.let { stringResource(Res.string.xr_link_title, it.first, it.second) },
    ) {
        if (showing == null) {
            BoardEmpty(
                isConnected = isConnected,
                icon = MeshtasticIcons.Route,
                title = stringResource(Res.string.xr_board_no_routes_title),
                hint = stringResource(Res.string.xr_board_no_routes_hint),
            )
        } else {
            TraceRouteContent(showing, hopMinHeight, onNodeClick)
        }
    }
}

@Composable
private fun TraceRouteContent(state: TraceRouteBoardState.Showing, hopMinHeight: Dp, onNodeClick: ((Int) -> Unit)?) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(
            listOfNotNull(
                DateFormatter.formatDateTimeShort(state.receivedMillis),
                stringResource(Res.string.traceroute_observed).takeIf { state.isObserved },
            )
                .joinToString(" · "),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            BoardStat(stringResource(Res.string.traceroute_forward_hops), state.hopsTowards.toString())
            state.hopsBack?.let { BoardStat(stringResource(Res.string.traceroute_return_hops), it.toString()) }
            state.roundTripMillis?.let {
                val seconds = NumberFormatter.format(it / MILLIS_PER_SECOND, 1)
                BoardStat(
                    stringResource(Res.string.traceroute_round_trip),
                    stringResource(Res.string.xr_board_seconds, seconds),
                )
            }
        }
        HopChain(stringResource(Res.string.traceroute_outgoing_route), state.forward, hopMinHeight, onNodeClick)
        if (state.back != null) {
            HopChain(stringResource(Res.string.traceroute_return_route), state.back, hopMinHeight, onNodeClick)
        } else {
            Text(
                stringResource(Res.string.xr_board_no_return_route),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HopChain(title: String, stops: List<TraceRouteStop>, hopMinHeight: Dp, onNodeClick: ((Int) -> Unit)?) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        stops.forEachIndexed { index, stop ->
            if (index > 0) HopSignal(stop.snr)
            val click = onNodeClick?.takeIf { stop.name != null }
            Row(
                Modifier.fillMaxWidth()
                    .then(if (click != null) Modifier.clickable { click(stop.nodeNum) } else Modifier)
                    .heightIn(min = hopMinHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stopName(stop),
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (stop.viaMqtt) {
                    Text(
                        stringResource(Res.string.mqtt),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The link into a stop: its SNR in the color of its quality for the radio's preset, or that it is unknown. */
@Composable
private fun HopSignal(snr: Float?) {
    val quality = snr?.let { determineSignalQuality(it, LocalSnrLimit.current) }
    Text(
        if (snr != null) MetricFormatter.snr(snr) else stringResource(Res.string.xr_board_signal_unknown),
        Modifier.padding(start = 24.dp),
        style = MaterialTheme.typography.titleLarge,
        color = quality?.textColor ?: MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun stopName(stop: TraceRouteStop): String = stop.name ?: stringResource(Res.string.traceroute_unknown_hop)
