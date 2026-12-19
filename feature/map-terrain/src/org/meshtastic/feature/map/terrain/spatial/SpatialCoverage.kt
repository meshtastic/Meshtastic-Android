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
package org.meshtastic.feature.map.terrain.spatial

import org.meshtastic.feature.map.terrain.GeoBounds

/** Which Site Planner estimates the spatial map drapes on the terrain. [key] is the stored value. */
enum class SpatialCoverageMode(val key: String) {
    OFF("off"),

    /** Only the selected node's estimate. */
    SELECTED("selected"),

    /** Every visible estimate that reaches the area. */
    ALL("all"),
    ;

    companion object {
        val DEFAULT = SELECTED

        fun fromKey(key: String?): SpatialCoverageMode = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** How see-through the coverage drape is. Steps rather than a slider, which works poorly on a headset menu. */
enum class SpatialCoverageOpacity(val key: String, val alpha: Float) {
    LIGHT("light", alpha = 0.35f),
    MEDIUM("medium", alpha = 0.55f),
    STRONG("strong", alpha = 0.8f),
    ;

    companion object {
        val DEFAULT = MEDIUM

        fun fromKey(key: String?): SpatialCoverageOpacity = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** The spatial map's coverage setting. [opacity] is applied to the drape's material and never rebuilds its image. */
data class SpatialCoverageSetting(
    val mode: SpatialCoverageMode = SpatialCoverageMode.DEFAULT,
    val opacity: SpatialCoverageOpacity = SpatialCoverageOpacity.DEFAULT,
) {
    /** The opacity picker is offered only while something can be draped. */
    val isOpacityEnabled: Boolean
        get() = mode != SpatialCoverageMode.OFF

    /** The setting after a node card's Show: coverage that was off comes on for the selected node. */
    fun afterShow(): SpatialCoverageSetting =
        if (mode == SpatialCoverageMode.OFF) copy(mode = SpatialCoverageMode.SELECTED) else this
}

/** An outer ring and its holes. */
class SpatialCoveragePolygon(val outer: List<LatLon>, val holes: List<List<LatLon>> = emptyList())

/** One signal level of an estimate: its polygons in the planner's color for that level, as `0xRRGGBB`. */
class SpatialCoverageBand(
    val dbm: Double?,
    val label: String?,
    val rgb: Int,
    val polygons: List<SpatialCoveragePolygon>,
)

/** A stored Site Planner estimate, ready to draw. */
class SpatialCoverageEstimate(
    /** The stored map layer's id. */
    val id: String,
    val nodeNum: Int?,
    val transmitter: LatLon,
    /** How far the planner computed coverage. Null when the file does not say, which leaves out the no-signal shade. */
    val rangeMeters: Double?,
    val bounds: GeoBounds,
    val createdMillis: Long,
    /** Weakest first. */
    val bands: List<SpatialCoverageBand>,
)

/** A stored Site Planner layer as the coverage menus see it, before its polygons are read. */
data class SpatialCoverageFile(val id: String, val nodeNum: Int?, val isVisible: Boolean, val createdMillis: Long)

/** A node's newest estimate as its card shows it. */
sealed interface SpatialCoverageCardState {
    data object None : SpatialCoverageCardState

    data class Shown(val createdMillis: Long) : SpatialCoverageCardState

    data class Hidden(val createdMillis: Long) : SpatialCoverageCardState

    /** When the estimate was made, for the menu's footer. */
    val estimatedAtMillis: Long?
        get() =
            when (this) {
                None -> null
                is Shown -> createdMillis
                is Hidden -> createdMillis
            }

    /** The Coverage menu's items, in order. A new estimate can always be run. */
    val actions: List<SpatialCoverageAction>
        get() =
            when (this) {
                None -> listOf(SpatialCoverageAction.ESTIMATE)
                is Shown -> listOf(SpatialCoverageAction.HIDE, SpatialCoverageAction.RE_ESTIMATE)
                is Hidden -> listOf(SpatialCoverageAction.SHOW, SpatialCoverageAction.RE_ESTIMATE)
            }
}

enum class SpatialCoverageAction {
    SHOW,
    HIDE,

    /** Open the Site Planner form for the node. */
    ESTIMATE,

    /** The same form, for a node that already has an estimate. */
    RE_ESTIMATE,
}

object SpatialCoverageFiles {
    /** Each node's estimate for its card: a visible one over a hidden one, then the newest. */
    fun newestByNode(files: List<SpatialCoverageFile>): Map<Int, SpatialCoverageFile> {
        val byNode = mutableMapOf<Int, SpatialCoverageFile>()
        for (file in files) {
            val node = file.nodeNum ?: continue
            val current = byNode[node]
            val isBetter =
                current == null ||
                    (file.isVisible && !current.isVisible) ||
                    (file.isVisible == current.isVisible && file.createdMillis > current.createdMillis)
            if (isBetter) byNode[node] = file
        }
        return byNode
    }

    /** Shown only while the file is visible and coverage is not switched off. */
    fun cardState(file: SpatialCoverageFile?, mode: SpatialCoverageMode): SpatialCoverageCardState = when {
        file == null -> SpatialCoverageCardState.None
        file.isVisible && mode != SpatialCoverageMode.OFF -> SpatialCoverageCardState.Shown(file.createdMillis)
        else -> SpatialCoverageCardState.Hidden(file.createdMillis)
    }

    /** The files worth reading: in Selected mode only the selected node's. */
    fun candidates(
        files: List<SpatialCoverageFile>,
        mode: SpatialCoverageMode,
        selected: Int?,
    ): List<SpatialCoverageFile> = files.filter { file ->
        file.isVisible &&
            (
                mode == SpatialCoverageMode.ALL ||
                    (mode == SpatialCoverageMode.SELECTED && selected != null && file.nodeNum == selected)
                )
    }

    /**
     * Identifies one drape image. The selection counts only in Selected mode, and the opacity never does, so neither
     * tapping nodes in All mode nor changing the opacity redraws it.
     */
    fun rebuildKey(revision: Int, mode: SpatialCoverageMode, selected: Int?, files: List<SpatialCoverageFile>): String {
        val selection = if (mode == SpatialCoverageMode.SELECTED) selected?.toString().orEmpty() else ""
        val fingerprint = files.joinToString(",") { "${it.id}:${it.isVisible}" }
        return "$revision|${mode.key}|$selection|$fingerprint"
    }
}

object SpatialCoverageVisibility {
    /**
     * The estimates to drape on [box]: none when off, the selected node's in Selected, and every estimate that reaches
     * the area in All. Estimates with no node only show in All.
     */
    fun visible(
        all: List<SpatialCoverageEstimate>,
        mode: SpatialCoverageMode,
        selected: Int?,
        box: GeoBounds,
    ): List<SpatialCoverageEstimate> = when (mode) {
        SpatialCoverageMode.OFF -> emptyList()

        SpatialCoverageMode.SELECTED ->
            if (selected == null) {
                emptyList()
            } else {
                all.filter { it.nodeNum == selected && it.bounds.intersects(box) }
            }

        SpatialCoverageMode.ALL -> all.filter { it.bounds.intersects(box) }
    }
}

/** One signal level in the legend. A null [label] is left to the UI to word from [dbm]. */
data class SpatialCoverageLegendEntry(val dbm: Double, val label: String?, val rgb: Int)

object SpatialCoverageLegend {
    /**
     * One entry per signal level across the estimates, strongest first. The colors come from the files themselves,
     * since each run carries the palette it was made with.
     */
    fun entries(estimates: List<SpatialCoverageEstimate>): List<SpatialCoverageLegendEntry> {
        val byLevel = mutableMapOf<Double, SpatialCoverageLegendEntry>()
        for (estimate in estimates) {
            for (band in estimate.bands) {
                val dbm = band.dbm ?: continue
                if (dbm !in byLevel) byLevel[dbm] = SpatialCoverageLegendEntry(dbm, band.label, band.rgb)
            }
        }
        return byLevel.values.sortedByDescending { it.dbm }
    }
}
