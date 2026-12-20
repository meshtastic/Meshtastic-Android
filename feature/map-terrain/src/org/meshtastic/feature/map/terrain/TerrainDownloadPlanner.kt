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
package org.meshtastic.feature.map.terrain

/**
 * Picks how deep a terrain download should go before starting one.
 *
 * [org.meshtastic.feature.map.terrain.TerrainRegionExtractor] deliberately has no zoom-fitting of its own — per its own
 * doc comment, relating a terrain download to a base region's storage budget is the caller's job. Left to always
 * request Mapterhorn's full regional depth (zoom 18), almost any region would enumerate a 13-18 tile count well past
 * [org.meshtastic.feature.map.terrain.TerrainRegionExtractor.MAX_TILES] and fail outright with no partial credit. So
 * this walks zoom back from 18 until the enumeration — computed the same way the extractor's own `download` counts
 * tiles — actually fits.
 */
object TerrainDownloadPlanner {

    /**
     * The deepest zoom at or below [ceiling] whose tile count fits within [maxTiles], never below the global tier
     * ([MapterhornEndpoints.GLOBAL_MAX_ZOOM]). When even that exceeds [maxTiles] it returns the global tier, and the
     * extractor still fails with `TILE_LIMIT_EXCEEDED`: this function only declines to ask for regional detail on top.
     * Both map flavors plan through it, so a region too big for full depth is shallower rather than refused.
     */
    fun maxZoomFitting(bounds: GeoBounds, maxTiles: Int, ceiling: Int = MapterhornEndpoints.REGIONAL_MAX_ZOOM): Int {
        val floor = minOf(ceiling, MapterhornEndpoints.GLOBAL_MAX_ZOOM)
        for (zoom in ceiling downTo floor) {
            if (terrainTileCount(bounds, zoom) <= maxTiles) return zoom
        }
        return floor
    }
}
