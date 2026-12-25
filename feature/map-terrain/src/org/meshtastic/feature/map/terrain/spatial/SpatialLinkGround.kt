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

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.ElevationTile
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log2

/** The ground under a link between two coordinates, read from elevation tiles along the great circle between them. */
object SpatialLinkGround {
    /** The point [t] of the way from [from] to [to], its longitude wrapped where the way crosses the antimeridian. */
    fun along(from: LatLon, to: LatLon, t: Double): LatLon {
        val distance = Geodesy.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        val bearing = Geodesy.bearingDegrees(from.latitude, from.longitude, to.latitude, to.longitude)
        val (latitude, longitude) = Geodesy.destination(from.latitude, from.longitude, bearing, distance * t)
        return LatLon(latitude, (longitude + HALF_TURN).mod(2 * HALF_TURN) - HALF_TURN)
    }

    /**
     * The zoom to read a link of [distanceMeters] near [latitude] at: the finest that keeps it within a dozen tiles,
     * and no finer than [finest].
     */
    fun zoom(distanceMeters: Double, latitude: Double, finest: Int): Int {
        val parallel = Geodesy.WEB_MERCATOR_EQUATOR_M * cos(latitude / DEGREES_PER_RADIAN).coerceAtLeast(MIN_COSINE)
        val fitting = floor(log2(MAX_TILES_ACROSS * parallel / distanceMeters.coerceAtLeast(1.0))).toInt()
        return fitting.coerceIn(0, finest)
    }

    /**
     * How many steps to read the link in, within a floor and a ceiling: two for each sample of a 256-pixel tile it
     * crosses, which is one for each sample of a 512-pixel tile.
     */
    fun steps(distanceMeters: Double, latitude: Double, zoom: Int): Int {
        val parallel = Geodesy.WEB_MERCATOR_EQUATOR_M * cos(latitude / DEGREES_PER_RADIAN).coerceAtLeast(MIN_COSINE)
        val sample = parallel / (TerrainSampling.TILE_SIZE * (1 shl zoom))
        return ceil(2 * distanceMeters / sample).toInt().coerceIn(MIN_STEPS, MAX_STEPS)
    }

    /**
     * The ground's height in meters at evenly spaced points from [from] to [to], ends included. Where [source] has no
     * tile the ground is sea, as it is for the rest of the map; a tile that cannot be read throws.
     */
    suspend fun heights(source: ElevationTileSource, from: LatLon, to: LatLon): List<Double> {
        val distance = Geodesy.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
        val middle = (from.latitude + to.latitude) / 2
        val zoom = zoom(distance, middle, minOf(source.finestDataZoom() ?: MAX_ZOOM, MAX_ZOOM))
        val steps = steps(distance, middle, zoom)
        val points = (0..steps).map { along(from, to, it.toDouble() / steps) }
        val wanted = points.map { tileOf(it, zoom) }.distinct()
        val tiles = coroutineScope {
            wanted.map { (x, y) -> async { (x to y) to source.elevationTile(zoom, x, y) } }.awaitAll().toMap()
        }
        return points.map { point -> tiles[tileOf(point, zoom)]?.let { heightAt(it, point, zoom) } ?: 0.0 }
    }

    /** The link from [from] to [to] at [frequencyMHz], checked over the ground [source] holds between them. */
    suspend fun profile(source: ElevationTileSource, from: LinkEnd, to: LinkEnd, frequencyMHz: Double): LinkProfile {
        val a = from.coordinate
        val b = to.coordinate
        val distance = Geodesy.distanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
        return linkProfile(LinkSpan(distance, from.mastMeters, to.mastMeters, frequencyMHz), heights(source, a, b))
    }

    private fun tileOf(point: LatLon, zoom: Int): Pair<Int, Int> =
        TerrainSampling.tilePixel(point.latitude, point.longitude, zoom, TerrainSampling.TILE_SIZE).let { it.x to it.y }

    private fun heightAt(tile: ElevationTile, point: LatLon, zoom: Int): Double {
        val at = TerrainSampling.tilePixel(point.latitude, point.longitude, zoom, tile.width)
        return TerrainSampling.sample(tile, at.px, at.py).toDouble()
    }

    /** Global elevation goes no finer than this. */
    private const val MAX_ZOOM = 12
    private const val MAX_TILES_ACROSS = 12.0
    private const val MIN_STEPS = 96
    private const val MAX_STEPS = 8192
    private const val MIN_COSINE = 0.01
    private const val DEGREES_PER_RADIAN = 57.29577951308232
    private const val HALF_TURN = 180.0
}
