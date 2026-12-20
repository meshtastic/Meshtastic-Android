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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import kotlin.math.round

/** The downloaded regions as boxes a search scans one at a time, never the box round all of them. */
object DownloadedRegions {
    // Just short of 180, so the east edge stays in the last tile column.
    private const val EAST_EDGE = 179.999999

    /** [regions], each box crossing ±180 (west past east) cut into its two sides. */
    fun pieces(regions: List<GeoBounds>): List<GeoBounds> = regions.flatMap {
        if (it.west <= it.east) listOf(it) else listOf(it.copy(east = EAST_EDGE), it.copy(west = -EAST_EDGE))
    }

    /** The piece of [regions] holding [point]; null when none does. */
    fun holding(point: LatLon, regions: List<GeoBounds>): GeoBounds? = pieces(regions).firstOrNull {
        point.latitude in it.south..it.north && point.longitude in it.west..it.east
    }

    /** [LookoutSearch.summits] in each of [regions] on its own, each with its own tiles, merged highest first. */
    suspend fun summits(
        regions: List<GeoBounds>,
        source: ElevationTileSource,
        area: SpatialCircle? = null,
        count: Int = 20,
    ): List<LookoutSite> = pieces(regions)
        .flatMap { LookoutSearch.summits(it, source, area, count) }
        .sortedByDescending { it.elevation }
        .let(::spaced)
        .take(count)

    /** [LookoutSearch.headlands] in each of [regions] on its own, each with its own tiles, merged in region order. */
    suspend fun headlands(
        regions: List<GeoBounds>,
        source: ElevationTileSource,
        area: SpatialCircle? = null,
        count: Int = 20,
    ): List<LookoutSite> =
        pieces(regions).flatMap { LookoutSearch.headlands(it, source, area, count) }.let(::spaced).take(count)

    /**
     * [RooftopSites.search] in each of [regions] on its own: round [center] in the region holding it, else round each
     * region's middle. Rooftops merge tallest first; null with no regions.
     */
    suspend fun rooftops(
        regions: List<GeoBounds>,
        center: LatLon?,
        decode: suspend (GeoBounds, Int) -> List<CityFootprint>,
    ): RooftopSearch? {
        val pieces = pieces(regions)
        val holding = center?.let { holding(it, pieces) }
        val boxes =
            if (holding != null) {
                listOf(RooftopSites.searchBox(holding, center))
            } else {
                pieces.map { RooftopSites.searchBox(it) }
            }
        val results = boxes.map { RooftopSites.search(it, decode = decode) }
        if (results.isEmpty()) return null
        return RooftopSearch(
            results.flatMap { it.tallest }.distinct().sortedByDescending { it.heightMeters }.take(RooftopSites.COUNT),
            results.flatMap { it.neighbors }.distinct(),
        )
    }

    /** Each of [sites] in order unless an earlier one stands within the lookout spacing, either side of 180°. */
    internal fun spaced(sites: List<LookoutSite>): List<LookoutSite> {
        val kept = ArrayList<LookoutSite>()
        for (site in sites) {
            if (kept.none { LocalMeters(it.coordinate).of(nearest(site.coordinate, it.coordinate)).length < SPACING }) {
                kept += site
            }
        }
        return kept
    }

    // [point] moved by whole turns of longitude to the side of [origin] it is nearest.
    private fun nearest(point: LatLon, origin: LatLon): LatLon =
        point.copy(longitude = origin.longitude + wrappedDegrees(point.longitude - origin.longitude))

    /** [degrees] of longitude as the shortest signed angle, in -180..180. */
    fun wrappedDegrees(degrees: Double): Double = degrees - TURN * round(degrees / TURN)

    private const val TURN = 360.0
    private const val SPACING = LookoutSearch.SPACING_METERS
}
