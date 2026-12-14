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
package org.meshtastic.feature.widget

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.air_utilization
import org.meshtastic.core.resources.channel_utilization
import org.meshtastic.core.resources.local_stats_updated_at
import org.meshtastic.core.resources.updated
import org.meshtastic.core.ui.util.label
import org.meshtastic.sdk.ConnectionState

/** Between the two stacked bars at narrow widths, counted in the line budget. */
internal val BAR_SPACING = 2.dp

internal data class ChipSpec(val shortName: String, val colors: Pair<Int, Int>)

/**
 * The node chip and battery every Local Stats layout leads with; [nodes] is set where the layout shows nodes online.
 */
internal data class StatsIdentity(
    val chip: ChipSpec?,
    val battery: WidgetText?,
    val batteryIsWord: Boolean,
    val batteryDescription: WidgetText?,
    val nodes: String?,
)

internal data class BarSpec(val label: StringResource, val value: String, val progress: Float)

internal data class HeaderSpec(val compact: Boolean, val refresh: Boolean)

internal sealed interface StatsBody {
    /** [label] is null when connected with nothing to say. */
    data class Status(val label: StringResource?, val connecting: Boolean, val oneRow: Boolean) : StatsBody

    data class Row(val identity: StatsIdentity, val wide: Boolean, val channelUtilization: BarSpec) : StatsBody

    data class Square(val identity: StatsIdentity, val wide: Boolean, val bars: List<BarSpec>) : StatsBody

    data class Tall(
        val identity: StatsIdentity,
        val wide: Boolean,
        val columns: Int,
        val lines: Int,
        val headerHeight: Dp,
        val bars: List<BarSpec>,
        val readings: List<ReadingSpec>,
        val footnote: WidgetText?,
    ) : StatsBody
}

/** What the Local Stats widget draws at [size] in [cell]: the header above the body, if any, and the body. */
internal data class LocalStatsPlan(val header: HeaderSpec?, val body: StatsBody)

internal fun localStatsPlan(
    state: LocalStatsWidgetUiState,
    size: DpSize,
    cell: DpSize,
    fontScale: Float,
): LocalStatsPlan {
    val oneRow = WidgetSizes.isOneRow(size)
    val compact = WidgetSizes.isCompact(size)
    val wide = WidgetSizes.isWide(size)
    val refresh = wide && !compact
    val header = if (oneRow) null else HeaderSpec(compact = compact, refresh = refresh)
    val body =
        when {
            !state.showContent ->
                StatsBody.Status(
                    label = state.connectionState.takeIf { it != ConnectionState.Connected }?.label,
                    connecting = state.isConnecting,
                    oneRow = oneRow,
                )

            oneRow -> StatsBody.Row(identity(state, withNodes = wide), wide, channelBar(state))

            compact ->
                StatsBody.Square(
                    identity(state, withNodes = wide),
                    wide,
                    if (wide) listOf(channelBar(state), airBar(state)) else listOf(channelBar(state)),
                )

            else -> {
                val extra = WidgetSizes.isExtraTall(size)
                val headerHeight = if (refresh) WidgetSizes.Heights.actionHeader else WidgetSizes.Heights.header
                tall(state, wide, extra, headerHeight, cell, fontScale)
            }
        }
    return LocalStatsPlan(header, body)
}

private fun tall(
    state: LocalStatsWidgetUiState,
    wide: Boolean,
    extra: Boolean,
    headerHeight: Dp,
    cell: DpSize,
    fontScale: Float,
): StatsBody.Tall {
    val heights = WidgetSizes.Heights
    // Under the header, the identity row and the bars, plus over the footnote.
    val gaps = heights.gap + heights.gap + heights.gap + (if (extra) heights.gap else 0.dp)
    val columns = WidgetSizes.Fit.columnsFor(cell, fontScale)
    val lines =
        WidgetSizes.Fit.linesFor(
            cell = cell,
            fontScale = fontScale,
            fixed = headerHeight + gaps + heights.bottom + (if (wide) 0.dp else BAR_SPACING),
            text = heights.identity + heights.bar * (if (wide) 1 else 2) + (if (extra) heights.footnote else 0.dp),
        )
    return StatsBody.Tall(
        identity = identity(state, withNodes = wide),
        wide = wide,
        columns = columns,
        lines = lines,
        headerHeight = headerHeight,
        bars = listOf(channelBar(state), airBar(state)),
        readings = readings(state, nodesInGrid = !wide).take(lines * columns),
        footnote = if (extra) updatedText(state) else null,
    )
}

private fun identity(state: LocalStatsWidgetUiState, withNodes: Boolean): StatsIdentity {
    val battery = batteryValue(if (state.hasBattery) state.batteryLevel else null)
    return StatsIdentity(
        chip = state.nodeShortName?.let { name -> state.nodeColors?.let { ChipSpec(name, it) } },
        battery = battery,
        batteryIsWord = state.batteryLevel > MAX_BATTERY_PERCENT,
        batteryDescription = battery?.let { batteryDescription(it) },
        nodes = if (withNodes) nodesValue(state) else null,
    )
}

private fun channelBar(state: LocalStatsWidgetUiState) = BarSpec(
    Res.string.channel_utilization,
    MetricFormatter.percent(state.channelUtilization),
    state.channelUtilizationProgress,
)

private fun airBar(state: LocalStatsWidgetUiState) =
    BarSpec(Res.string.air_utilization, MetricFormatter.percent(state.airUtilization), state.airUtilizationProgress)

private fun updatedText(state: LocalStatsWidgetUiState): WidgetText = WidgetText.Joined(
    listOf(
        Res.string.updated.asText(),
        Res.string.local_stats_updated_at.asText(WidgetText.ShortDate(state.updateTimeMillis)),
    ),
    " ",
)
