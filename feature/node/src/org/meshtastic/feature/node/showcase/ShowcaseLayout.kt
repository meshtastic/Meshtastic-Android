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
package org.meshtastic.feature.node.showcase

import kotlin.math.floor
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The wall rack's cells: a grid shown one page at a time, [pitch] meters from one cell's center to the next. */
data class ShowcaseRackGrid(val columns: Int, val rows: Int, val pitch: Float) {
    val perPage: Int
        get() = columns * rows

    /**
     * The center of a cell on its page, in the rack's plane with the panel's middle at the origin. Row 0 is the top.
     */
    fun centerOfCell(indexOnPage: Int): ShowcaseVec2 {
        val column = indexOnPage % columns
        val row = indexOnPage / columns
        return ShowcaseVec2(-columns * pitch / 2 + pitch * (column + HALF), rows * pitch / 2 - pitch * (row + HALF))
    }

    /** The cell on the page under [point] in the rack's plane, null off the grid. */
    fun cellAt(point: ShowcaseVec2): Int? {
        val column = floor((point.x + columns * pitch / 2) / pitch).toInt()
        val row = floor((rows * pitch / 2 - point.y) / pitch).toInt()
        return if (column in 0 until columns && row in 0 until rows) row * columns + column else null
    }

    companion object {
        private const val HALF = 0.5f

        /** A target should be about this share of its distance across, a little over 3 degrees. */
        private const val TARGET_PER_DISTANCE = 0.06f

        /** Cells are spaced a little wider than the target. */
        private const val PITCH_PER_TARGET = 1.15f
        private const val DEFAULT_MARGIN = 0.06f

        /** The grid for a panel of [width] by [height] seen from [viewingDistance], inside [margin] at its edge. */
        fun fitting(
            width: Float,
            height: Float,
            viewingDistance: Float,
            margin: Float = DEFAULT_MARGIN,
        ): ShowcaseRackGrid {
            val pitch = TARGET_PER_DISTANCE * viewingDistance * PITCH_PER_TARGET
            val columns = max(1, floor((width - 2 * margin) / pitch).toInt())
            val rows = max(1, floor((height - 2 * margin) / pitch).toInt())
            return ShowcaseRackGrid(columns, rows, pitch)
        }

        /** The grid for the room's rack at [rack], seen from the seat. */
        fun forRoom(rack: ShowcasePose): ShowcaseRackGrid = fitting(
            ShowcaseRoomGeometry.RACK_WIDTH,
            ShowcaseRoomGeometry.RACK_HEIGHT,
            ShowcaseRoomGeometry.SEATED_EYE.distanceTo(rack.position),
        )
    }
}

/** What the rack needs to know about one node. */
data class ShowcaseRackNode(val num: Int, val isOnline: Boolean, val isConnectedRadio: Boolean = false)

/**
 * Decides which node goes in which rack cell, counted across pages. A node keeps its cell, a new node takes the first
 * free one, and a node counts as online or offline only after it has stayed that way for [HYSTERESIS].
 */
class ShowcaseLayout(val grid: ShowcaseRackGrid, val maxRackPages: Int = MAX_RACK_PAGES) {
    private val cells = mutableMapOf<Int, Int>()
    private val onlineStates = mutableMapOf<Int, OnlineState>()

    /** Each placed node's cell, keyed by node number. */
    val slots: Map<Int, Int>
        get() = cells

    /** Nodes there was no place for. */
    var overflow: Int = 0
        private set

    val rackCapacity: Int
        get() = grid.perPage * maxRackPages

    /** Pages in use: up to the page of the last occupied cell, at least one. */
    val rackPageCount: Int
        get() = cells.values.maxOrNull()?.let { it / grid.perPage + 1 } ?: 1

    /** Online as the room shows it, after hysteresis. */
    fun isOnline(nodeNum: Int): Boolean = onlineStates[nodeNum]?.isOnline ?: false

    /** The nodes on one rack page, keyed by their cell on that page. */
    fun rackPage(page: Int): Map<Int, Int> =
        cells.filterValues { it / grid.perPage == page }.entries.associate { (num, cell) -> cell % grid.perPage to num }

    /** Places [nodes], which come in showcase order: the connected radio, favorites, then newest heard first. */
    fun update(nodes: List<ShowcaseRackNode>, now: Instant) {
        val present = nodes.mapTo(mutableSetOf()) { it.num }
        cells.keys.retainAll(present)
        onlineStates.keys.retainAll(present)
        nodes.forEach { updateOnline(it, now) }

        val taken = cells.values.toSet()
        val free = (0 until rackCapacity).filter { it !in taken }.iterator()
        overflow = 0
        for (node in nodes) {
            when {
                node.num in cells -> Unit
                free.hasNext() -> cells[node.num] = free.next()
                else -> overflow++
            }
        }
        seatConnectedRadio(nodes)
    }

    // The connected radio always has a place: on a full rack it takes the cell of the node last in showcase order.
    private fun seatConnectedRadio(nodes: List<ShowcaseRackNode>) {
        val radio = nodes.firstOrNull { it.isConnectedRadio }?.num?.takeIf { it !in cells }
        val last = cells.keys.maxByOrNull { num -> nodes.indexOfFirst { it.num == num } }
        if (radio != null && last != null) {
            cells.remove(last)?.let { cells[radio] = it }
        }
    }

    private fun updateOnline(node: ShowcaseRackNode, now: Instant) {
        val state = onlineStates[node.num]
        val changingSince = state?.changingSince
        onlineStates[node.num] =
            when {
                state == null -> OnlineState(node.isOnline)
                node.isOnline == state.isOnline -> state.copy(changingSince = null)
                changingSince == null -> state.copy(changingSince = now)
                now - changingSince >= HYSTERESIS -> OnlineState(node.isOnline)
                else -> state
            }
    }

    private data class OnlineState(val isOnline: Boolean, val changingSince: Instant? = null)

    companion object {
        /** A node heard within this long is online. */
        val ONLINE_WINDOW: Duration = 2.hours
        val HYSTERESIS: Duration = 2.minutes
        const val MAX_RACK_PAGES = 4
    }
}

/** Where each rack cell is in the room. */
object ShowcasePlacement {
    /** The position and facing of rack cell [slot], counted across pages, on the face of the panel at [rack]. */
    fun rackPose(slot: Int, grid: ShowcaseRackGrid, rack: ShowcasePose): ShowcasePose {
        val center = grid.centerOfCell(slot % grid.perPage)
        return ShowcasePose(rack.toRoom(ShowcaseVec3(center.x, center.y, 0f)), rack.orientation)
    }
}
