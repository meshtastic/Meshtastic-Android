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
package org.meshtastic.feature.node.metrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.chart_series_summary

/** What a screen reader says about one line of a chart, with each value formatted as the chart's marker shows it. */
data class ChartSeriesSummary(val label: String, val latest: String, val lowest: String, val highest: String)

/**
 * Summarizes [items], or returns null when there are none. Pass [key] when [value] or [format] depends on more than
 * [items], such as the user's units.
 */
@Composable
internal fun <T> rememberSeriesSummary(
    label: String,
    items: List<T>,
    timeSeconds: (T) -> Number,
    value: (T) -> Number,
    key: Any? = null,
    format: (Double) -> String,
): ChartSeriesSummary? = remember(label, items, key) {
    if (items.isEmpty()) {
        null
    } else {
        val values = items.map { value(it).toDouble() }
        ChartSeriesSummary(
            label = label,
            latest = format(value(items.maxBy { timeSeconds(it).toDouble() }).toDouble()),
            lowest = format(values.min()),
            highest = format(values.max()),
        )
    }
}

@Composable
internal fun chartDescription(series: List<ChartSeriesSummary>): String = series
    .map { stringResource(Res.string.chart_series_summary, it.label, it.latest, it.lowest, it.highest) }
    .joinToString("\n")
