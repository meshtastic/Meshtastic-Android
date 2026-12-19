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
import androidx.compose.ui.unit.dp
import org.meshtastic.core.model.widget.NodeTrackerWidgetState

internal sealed interface TrackerBody {
    data object NotFound : TrackerBody

    /** The node's identity and the layout for the tier; [stale] marks the whole body. */
    data class Tracking(
        val chip: ChipSpec,
        val longName: String,
        val battery: WidgetText?,
        val batteryIsWord: Boolean,
        val batteryDescription: WidgetText?,
        val stale: Boolean,
        val layout: TrackerLayout,
    ) : TrackerBody
}

internal sealed interface TrackerLayout {
    data class Row(val hops: WidgetText?, val lastHeard: WidgetText, val lastHeardLabel: Boolean) : TrackerLayout

    data class Square(val hops: WidgetText?, val lastHeard: WidgetText) : TrackerLayout

    data class Tall(val columns: Int, val lines: Int, val longNameMaxLines: Int, val readings: List<ReadingSpec>) :
        TrackerLayout
}

internal data class TrackerPlan(val header: HeaderSpec?, val click: WidgetClick, val body: TrackerBody)

internal fun trackerPlan(
    state: NodeTrackerWidgetState,
    appWidgetId: Int,
    size: DpSize,
    cell: DpSize,
    fontScale: Float,
): TrackerPlan {
    val oneRow = WidgetSizes.isOneRow(size)
    val header = if (oneRow) null else HeaderSpec(compact = WidgetSizes.isCompact(size), refresh = false)
    return when (state) {
        NodeTrackerWidgetState.NodeNotFound ->
            TrackerPlan(
                header,
                WidgetClick.ChooseTrackedNode(appWidgetId),
                TrackerBody.NotFound,
            )

        is NodeTrackerWidgetState.Tracking ->
            TrackerPlan(
                header,
                WidgetClick.OpenDeepLink("nodes/${state.nodeNum}"),
                trackingBody(state, size, cell, fontScale),
            )
    }
}

private fun trackingBody(
    state: NodeTrackerWidgetState.Tracking,
    size: DpSize,
    cell: DpSize,
    fontScale: Float,
): TrackerBody.Tracking {
    val wide = WidgetSizes.isWide(size)
    val battery = batteryValue(state.batteryLevel)
    val layout =
        when {
            WidgetSizes.isOneRow(size) ->
                TrackerLayout.Row(hopsValue(state).takeIf { wide }, lastHeardValue(state), lastHeardLabel = wide)

            WidgetSizes.isUnderShortTwoRows(size) -> square(state, wide)

            // A font too large for any reading line keeps the square, which still shows last heard.
            else -> tall(state, cell, fontScale).takeIf { it.lines > 0 } ?: square(state, wide)
        }
    return TrackerBody.Tracking(
        chip = ChipSpec(state.shortName, state.colors),
        longName = state.longName,
        battery = battery,
        batteryIsWord = (state.batteryLevel ?: 0) > MAX_BATTERY_PERCENT,
        batteryDescription = battery?.let { batteryDescription(it) },
        stale = state.isStale,
        layout = layout,
    )
}

private fun square(state: NodeTrackerWidgetState.Tracking, wide: Boolean) =
    TrackerLayout.Square(hopsValue(state).takeIf { wide }, lastHeardValue(state))

private fun tall(state: NodeTrackerWidgetState.Tracking, cell: DpSize, fontScale: Float): TrackerLayout.Tall {
    val heights = WidgetSizes.Heights
    val columns = WidgetSizes.Fit.columnsFor(cell, fontScale)
    val lines =
        WidgetSizes.Fit.linesFor(
            cell = cell,
            fontScale = fontScale,
            fixed = heights.header + heights.gap * 2 + 2.dp + heights.bottom,
            text = heights.identity + heights.name,
        )
    val readings = readings(state).take(lines * columns)
    val linesUsed = if (readings.size <= lines) readings.size else (readings.size + columns - 1) / columns
    return TrackerLayout.Tall(columns, lines, if (linesUsed < lines) 2 else 1, readings)
}
