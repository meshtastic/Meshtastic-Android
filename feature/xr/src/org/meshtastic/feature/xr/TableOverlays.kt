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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.Flow
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.xr.table.TableRay
import org.meshtastic.feature.xr.table.nextLinkPicks

/** A layer drawn over the table that brings its own control-panel chip and its own entities on the stage. */
internal fun interface TableOverlay {
    /** Called on each composition of the table, so the overlay can remember the state its chip and entities share. */
    @Composable fun parts(): TableOverlayParts

    /** As [parts], given what the table tells overlays that take [input]; null where the table has not wired it. */
    @Composable fun parts(input: TableInput?): TableOverlayParts = parts()
}

/** An overlay's [chip] on the control panel, and its [entities] given the stage and the ground built on it. */
internal class TableOverlayParts(
    val chip: @Composable () -> Unit,
    val entities: @Composable (stage: TableStage?, ground: Ground?) -> Unit,
)

/** The overlays the table draws, each a line here; the table's own layers predate this and are drawn directly. */
internal val tableOverlays: List<TableOverlay> =
    listOf(
        TableNodeCardOverlay,
        TableLinkOverlay,
        TableTraffic,
        TableDownloadOverlay,
        TableAnchorOverlay,
        TableRadarOverlay,
        TableCoverageOverlay,
        TablePhotorealOverlay,
        PassthroughQrOverlay,
        TableBearingMarkers,
        TableStation,
    )

/**
 * What the table tells overlays that take input: the [nodes] on it, its [zoom], each of the [taps] as its ray in the
 * ground's frame, each hand's [pointers], the [cards] the shell hands the node card, whether the room is the space
 * [station], the [selection] the overlays share, and the radio's [frequencyMHz] and the [units] a line of sight check
 * is given in.
 */
internal class TableInput(
    val nodes: List<SpatialNodeSnapshot>,
    val zoom: TableZoomControl,
    val taps: Flow<TableRay>,
    val pointers: Flow<TablePointer>,
    val cards: TableCardSource?,
    val station: Boolean = false,
    val selection: TableSelection = TableSelection(),
    val frequencyMHz: Double = DEFAULT_TERRAIN_FREQUENCY_MHZ,
    val units: ContourUnits = ContourUnits.Metric,
)

/** The node whose card is open on the table, which the other overlays follow, and a line of sight check's ends. */
internal class TableSelection {
    var nodeId by mutableStateOf<Long?>(null)

    /** The nodes picked for a line of sight check, two at most; null while a tap opens a card. */
    var linkPicks by mutableStateOf<List<Long>?>(null)
        private set

    /** A tap on the node [id], or on open ground: the check's next end while one is under way, else the card. */
    fun pick(id: Long?) {
        val picks = linkPicks
        if (picks == null) {
            nodeId = id
        } else if (id != null) {
            linkPicks = nextLinkPicks(picks, id)
        }
    }

    /** Starts a line of sight check in place of the open card, or ends the one under way. */
    fun toggleLink() {
        linkPicks = if (linkPicks == null) emptyList() else null
        nodeId = null
    }
}

/** The table's zoom as overlays may drive it: the [zoom] shown over the full circle of [fullRadiusMeters]. */
internal interface TableZoomControl {
    val zoom: Double
    val fullRadiusMeters: Double

    /** Rebuilds the table at [zoom] around the current center. */
    fun setZoom(zoom: Double)

    /** Closes in on [node], as the zoom slider's focus does. */
    fun focus(node: SpatialNodeSnapshot)
}

/** One hand's ray on the table's plate, by [hand] id, at [x] and [z] in the plate's own frame, which does not turn. */
internal data class TablePointer(val hand: Int, val action: Action, val x: Float, val z: Float) {
    /** Where the hand is in its pinch. */
    enum class Action {
        Down,
        Move,
        Up,
        Cancel,
    }
}
