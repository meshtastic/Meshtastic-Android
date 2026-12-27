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

import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import kotlin.time.Duration.Companion.minutes

private const val GAP_MEDIAN_MULTIPLIER = 3
private val MIN_GAP_SECONDS = 5.minutes.inWholeSeconds

/**
 * Splits [items] into runs that a chart should draw as separate lines, cutting wherever consecutive readings are more
 * than the gap threshold apart. [items] must be sorted ascending by [timeSeconds].
 *
 * The threshold is [GAP_MEDIAN_MULTIPLIER] times the median spacing, never below [MIN_GAP_SECONDS], so it follows the
 * node's own reporting interval.
 */
internal fun <T> splitAtGaps(items: List<T>, timeSeconds: (T) -> Int): List<List<T>> {
    if (items.size < 2) return listOf(items).filter { it.isNotEmpty() }
    val deltas = items.zipWithNext { a, b -> (timeSeconds(b) - timeSeconds(a)).toLong() }
    val sorted = deltas.sorted()
    val mid = sorted.size / 2
    val median = if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2 else sorted[mid]
    val threshold = maxOf(median * GAP_MEDIAN_MULTIPLIER, MIN_GAP_SECONDS)
    val runs = mutableListOf(mutableListOf(items.first()))
    items.zipWithNext().forEachIndexed { index, (_, next) ->
        if (deltas[index] > threshold) runs.add(mutableListOf(next)) else runs.last().add(next)
    }
    return runs
}

/**
 * The key of one run of a line cut at outages. [line] is its index in the layer; [isLone] marks a run of one reading.
 */
internal data class GapRun(val line: Int, val run: Int, val isLone: Boolean)

/**
 * Adds [items] as line number [line] of the layer, cut at outages and at readings whose [value] is null. Draw the layer
 * with [gapLineProvider].
 */
internal fun <T> LineCartesianLayerModel.BuilderScope.gapSeries(
    items: List<T>,
    timeSeconds: (T) -> Int,
    line: Int = 0,
    value: (T) -> Number?,
) {
    splitAtGaps(items.sortedBy(timeSeconds), timeSeconds)
        .flatMap { readings -> readings.map { timeSeconds(it) to value(it) }.splitAtMissing() }
        .forEachIndexed { run, points ->
            series(x = points.map { it.first }, y = points.map { it.second }, key = GapRun(line, run, points.size == 1))
        }
}

private fun List<Pair<Int, Number?>>.splitAtMissing(): List<List<Pair<Int, Number>>> {
    val runs = mutableListOf(mutableListOf<Pair<Int, Number>>())
    forEach { (time, value) ->
        if (value != null) runs.last().add(time to value) else runs.add(mutableListOf())
    }
    return runs.filter { it.isNotEmpty() }
}

/** Styles every run a [gapSeries] added with the line it belongs to. */
internal fun gapLineProvider(vararg lines: LineCartesianLayer.Line): LineCartesianLayer.LineProvider =
    GapLineProvider(lines.toList())

private data class GapLineProvider(val lines: List<LineCartesianLayer.Line>) : LineCartesianLayer.LineProvider {
    // The model updates after the layers do, so for a frame a layer can be asked about another layer's series.
    override fun getLine(seriesKey: Any, seriesIndex: Int, extraStore: ExtraStore): LineCartesianLayer.Line =
        lines.getOrNull((seriesKey as? GapRun)?.line ?: 0) ?: lines.first()
}

/** Draws [dot] on a reading with an outage on both sides, which no line reaches. */
internal data class LoneReadingPointProvider(val dot: LineCartesianLayer.Point) : LineCartesianLayer.PointProvider {
    override fun getPoint(entry: LineCartesianLayerModel.Entry, extraStore: ExtraStore): LineCartesianLayer.Point? =
        dot.takeIf {
            (entry.seriesKey as? GapRun)?.isLone == true
        }

    override fun getLargestPoint(extraStore: ExtraStore): LineCartesianLayer.Point = dot
}
