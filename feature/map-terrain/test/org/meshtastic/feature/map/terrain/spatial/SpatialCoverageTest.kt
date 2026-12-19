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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialCoverageTest {
    private val box = GeoBounds(south = 47.55, west = -122.40, north = 47.65, east = -122.30)

    private fun estimate(
        id: String,
        node: Int?,
        bounds: GeoBounds = box,
        bands: List<SpatialCoverageBand> = emptyList(),
    ) = SpatialCoverageEstimate(id, node, LatLon(47.60, -122.35), 3_000.0, bounds, createdMillis = 0, bands = bands)

    private fun band(dbm: Double?, rgb: Int, label: String? = null) = SpatialCoverageBand(dbm, label, rgb, emptyList())

    private fun file(id: String, node: Int?, isVisible: Boolean, created: Long) =
        SpatialCoverageFile(id, node, isVisible, created)

    @Test
    fun `visibility follows the mode`() {
        val far = GeoBounds(south = 10.0, west = 10.0, north = 11.0, east = 11.0)
        val all = listOf(estimate("mine", 1), estimate("theirs", 2), estimate("older", null), estimate("far", 1, far))
        fun ids(mode: SpatialCoverageMode, selected: Int?) =
            SpatialCoverageVisibility.visible(all, mode, selected, box).map { it.id }

        assertEquals(emptyList(), ids(SpatialCoverageMode.OFF, 1))
        assertEquals(listOf("mine"), ids(SpatialCoverageMode.SELECTED, 1))
        assertEquals(emptyList(), ids(SpatialCoverageMode.SELECTED, null))
        assertEquals(listOf("mine", "theirs", "older"), ids(SpatialCoverageMode.ALL, null))
    }

    @Test
    fun `legend is unique and strongest first`() {
        val a = estimate("a", 1, bands = listOf(band(-110.0, 0xFF0000, "≥ -110 dBm"), band(-90.0, 0x00FF00)))
        val b = estimate("b", 2, bands = listOf(band(-110.0, 0x0000FF), band(null, 0xFFFFFF), band(-100.0, 0x0000FF)))

        val entries = SpatialCoverageLegend.entries(listOf(a, b))

        assertEquals(listOf(-90.0, -100.0, -110.0), entries.map { it.dbm })
        assertEquals(SpatialCoverageLegendEntry(-110.0, "≥ -110 dBm", 0xFF0000), entries.last())
        assertNull(entries.first().label)
    }

    @Test
    fun `a node card takes the visible estimate over a newer hidden one and otherwise the newest`() {
        val files =
            listOf(
                file("new-hidden", 1, isVisible = false, created = 300),
                file("old-visible", 1, isVisible = true, created = 100),
                file("newer-hidden-after", 1, isVisible = false, created = 400),
                file("older-hidden", 2, isVisible = false, created = 100),
                file("newer-hidden", 2, isVisible = false, created = 200),
                file("no-node", null, isVisible = true, created = 400),
            )

        val byNode = SpatialCoverageFiles.newestByNode(files)

        assertEquals(setOf(1, 2), byNode.keys)
        assertEquals("old-visible", byNode[1]?.id)
        assertEquals("newer-hidden", byNode[2]?.id)
    }

    @Test
    fun `the coverage menu offers what the estimate allows`() {
        val visible = file("a", 1, isVisible = true, created = 500)
        val hidden = visible.copy(isVisible = false)

        val none = SpatialCoverageFiles.cardState(null, SpatialCoverageMode.SELECTED)
        assertEquals(listOf(SpatialCoverageAction.ESTIMATE), none.actions)
        assertNull(none.estimatedAtMillis)

        val shown = SpatialCoverageFiles.cardState(visible, SpatialCoverageMode.ALL)
        assertEquals(listOf(SpatialCoverageAction.HIDE, SpatialCoverageAction.RE_ESTIMATE), shown.actions)
        assertEquals(500L, shown.estimatedAtMillis)

        val offered = listOf(SpatialCoverageAction.SHOW, SpatialCoverageAction.RE_ESTIMATE)
        // A visible file reads as hidden while coverage is off: Show is what turns it back on.
        assertEquals(offered, SpatialCoverageFiles.cardState(visible, SpatialCoverageMode.OFF).actions)
        assertEquals(offered, SpatialCoverageFiles.cardState(hidden, SpatialCoverageMode.SELECTED).actions)
    }

    @Test
    fun `show turns coverage on for the selected node and leaves a chosen mode alone`() {
        val off = SpatialCoverageSetting(SpatialCoverageMode.OFF, SpatialCoverageOpacity.STRONG)
        assertFalse(off.isOpacityEnabled)
        assertEquals(
            SpatialCoverageSetting(SpatialCoverageMode.SELECTED, SpatialCoverageOpacity.STRONG),
            off.afterShow(),
        )
        assertTrue(off.afterShow().isOpacityEnabled)

        val all = SpatialCoverageSetting(SpatialCoverageMode.ALL)
        assertEquals(all, all.afterShow())
    }

    @Test
    fun `only the files the mode can show are read`() {
        val files =
            listOf(
                file("mine", 1, isVisible = true, created = 0),
                file("mine-hidden", 1, isVisible = false, created = 0),
                file("theirs", 2, isVisible = true, created = 0),
                file("no-node", null, isVisible = true, created = 0),
            )
        fun ids(mode: SpatialCoverageMode, selected: Int?) =
            SpatialCoverageFiles.candidates(files, mode, selected).map { it.id }

        assertEquals(emptyList(), ids(SpatialCoverageMode.OFF, 1))
        assertEquals(listOf("mine"), ids(SpatialCoverageMode.SELECTED, 1))
        assertEquals(emptyList(), ids(SpatialCoverageMode.SELECTED, null))
        assertEquals(listOf("mine", "theirs", "no-node"), ids(SpatialCoverageMode.ALL, 1))
    }

    @Test
    fun `the drape is redrawn for a new selection only in selected mode`() {
        val files = listOf(file("a", 1, isVisible = true, created = 0))
        fun key(mode: SpatialCoverageMode, selected: Int?, list: List<SpatialCoverageFile> = files, revision: Int = 7) =
            SpatialCoverageFiles.rebuildKey(revision, mode, selected, list)

        assertEquals(key(SpatialCoverageMode.ALL, 1), key(SpatialCoverageMode.ALL, 2))
        assertNotEquals(key(SpatialCoverageMode.SELECTED, 1), key(SpatialCoverageMode.SELECTED, 2))
        assertNotEquals(key(SpatialCoverageMode.SELECTED, 1), key(SpatialCoverageMode.ALL, 1))
        assertNotEquals(key(SpatialCoverageMode.ALL, 1), key(SpatialCoverageMode.ALL, 1, revision = 8))
        val hidden = files.map { it.copy(isVisible = false) }
        assertNotEquals(key(SpatialCoverageMode.ALL, 1), key(SpatialCoverageMode.ALL, 1, hidden))
    }
}
