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

import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.TileIndex
import org.meshtastic.feature.map.terrain.bounds
import kotlin.concurrent.Volatile

/**
 * The spatial map's elevation source over Mapterhorn tiles: a missing tile is ocean, any other failure throws.
 *
 * [servedStandIn] says whether any tile it returned was a coarser region tile, so a caller can avoid keeping ground
 * built from stand-ins once the exact tiles could be downloaded.
 */
class MapterhornTileSource(private val tiles: MapterhornElevationTiles) : ElevationTileSource {
    @Volatile private var standIn = false

    val servedStandIn: Boolean
        get() = standIn

    override suspend fun elevationTile(z: Int, x: Int, y: Int): ElevationTile? {
        val loaded = tiles.tile(z, x, y) ?: return null
        if (loaded.standIn) standIn = true
        return loaded.tile
    }

    override suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds = TileIndex(z, x, y).bounds()

    override suspend fun finestDataZoom(): Int = DATA_ZOOM

    private companion object {
        /** The planner samples no finer than two zooms past this, which keeps a view to a few dozen tiles. */
        const val DATA_ZOOM = 13
    }
}
