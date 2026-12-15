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
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import org.meshtastic.core.common.util.ioDispatcher

/**
 * Terrarium tile bytes, from local storage if they are there and from Mapterhorn's XYZ endpoint if they are not.
 *
 * Plain per-tile requests rather than range reads into `planet.pmtiles`. The archive is one seekable channel, so its
 * tiles come back strictly one at a time, measured at ~300 ms each, which for a 25 km disc was the whole cost of a
 * coverage sweep. These are independent, Cloudflare-cached, and suspend rather than block, so the only limit is how
 * many we choose to have in flight.
 *
 * Anything fetched is written back to [store] when there is one, so the next run (or the next launch) pays nothing for
 * the same ground. [offline] are downloaded map regions' terrain, read after [store] and before the network but never
 * written: they belong to their regions.
 */
internal class MapterhornTiles(
    private val http: HttpClient,
    private val store: TerrainTileStore?,
    private val offline: List<RegionTerrain> = emptyList(),
    concurrency: Int = DEFAULT_CONCURRENCY,
) {
    private val gate = Semaphore(concurrency)

    /**
     * Raw Terrarium WebP for one tile, or null where the endpoint has no data (ocean, out of range). [fresh] skips the
     * stored copies and overwrites the cached one, for a stored tile that didn't decode. [networkAllowed] is asked once
     * a download slot is free, and a false answer throws instead of requesting. [onFailure] runs when the request
     * fails, while it still holds its slot.
     */
    suspend fun bytes(
        zoom: Int,
        x: Int,
        y: Int,
        fresh: Boolean = false,
        networkAllowed: () -> Boolean = { true },
        onFailure: () -> Unit = {},
    ): ByteArray? {
        val tile = TileIndex(zoom, x, y)
        val source = sourceFor(zoom)
        val stored = if (fresh) null else localBytes(zoom, x, y)
        return stored ?: download(zoom, x, y, networkAllowed, onFailure)?.also { writeLocal(source, tile, it) }
    }

    /** Whether any downloaded region was downloaded for ground inside [tile]. */
    fun regionCovers(tile: TileIndex): Boolean = offline.any { it.bounds.intersects(tile.bounds()) }

    /** The tile from local storage or a downloaded region, never the network. */
    suspend fun localBytes(zoom: Int, x: Int, y: Int): ByteArray? {
        val tile = TileIndex(zoom, x, y)
        return readLocal(sourceFor(zoom), tile) ?: offlineBytes(tile, tile)
    }

    /**
     * [tile] from a downloaded region whose bounds reach [needed], or null when none does. A region keeps every
     * low-zoom tile it touches, and one of those spans far more ground than the region, so a tile is only taken from a
     * region for ground that region was downloaded for.
     */
    suspend fun offlineBytes(tile: TileIndex, needed: TileIndex): ByteArray? {
        val holders = offline.filter { it.bounds.intersects(needed.bounds()) }
        if (holders.isEmpty()) return null
        val source = sourceFor(tile.zoom)
        return withContext(ioDispatcher) {
            holders.firstNotNullOfOrNull { region -> runCatching { region.store.readTile(source, tile) }.getOrNull() }
        }
    }

    /**
     * Only 404 means "no tile here" (ocean, or past the endpoint's deepest zoom), and only 404 is allowed to return
     * null, because null is cached as flat ground for the rest of the process. A throttled or failed request that
     * returned null would quietly turn a mountain into sea level, so it throws and the caller surfaces a failed
     * estimate instead.
     */
    private suspend fun download(
        zoom: Int,
        x: Int,
        y: Int,
        networkAllowed: () -> Boolean,
        onFailure: () -> Unit,
    ): ByteArray? = gate.withPermit {
        if (!networkAllowed()) throw NetworkSkipped(zoom, x, y)
        // Reported before the permit is released, so the tile it lets through already sees the failure.
        try {
            request(zoom, x, y)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            onFailure()
            throw e
        } catch (e: IOException) {
            onFailure()
            throw e
        }
    }

    private suspend fun request(zoom: Int, x: Int, y: Int): ByteArray? {
        val response = http.get(MapterhornEndpoints.tileUrl(zoom, x, y))
        return when {
            response.status.isSuccess() -> response.bodyAsBytes()
            response.status == HttpStatusCode.NotFound -> null
            else -> error("terrain tile $zoom/$x/$y: ${response.status}")
        }
    }

    /** Okio is blocking, so file access goes to IO rather than stalling a compute thread. */
    private suspend fun readLocal(source: TerrainSource, tile: TileIndex): ByteArray? {
        val local = store ?: return null
        return withContext(ioDispatcher) { runCatching { local.readTile(source, tile) }.getOrNull() }
    }

    private suspend fun writeLocal(source: TerrainSource, tile: TileIndex, webpBytes: ByteArray) {
        val local = store ?: return
        // A failed write is a slower next run, never a failed prediction.
        withContext(ioDispatcher) { runCatching { local.writeTile(source, tile, webpBytes) } }
    }

    /** The store splits tiles by tier, and the app's own terrain download writes them the same way. */
    private fun sourceFor(zoom: Int): TerrainSource =
        if (zoom > MapterhornEndpoints.GLOBAL_MAX_ZOOM) TerrainSource.REGIONAL else TerrainSource.GLOBAL

    private companion object {
        /**
         * In-flight requests. HTTP/2 multiplexes these over one connection and each is ~130 ms, so this is about how
         * much of the round-trip latency we hide, not about sockets.
         */
        const val DEFAULT_CONCURRENCY = 24
    }
}

/** A download not attempted because [MapterhornTiles.bytes]'s caller had already seen the network fail. */
internal class NetworkSkipped(zoom: Int, x: Int, y: Int) :
    IllegalStateException("terrain tile $zoom/$x/$y: network skipped after an earlier failure")
