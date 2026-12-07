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

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlin.concurrent.Volatile

/**
 * Decoded Mapterhorn elevation tiles: stored or downloaded Terrarium bytes, decoded, with a downloaded region's coarser
 * tile cut down to size when the exact one can't be had.
 *
 * Network-preferred until a download fails. From then on this instance reads regions' stand-in tiles before trying the
 * network for any further tile, so an offline sweep doesn't pay a timeout per tile.
 */
class MapterhornElevationTiles
internal constructor(
    http: HttpClient,
    store: TerrainTileStore?,
    offline: List<RegionTerrain>,
    private val decode: (ByteArray) -> ElevationTile,
    concurrency: Int,
) {
    constructor(
        http: HttpClient,
        store: TerrainTileStore?,
        offline: List<RegionTerrain> = emptyList(),
    ) : this(http, store, offline, ::decodeTerrariumTile, DEFAULT_CONCURRENCY)

    private val tiles = MapterhornTiles(http, store, offline, concurrency)

    @Volatile private var networkFailed = false

    /** A decoded tile, and whether it is a coarser region tile standing in for the one asked for. */
    class Loaded(val tile: ElevationTile, val standIn: Boolean)

    /**
     * The tile at [zoom], [x], [y], or null where the endpoint has no data (ocean, out of range). Throws when the
     * download fails and no region holds the ground.
     */
    @Suppress("TooGenericExceptionCaught") // whatever the fetch threw is rethrown when no region holds the ground
    suspend fun tile(zoom: Int, x: Int, y: Int): Loaded? {
        if (networkFailed) {
            offlineTile(zoom, x, y)?.let {
                return it
            }
        }
        // Re-asked once a download slot frees: a tile queued before the first failure must not wait out the retries.
        val standInPossible = tiles.regionCovers(TileIndex(zoom, x, y))
        val networkAllowed = { !(networkFailed && standInPossible) }
        return try {
            fetchAndDecode(zoom, x, y, networkAllowed) { networkFailed = true }?.let { Loaded(it, standIn = false) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            networkFailed = true
            fromCoarserRegionTile(zoom, x, y) ?: downloadAfterSkip(e, zoom, x, y)
        }
    }

    // A region's bounds can cover a tile it holds no readable ancestor for, so a skip with nothing to stand in still
    // gets its one download, and a real failure reports its own cause.
    private suspend fun downloadAfterSkip(e: Exception, zoom: Int, x: Int, y: Int): Loaded? {
        if (e !is NetworkSkipped) throw e
        return fetchAndDecode(zoom, x, y, networkAllowed = { true }, onFailure = {})?.let {
            Loaded(it, standIn = false)
        }
    }

    // Stored or regional exact bytes first, since a stand-in is coarser than either.
    private suspend fun offlineTile(zoom: Int, x: Int, y: Int): Loaded? {
        val exact = tiles.localBytes(zoom, x, y)?.let { bytes -> runCatching { decode(bytes) }.getOrNull() }
        return exact?.let { Loaded(it, standIn = false) } ?: fromCoarserRegionTile(zoom, x, y)
    }

    // Null means the endpoint has no tile there, so it must never stand in for a failed decode: a corrupt stored
    // tile gets one fresh download, and bytes that still don't decode fail the estimate.
    private suspend fun fetchAndDecode(
        zoom: Int,
        x: Int,
        y: Int,
        networkAllowed: () -> Boolean,
        onFailure: () -> Unit,
    ): ElevationTile? {
        val stored = tiles.bytes(zoom, x, y, networkAllowed = networkAllowed, onFailure = onFailure) ?: return null
        return runCatching { decode(stored) }.getOrNull()
            ?: tiles.bytes(zoom, x, y, fresh = true, networkAllowed = networkAllowed, onFailure = onFailure)?.let {
                decode(it)
            }
    }

    /**
     * The nearest ancestor a downloaded region holds, cut down to this tile's quarter of it at each level. Stops at
     * [MIN_ZOOM]: every region holds the planet's lowest zooms, so without a floor any site anywhere would estimate
     * over terrain a few pixels wide instead of failing.
     */
    private suspend fun fromCoarserRegionTile(zoom: Int, x: Int, y: Int): Loaded? {
        for (levels in 1..(zoom - MIN_ZOOM)) {
            val parent =
                tiles.offlineBytes(TileIndex(zoom - levels, x shr levels, y shr levels), TileIndex(zoom, x, y))?.let {
                    runCatching { decode(it) }.getOrNull()
                }
            if (parent != null) return Loaded(parent.descendant(levels, x, y), standIn = true)
        }
        return null
    }

    companion object {
        /** Below this one tile spans a continent; the guard never needs to go further. */
        const val MIN_ZOOM = 6

        private const val DEFAULT_CONCURRENCY = 24
    }
}
