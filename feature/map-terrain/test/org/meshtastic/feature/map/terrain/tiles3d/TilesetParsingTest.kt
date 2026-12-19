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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TilesetParsingTest {

    @Test
    fun `parses nested tiles inheriting refine and resolving content against the tileset url`() {
        val json =
            """
            {"asset": {"version": "1.1", "copyright": "ignored"}, "geometricError": 1000.5, "extras": {"x": [1, 2]},
             "root": {"boundingVolume": {"box": [1, 2, 3, 10, 0, 0, 0, 20, 0, 0, 0, 30]}, "geometricError": 400,
              "refine": "ADD", "content": {"uri": "root.glb"}, "viewerRequestVolume": {"sphere": [0, 0, 0, 1]},
              "children": [
               {"geometricError": 1e2, "content": {"uri": "../up/child.glb"},
                "children": [{"geometricError": 0, "refine": "REPLACE"}]},
               {"geometricError": 50, "content": {"uri": "ext/tileset.json?v=2"}}
              ]}}
            """
        val tileset = parseTileset(json, "https://tiles.example/a/b/tileset.json?session=S1")
        val root = tileset.root
        assertEquals(1000.5, tileset.geometricError)
        assertEquals(Ecef(1.0, 2.0, 3.0), root.box?.center)
        assertEquals(listOf(Ecef(10.0, 0.0, 0.0), Ecef(0.0, 20.0, 0.0), Ecef(0.0, 0.0, 30.0)), root.box?.halfAxes)
        assertEquals("https://tiles.example/a/b/root.glb?session=S1", root.contentUrl)
        val (child, external) = root.children
        assertEquals(Refine.ADD, child.refine)
        assertEquals(100.0, child.geometricError)
        assertEquals("https://tiles.example/a/up/child.glb?session=S1", child.contentUrl)
        assertEquals(Refine.REPLACE, child.children.single().refine)
        assertFalse(child.children.single().renders)
        assertTrue(external.isExternal)
        assertEquals("https://tiles.example/a/b/ext/tileset.json?v=2&session=S1", external.contentUrl)
    }

    @Test
    fun `an external tileset root without refine takes the refine of the referencing tile`() {
        val json = """{"geometricError": 10, "root": {"geometricError": 5, "content": {"uri": "a.glb"}}}"""
        assertEquals(Refine.ADD, parseTileset(json, "https://h/t.json", inheritedRefine = Refine.ADD).root.refine)
    }

    @Test
    fun `a tile transform is rejected instead of placing tiles in the wrong frame`() {
        val json =
            """{"root": {"geometricError": 5, "refine": "ADD", "transform": [1,0,0,0, 0,1,0,0, 0,0,1,0, 5,0,0,1]}}"""
        assertFailsWith<UnsupportedTilesetException> { parseTileset(json, "https://h/t.json") }
    }

    @Test
    fun `session in the parent tileset url rides on a child that lacks it`() {
        assertEquals(
            "https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/X.glb?session=S1",
            resolveTileUri("https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/P.json?session=S1", "X.glb"),
        )
    }

    @Test
    fun `the child session wins over the parent session`() {
        assertEquals(
            "https://tile.googleapis.com/v1/3dtiles/datasets/CgA/files/R.json?session=S2",
            resolveTileUri(
                "https://tile.googleapis.com/v1/3dtiles/root.json?session=S1",
                "/v1/3dtiles/datasets/CgA/files/R.json?session=S2",
            ),
        )
    }

    @Test
    fun `the api key is never carried into a resolved url`() {
        val base = "https://tile.googleapis.com/v1/3dtiles/root.json?key=SECRET&session=S1"
        assertEquals("https://tile.googleapis.com/v1/3dtiles/x.glb?session=S1", resolveTileUri(base, "x.glb"))
        assertEquals("https://tile.googleapis.com/v1/3dtiles/x.glb?session=S1", resolveTileUri(base, "x.glb?key=K2"))
    }

    @Test
    fun `relative references resolve per RFC 3986`() {
        val base = "https://h/a/b/tileset.json"
        assertEquals("https://h/a/c/d.glb", resolveTileUri(base, "../c/./d.glb"))
        assertEquals("https://h/x/y.glb", resolveTileUri(base, "/x/y.glb"))
        assertEquals("https://other/y.glb", resolveTileUri(base, "https://other/y.glb"))
        assertEquals("https://h/a/b/tileset.json?q=1", resolveTileUri(base, "?q=1"))
    }
}
