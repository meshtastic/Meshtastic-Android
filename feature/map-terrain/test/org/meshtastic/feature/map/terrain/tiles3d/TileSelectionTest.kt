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
package org.meshtastic.feature.map.terrain.tiles3d

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class TileSelectionTest {

    private val region = TableRegion(latitude = 0.0, longitude = 0.0, radiusMeters = 1000.0, maxHeightMeters = 1000.0)

    // A cube centered `east` meters east of lat 0 lon 0 on the ellipsoid, in ECEF (east is +y, up is +x).
    private fun box(east: Double, half: Double) =
        "[${Wgs84.SEMI_MAJOR_AXIS}, $east, 0, $half, 0, 0, 0, $half, 0, 0, 0, $half]"

    private fun tile(name: String, east: Double, half: Double, error: Int, children: String = "") =
        """{"boundingVolume": {"box": ${box(east, half)}}, "geometricError": $error,
           "content": {"uri": "$name"}, "children": [$children]}"""

    private fun tileset(refine: String) =
        """
        {"geometricError": 1000, "root": {"boundingVolume": {"box": ${box(0.0, 2000.0)}}, "geometricError": 400,
          "refine": "$refine", "content": {"uri": "root.glb"}, "children": [
            ${tile(
            "c1.glb",
            -500.0,
            400.0,
            100,
            tile("g1a.glb", -700.0, 150.0, 10) + "," + tile("g1b.glb", -300.0, 150.0, 10),
        )},
            ${tile(
            "c2.glb",
            500.0,
            400.0,
            100,
            tile("g2a.glb", 300.0, 150.0, 10) + "," + tile("g2b.glb", 700.0, 150.0, 10),
        )},
            ${tile("far.glb", 50_000.0, 400.0, 100)}
        ]}}
        """

    private val base = "https://tiles.example/t/"

    private fun names(selection: TileSelection) = selection.render.map { it.contentUrl!!.removePrefix(base) }.toSet()

    private fun select(
        refine: String,
        target: Double,
        budget: TileBudget = TileBudget(),
        bytes: (String) -> Long? = { null },
    ) = selectTiles(
        parseTileset(tileset(refine), base + "tileset.json").root,
        region,
        target,
        budget = budget,
        contentBytes = bytes,
    )

    @Test
    fun `a loose target keeps the parent and tighter ones replace it with children in the region`() {
        assertEquals(setOf("root.glb"), names(select("REPLACE", target = 500.0)))
        assertEquals(setOf("c1.glb", "c2.glb"), names(select("REPLACE", target = 150.0)))
        assertEquals(setOf("g1a.glb", "g1b.glb", "g2a.glb", "g2b.glb"), names(select("REPLACE", target = 5.0)))
    }

    @Test
    fun `additive refinement draws the parent beside its children`() {
        assertEquals(setOf("root.glb", "c1.glb", "c2.glb"), names(select("ADD", target = 150.0)))
    }

    @Test
    fun `the budget leaves a coarser tile where refining would overflow and drops no area`() {
        val expected = setOf("g1a.glb", "g1b.glb", "c2.glb")
        assertEquals(expected, names(select("REPLACE", target = 5.0, budget = TileBudget(maxTiles = 3))))
        val bytes = select("REPLACE", 5.0, TileBudget(maxBytes = 3000)) { 1000L }
        assertEquals(expected, names(bytes))
    }

    @Test
    fun `the target error scales the pixel error by the table scale`() {
        // 16 px at 1 m with 1000 px per radian is 0.016 m on the table; 1 m shows 10 km, so 160 m of ground.
        assertEquals(160.0, tableTargetError(5000.0, 1.0, pixelsPerRadian = 1000.0, viewDistanceMeters = 1.0), 1e-9)
    }

    private val root = GOOGLE_3D_TILES_ROOT
    private val externalUrl = "https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/E.json?session=S1"
    private val googleRoot =
        """
        {"geometricError": 1000, "root": {"boundingVolume": {"box": ${box(0.0, 2000.0)}}, "geometricError": 400,
          "refine": "REPLACE", "content": {"uri": "/v1/3dtiles/datasets/CgA/files/R.glb?session=S1"}, "children": [
            ${tile("/v1/3dtiles/datasets/CgA/files/C1.glb?session=S1", -500.0, 400.0, 100)},
            {"boundingVolume": {"box": ${box(500.0, 400.0)}}, "geometricError": 100,
             "content": {"uri": "/v1/3dtiles/datasets/CgA/files/E.json?session=S1"}}
        ]}}
        """
    private val external = """{"geometricError": 100, "root": ${tile("C2.glb", 500.0, 400.0, 100)}}"""

    @Test
    fun `a replaced parent stays while a child waits on its external tileset`() {
        val selection = selectTiles(parseTileset(googleRoot, root).root, region, targetError = 150.0)
        assertEquals(
            listOf("R.glb"),
            selection.render.map { it.contentUrl!!.substringAfterLast('/').substringBefore('?') },
        )
        assertEquals(listOf(externalUrl), selection.pendingTilesets.map { it.contentUrl })
    }

    @Test
    fun `traversal fetches the external tileset with the session and draws its tiles`() =
        runTest(timeout = 10.seconds) {
            val fetched = mutableListOf<String>()
            val traversal =
                TilesetTraversal(root) { url ->
                    fetched += url
                    if (url == root) googleRoot else external
                }
            val selection = traversal.select(region, targetError = 150.0)
            assertEquals(listOf(root, externalUrl), fetched)
            assertEquals(
                setOf(
                    "https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/C1.glb?session=S1",
                    "https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/C2.glb?session=S1",
                ),
                selection.render.map { it.contentUrl }.toSet(),
            )
            assertEquals(emptyList<Tile>(), selection.pendingTilesets)
            traversal.select(region, targetError = 150.0)
            assertEquals(2, fetched.size)
        }
}
