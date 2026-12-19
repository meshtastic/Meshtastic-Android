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

/**
 * Selects tiles from the tileset at [rootUrl], fetching the root and each external tileset once through [fetchTileset].
 * URLs handed to the fetcher carry `session` but never the API key, which the fetcher adds. One traversal serves one
 * Map Tiles session; start a new one, with a new root request, when the session ends.
 */
class TilesetTraversal(private val rootUrl: String, private val fetchTileset: suspend (url: String) -> String) {
    private var root: Tileset? = null
    private val externals = mutableMapOf<String, Tileset>()

    /** Selects for [region], fetching up to [maxFetches] missing tilesets; the rest stay in `pendingTilesets`. */
    suspend fun select(
        region: TableRegion,
        targetError: Double,
        budget: TileBudget = TileBudget(),
        contentBytes: (url: String) -> Long? = { null },
        maxFetches: Int = DEFAULT_MAX_FETCHES,
    ): TileSelection {
        val tileset = root ?: parseTileset(fetchTileset(rootUrl), rootUrl).also { root = it }
        var selection = selectTiles(tileset.root, region, targetError, externals, budget, contentBytes)
        var fetches = 0
        while (selection.pendingTilesets.isNotEmpty() && fetches < maxFetches) {
            for (tile in selection.pendingTilesets.take(maxFetches - fetches)) {
                val url = checkNotNull(tile.contentUrl)
                externals[url] = parseTileset(fetchTileset(url), url, tile.refine)
                fetches++
            }
            selection = selectTiles(tileset.root, region, targetError, externals, budget, contentBytes)
        }
        return selection
    }

    private companion object {
        const val DEFAULT_MAX_FETCHES = 64
    }
}
