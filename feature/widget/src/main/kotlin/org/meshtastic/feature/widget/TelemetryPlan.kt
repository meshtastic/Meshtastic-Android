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

import androidx.compose.ui.unit.DpSize
import org.meshtastic.core.model.widget.TelemetryReading
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.widget_telemetry_stale
import org.meshtastic.core.resources.widget_telemetry_updated

/** Readings on one page of the grid. */
internal const val TELEMETRY_PAGE_SIZE = 4

internal fun telemetryPageCount(readings: Int): Int =
    maxOf(1, (readings + TELEMETRY_PAGE_SIZE - 1) / TELEMETRY_PAGE_SIZE)

internal enum class TelemetryLayout {
    ONE,
    ROW,
    GRID,
}

/** Which of the three layouts a breakpoint gets, by the thresholds in [WidgetSizes.telemetrySizeMode]. */
internal fun telemetryLayout(size: DpSize): TelemetryLayout = when {
    size.width < WidgetSizes.TELEMETRY_ROW.width -> TelemetryLayout.ONE
    size.height < WidgetSizes.TELEMETRY_GRID.height -> TelemetryLayout.ROW
    else -> TelemetryLayout.GRID
}

/**
 * The stored page wrapped to the pages there are now, so hiding readings never leaves the widget past its last page.
 */
internal fun wrappedPage(storedPage: Int, readings: Int): Int = Math.floorMod(storedPage, telemetryPageCount(readings))

internal data class PageButtonSpec(val page: Int, val pageCount: Int)

/** [age] is null when no reading is dated; the footer itself is null when it would draw nothing. */
internal data class FooterSpec(
    val age: WidgetText?,
    val stale: Boolean,
    val pageButton: PageButtonSpec?,
    val showChip: Boolean,
    val showMark: Boolean,
)

internal sealed interface TelemetryBody {
    data class Empty(val oneRow: Boolean) : TelemetryBody

    data class One(val tile: TelemetryTile, val compact: Boolean) : TelemetryBody

    data class Row(val tiles: List<TelemetryTile>, val compact: Boolean) : TelemetryBody

    /**
     * [tiles] is the page's four cells, null where a short last page leaves one empty. [shortTiles]: a grid under two
     * full rows trims the tiles' padding so each still fits its label and value.
     */
    data class Grid(val tiles: List<TelemetryTile?>, val shortTiles: Boolean) : TelemetryBody
}

internal data class TelemetryPlan(
    val layout: TelemetryLayout,
    val chip: ChipSpec,
    val chipOnTop: Boolean,
    val body: TelemetryBody,
    val footer: FooterSpec?,
)

/** Under the widget: the brand header (not found only), and either the unknown-node status or the readings plan. */
internal data class TelemetryScreen(val click: WidgetClick, val header: HeaderSpec?, val showing: TelemetryPlan?)

internal fun telemetryScreen(
    state: TelemetryWidgetState,
    storedPage: Int,
    appWidgetId: Int,
    size: DpSize,
): TelemetryScreen = when (state) {
    TelemetryWidgetState.NodeNotFound ->
        TelemetryScreen(
            click = WidgetClick.ChooseTelemetryNode(appWidgetId),
            header =
            if (WidgetSizes.isOneRow(size)) {
                null
            } else {
                HeaderSpec(compact = WidgetSizes.isCompact(size), refresh = false)
            },
            showing = null,
        )

    is TelemetryWidgetState.Showing ->
        TelemetryScreen(
            click = WidgetClick.OpenDeepLink("nodes/${state.nodeNum}/${metricsScreen(state)}"),
            header = null,
            showing = telemetryPlan(state, storedPage, size),
        )
}

internal fun telemetryPlan(state: TelemetryWidgetState.Showing, storedPage: Int, size: DpSize): TelemetryPlan {
    val oneRow = WidgetSizes.isOneRow(size)
    val layout = telemetryLayout(size)
    val tiles = state.readings.map { telemetryTile(it, state) }
    // Four from four cells wide; below that, four tiles in a row show only their icons.
    val rowTiles = if (size.width >= WidgetSizes.TELEMETRY_WIDE_ROW.width) TELEMETRY_PAGE_SIZE else 2
    // The mark ends whichever row carries the chip: the top row, or else the footer.
    val chipOnTop = layout == TelemetryLayout.GRID || (layout == TelemetryLayout.ONE && !oneRow)
    val page = wrappedPage(storedPage, tiles.size)
    val body =
        when {
            tiles.isEmpty() -> TelemetryBody.Empty(oneRow)

            layout == TelemetryLayout.ONE -> TelemetryBody.One(tiles.first(), compact = oneRow)

            layout == TelemetryLayout.ROW -> TelemetryBody.Row(tiles.take(rowTiles), compact = oneRow)

            else ->
                TelemetryBody.Grid(
                    tiles.drop(page * TELEMETRY_PAGE_SIZE).take(TELEMETRY_PAGE_SIZE).let { onPage ->
                        List(TELEMETRY_PAGE_SIZE) { onPage.getOrNull(it) }
                    },
                    shortTiles = WidgetSizes.isCompact(size),
                )
        }
    val pageCount = if (layout == TelemetryLayout.GRID) telemetryPageCount(tiles.size) else 1
    val short = layout == TelemetryLayout.ONE
    val updatedAt = state.updatedAt
    val age =
        when {
            state.isStale -> Res.string.widget_telemetry_stale.asText()

            // One tile wide leaves no room for the prefix.
            updatedAt != null && short -> WidgetText.Ago(updatedAt)

            updatedAt != null -> Res.string.widget_telemetry_updated.asText(WidgetText.Ago(updatedAt))

            else -> null
        }
    val showChip = layout == TelemetryLayout.ROW && !oneRow
    // An empty one-row body is StatusBody, which already leads with the mark.
    val showMark = !chipOnTop && !(oneRow && tiles.isEmpty())
    val footer =
        if (age == null && pageCount <= 1 && !showChip && !showMark) {
            null
        } else {
            FooterSpec(
                age = age,
                stale = state.isStale,
                pageButton = if (pageCount > 1) PageButtonSpec(page, pageCount) else null,
                showChip = showChip,
                showMark = showMark,
            )
        }
    return TelemetryPlan(layout, ChipSpec(state.shortName, state.colors), chipOnTop, body, footer)
}

/** The metrics screen a tap opens: environment (which carries air quality), or power when only power readings show. */
internal fun metricsScreen(state: TelemetryWidgetState.Showing): String {
    val onlyPower =
        state.readings.isNotEmpty() &&
            state.readings.all { it is TelemetryReading.PowerVoltage || it is TelemetryReading.PowerCurrent }
    return if (onlyPower) "power" else "environment"
}
