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

/** What the table draws: [render] in no particular order, and the external tiles whose tileset is still missing. */
data class TileSelection(val render: List<Tile>, val pendingTilesets: List<Tile>)

/** Caps on one selection. [maxBytes] counts only tiles whose size is known. */
data class TileBudget(val maxTiles: Int = DEFAULT_MAX_TILES, val maxBytes: Long = Long.MAX_VALUE) {
    private companion object {
        const val DEFAULT_MAX_TILES = 200
    }
}

/**
 * The coarsest geometric error, in world meters, a tile may carry on the table. A table of [tableDiameterMeters]
 * showing [regionRadiusMeters] of ground scales the world by s = D / 2R; seen from [viewDistanceMeters] an error e
 * spans s·e·ppr / d pixels, so e = maxPx · d · 2R / (D · ppr). This is Cesium's screen-space error with every tile at
 * the viewing distance, which holds for a table seen whole from about a meter.
 */
fun tableTargetError(
    regionRadiusMeters: Double,
    tableDiameterMeters: Double,
    pixelsPerRadian: Double,
    viewDistanceMeters: Double = 1.0,
    maxScreenErrorPixels: Double = DEFAULT_MAX_SCREEN_ERROR_PIXELS,
): Double = maxScreenErrorPixels * viewDistanceMeters * 2 * regionRadiusMeters / (tableDiameterMeters * pixelsPerRadian)

private const val DEFAULT_MAX_SCREEN_ERROR_PIXELS = 16.0

/**
 * Picks the tiles under [root] to draw for [region], refining coarsest first until every tile meets [targetError] or
 * the [budget] would be exceeded; a tile that cannot be refined stays drawn, so the budget costs detail, never area. A
 * replace-refined tile also stays while any of its children waits on an external tileset from [externals].
 */
fun selectTiles(
    root: Tile,
    region: TableRegion,
    targetError: Double,
    externals: Map<String, Tileset> = emptyMap(),
    budget: TileBudget = TileBudget(),
    contentBytes: (url: String) -> Long? = { null },
): TileSelection = TileSelector(region, targetError, externals, budget, contentBytes).select(root)

private class Expansion {
    val render = mutableListOf<Tile>()
    val candidates = mutableListOf<Tile>()
    val pending = mutableListOf<Tile>()
}

private class TileSelector(
    private val region: TableRegion,
    private val targetError: Double,
    private val externals: Map<String, Tileset>,
    private val budget: TileBudget,
    private val contentBytes: (String) -> Long?,
) {
    private val rendered = mutableListOf<Tile>()
    private val candidates = mutableListOf<Tile>()
    private val pending = LinkedHashSet<Tile>()
    private var bytes = 0L

    fun select(root: Tile): TileSelection {
        commit(expand(listOf(root)))
        while (candidates.isNotEmpty()) {
            val coarsest = candidates.maxBy { it.geometricError }
            candidates.remove(coarsest)
            refine(coarsest)
        }
        return TileSelection(rendered.toList(), pending.toList())
    }

    private fun refine(tile: Tile) {
        val expansion = expand(tile.children)
        val replaces = tile.refine == Refine.REPLACE
        if (replaces && expansion.pending.isNotEmpty()) {
            pending += expansion.pending
            return
        }
        val tiles = rendered.size - (if (replaces) 1 else 0) + expansion.render.size
        val total = bytes - (if (replaces) bytesOf(tile) else 0L) + expansion.render.sumOf { bytesOf(it) }
        if (tiles > budget.maxTiles || total > budget.maxBytes) return
        if (replaces) {
            rendered.remove(tile)
            bytes -= bytesOf(tile)
        }
        commit(expansion)
    }

    private fun commit(expansion: Expansion) {
        rendered += expansion.render
        bytes += expansion.render.sumOf { bytesOf(it) }
        candidates += expansion.candidates
        pending += expansion.pending
    }

    /** What drawing [tiles] takes: empty and external tiles are passed through to what lies beneath them. */
    private fun expand(tiles: List<Tile>, into: Expansion = Expansion(), depth: Int = 0): Expansion {
        if (depth > MAX_EMPTY_DEPTH) return into
        for (tile in tiles) {
            if (tile.box != null && !region.intersects(tile.box)) continue
            if (tile.renders) {
                into.render += tile
                if (tile.geometricError > targetError && tile.children.isNotEmpty()) into.candidates += tile
            } else {
                expand(beneath(tile, into), into, depth + 1)
            }
        }
        return into
    }

    private fun beneath(tile: Tile, into: Expansion): List<Tile> {
        if (!tile.isExternal) return tile.children
        val external = tile.contentUrl?.let { externals[it] }
        if (external == null) into.pending += tile
        return listOfNotNull(external?.root)
    }

    private fun bytesOf(tile: Tile): Long = tile.contentUrl?.let(contentBytes) ?: 0L

    private companion object {
        /** Bounds a chain of empty or external tiles, which a tileset referencing itself would make endless. */
        const val MAX_EMPTY_DEPTH = 64
    }
}
