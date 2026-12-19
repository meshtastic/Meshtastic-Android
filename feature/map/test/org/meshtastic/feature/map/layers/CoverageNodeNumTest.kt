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
package org.meshtastic.feature.map.layers

import kotlin.test.Test
import kotlin.test.assertEquals

class CoverageNodeNumTest {

    @Test
    fun `coverage saved for a node reloads with that node`() {
        // Above Int.MAX_VALUE, as most hardware-derived node numbers are.
        val nodeNum = 0xDEADBEEF.toInt()

        val stored = storedLayerName(coverageFileName("Base Camp", nodeNum).stem(), LayerType.COVERAGE)

        assertEquals(StoredLayerName("Base Camp", nodeNum), stored)
    }

    @Test
    fun `hand placed coverage named like a node tag keeps its name and no node`() {
        val stored = storedLayerName(coverageFileName("Ridge_node-5", null).stem(), LayerType.COVERAGE)

        assertEquals(StoredLayerName("Ridge_node-5", null), stored)
    }

    @Test
    fun `coverage saved before node tagging still loads under its name`() {
        val stored = storedLayerName("North Ridge_3f2a1b9c-4d5e-6f70-8192-a3b4c5d6e7f8", LayerType.COVERAGE)

        assertEquals(StoredLayerName("North Ridge", null), stored)
    }

    @Test
    fun `latest coverage is the newest saved for that node only`() {
        val layers =
            listOf(
                coverage(id = "old", nodeNum = 7, createdAt = 1_000),
                coverage(id = "new", nodeNum = 7, createdAt = 3_000),
                coverage(id = "other-node", nodeNum = 8, createdAt = 9_000),
                coverage(id = "hand-placed", nodeNum = null, createdAt = 9_000),
            )

        assertEquals("new", layers.latestCoverageFor(7)?.id)
    }

    private fun coverage(id: String, nodeNum: Int?, createdAt: Long) =
        MapLayerItem(id = id, name = id, layerType = LayerType.COVERAGE, createdAt = createdAt, nodeNum = nodeNum)

    private fun String.stem() = substringBeforeLast('.')
}
