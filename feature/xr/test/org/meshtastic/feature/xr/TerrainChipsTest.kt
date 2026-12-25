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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerrainChipsTest {
    private fun marker(
        id: Long,
        name: String = "N$id",
        node: SpatialNodeSnapshot.() -> SpatialNodeSnapshot = { this },
    ) = NodeMarker(SpatialNodeSnapshot(id, LatLon(0.0, 0.0), shortName = name).node(), Vec3(id * 0.01f, 0.1f, 0.2f))

    @Test
    fun `a chip stands above its pin, the connected radio first, and unnamed nodes have none`() {
        val markers =
            listOf(
                marker(1) { copy(isOnline = false) },
                marker(2) { copy(isFavorite = true) },
                marker(3, name = ""),
                marker(4) { copy(isConnectedRadio = true) },
            )

        val chips = terrainChips(markers)

        assertEquals(listOf("N4", "N2", "N1"), chips.map { it.name })
        val radio = chips.first()
        assertEquals(markers[3].top.x, radio.at.x)
        assertEquals(markers[3].top.z, radio.at.z)
        assertTrue(radio.at.y > markers[3].top.y, "above the pin's ball")
    }

    @Test
    fun `colocated chips keep their own node identity after priority sorting`() {
        val top = Vec3(0f, 0.1f, 0.2f)
        val first = marker(1)
        val radio = marker(2) { copy(isConnectedRadio = true) }
        val chips = terrainChips(listOf(NodeMarker(first.node, top), NodeMarker(radio.node, top)))

        assertEquals(listOf(2L, 1L), chips.map { it.id })
        assertEquals(listOf("N2", "N1"), chips.map { it.name })
        assertEquals(chips[0].at, chips[1].at)
    }

    @Test
    fun `tied taps pick the other label while closer labels and reach still win`() {
        val tied = listOf(2L to 0f, 1L to 0f)
        assertEquals(2L, nearestChip(tied, emptyList(), 100f))
        assertEquals(1L, nearestChip(tied, listOf(2L), 100f))
        assertEquals(2L, nearestChip(tied, listOf(1L), 100f))
        assertEquals(2L, nearestChip(listOf(2L to 1f, 1L to 2f), listOf(2L), 100f))
        assertNull(nearestChip(listOf(2L to 100f), emptyList(), 100f))
    }

    @Test
    fun `there are only so many chips`() {
        val chips = terrainChips(List(40) { marker(it + 1L) })

        assertEquals(18, chips.size)
    }

    @Test
    fun `the same nodes get a chip whatever order they come in`() {
        val markers = List(40) { marker(it + 1L) }

        assertEquals(terrainChips(markers).map { it.id }, terrainChips(markers.reversed()).map { it.id })
    }

    @Test
    fun `a picked node past the cut still gets a chip and one inside it gets no second`() {
        val markers = List(40) { marker(it + 1L) }

        val plain = terrainChips(markers)
        assertTrue(40L !in plain.map { it.id }, "node 40 is past the cut of 18")
        val kept = terrainChips(markers, keep = setOf(40L, 1L))

        assertEquals(19, kept.size)
        assertEquals(1, kept.count { it.id == 40L })
        assertEquals(1, kept.count { it.id == 1L })
        assertEquals(markers[39].top.x, kept.single { it.id == 40L }.at.x)
    }

    @Test
    fun `picks past the cut are those with a name and no chip by the usual cut`() {
        val markers = List(40) { marker(it + 1L) } + marker(41, name = "")

        assertEquals(setOf(40L), picksOutsideCut(listOf(1L, 40L, 41L, 99L), markers))
        assertTrue(picksOutsideCut(listOf(1L), markers).isEmpty(), "inside the cut needs no keeping")
    }

    @Test
    fun `a pick whose node has left the table is dropped`() {
        assertEquals(listOf(2L), livePicks(listOf(1L, 2L), setOf(2L, 3L)))
        assertTrue(livePicks(listOf(1L), emptySet()).isEmpty())
    }

    @Test
    fun `a chip's quad stands upright about its middle and faces the front`() {
        val quad = chipMeshData()

        assertEquals(4, quad.vertexCount)
        assertTrue(quad.positions.filterIndexed { i, _ -> i % 3 == 2 }.all { it == 0f }, "flat in x and y")
        assertEquals(listOf(0f, 0f, 1f), quad.normals.take(3))
        val p = quad.positions
        val ux = p[3] - p[0]
        val uy = p[4] - p[1]
        val vx = p[6] - p[0]
        val vy = p[7] - p[1]
        assertTrue(ux * vy - uy * vx > 0, "counter-clockwise seen from the front")
        assertEquals(-p.take(3).first(), p[3], "centered")
    }
}
