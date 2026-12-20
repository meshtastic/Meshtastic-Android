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

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A decoded image as straight (non-premultiplied) ARGB, one packed `Int` per pixel, top row first. */
class RadarRaster(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width >= 0 && height >= 0 && argb.size == width * height) { "raster size" }
    }
}

/** A box in EPSG:3857 meters, y up. */
data class MercatorBox(val minX: Double, val minY: Double, val maxX: Double, val maxY: Double) {
    val width: Double
        get() = maxX - minX

    val height: Double
        get() = maxY - minY
}

/**
 * The radar cells across a box, for asking the server for one pixel per cell. [padded] is the box with [PADDING] cells
 * more on every side, so softening and scaling see past its edges.
 */
data class RadarCells(val columns: Int, val rows: Int, val padded: MercatorBox) {
    val requestWidth: Int
        get() = columns + 2 * PADDING

    val requestHeight: Int
        get() = rows + 2 * PADDING

    companion object {
        /** Cells asked for past the box on every side: as far as the smoothing reads from an edge pixel. */
        const val PADDING = 4

        /** One radar cell is 0.01 degrees of longitude: this many Web Mercator meters across. */
        const val CELL_METERS = SpatialWeatherRadar.MERCATOR_WORLD_HALF * 2 / 36_000

        private const val MIN_COS_LATITUDE = 0.01

        /**
         * The cells of [bounds] drawn at [outputWidth] by [outputHeight] pixels, or null when a pixel is already as big
         * as a cell and there are no squares to smooth.
         */
        fun of(bounds: MercatorBox, outputWidth: Int, outputHeight: Int): RadarCells? {
            // Cells are square in degrees, so in Mercator they are taller by 1 / cos(latitude).
            val middle = (bounds.minY + bounds.maxY) / 2
            val latitude = SpatialFrame.latitudeOfMercatorY((1 - middle / SpatialWeatherRadar.MERCATOR_WORLD_HALF) / 2)
            val cellHeight = CELL_METERS / max(cos(latitude * SpatialUnits.DEG), MIN_COS_LATITUDE)
            val columns = max(1, (bounds.width / CELL_METERS).roundToInt())
            val rows = max(1, (bounds.height / cellHeight).roundToInt())
            val empty = bounds.width <= 0.0 || bounds.height <= 0.0
            if (empty || columns >= outputWidth || rows >= outputHeight) return null
            val padX = bounds.width / columns * PADDING
            val padY = bounds.height / rows * PADDING
            return RadarCells(
                columns,
                rows,
                MercatorBox(bounds.minX - padX, bounds.minY - padY, bounds.maxX + padX, bounds.maxY + padY),
            )
        }
    }
}

/**
 * What to ask the radar server for: the box's cells, one pixel each, to draw smooth at [width] by [height], or on a
 * table wider than the drape's pixels ([cells] null) the box at the drape's size.
 */
data class RadarPlan(val url: String, val width: Int, val height: Int, val cells: RadarCells?) {
    /** The size of the image the server answers with. */
    val requestWidth: Int
        get() = cells?.requestWidth ?: width

    val requestHeight: Int
        get() = cells?.requestHeight ?: height
}

/** The last radar image fetched, with the box and five-minute period it is of. */
class SpatialWeatherRadarCache(val bounds: GeoBounds, val refreshPeriod: Long, val image: RadarRaster) {
    /** The image for this box in this period, if it is this one. */
    fun current(bounds: GeoBounds, refreshPeriod: Long): RadarRaster? = image.takeIf {
        this.bounds == bounds && this.refreshPeriod == refreshPeriod
    }

    /** What to leave up after a failed fetch: the last image, if it is of the same box and at most one period old. */
    fun fallback(bounds: GeoBounds, refreshPeriod: Long): RadarRaster? = image.takeIf {
        this.bounds == bounds && this.refreshPeriod >= refreshPeriod - 1
    }
}

/** What the clouds do after a failed fetch. */
sealed interface RadarRecovery {
    /** The last image is of this box and at most a period old: leave it up. */
    data class Keep(val image: RadarRaster) : RadarRecovery

    /** Nothing to leave up: try once more after [SpatialWeatherRadar.RETRY_DELAY]. */
    data object Retry : RadarRecovery

    /** Nothing to leave up and the retry failed too: clear, and wait for the next period. */
    data object Clear : RadarRecovery
}

/** The radar server answered with something other than the image asked for. */
class RadarUnavailableException(message: String) : IOException(message)

/**
 * NOAA's NEXRAD base reflectivity for the lower 48 states, as one image of the terrain's box laid out like its map
 * image, so the clouds use the terrain's own texture coordinates.
 */
object SpatialWeatherRadar {
    /** Half the width of the world in EPSG:3857 meters. */
    const val MERCATOR_WORLD_HALF = 20_037_508.342789244

    /** Longest edge of the drape in pixels. */
    const val TEXTURE_EDGE = 1024

    /** Drawn over the map, not instead of it. */
    const val OPACITY = 0.6f

    /** How often the radar is fetched again while it is shown. */
    val REFRESH_INTERVAL: Duration = 5.minutes
    val TIMEOUT: Duration = 15.seconds

    /** How long after a failed fetch that left nothing up to try once more. */
    val RETRY_DELAY: Duration = 30.seconds

    private const val ENDPOINT = "https://opengeo.ncep.noaa.gov/geoserver/conus/conus_bref_qcd/ows"
    private const val LAYER = "conus_bref_qcd"
    private const val MINIMUM_EDGE = 64.0
    private const val US = "US"
    private val LATITUDES = 24.0..50.0
    private val LONGITUDES = -125.0..-66.0

    /** The refresh period a time falls in; a new period is a new URL and a new fetch. */
    fun refreshPeriod(epochSeconds: Long): Long = epochSeconds.floorDiv(REFRESH_INTERVAL.inWholeSeconds)

    /** A box around the lower 48 states. It takes in parts of Canada and Mexico, so the country decides too. */
    fun covers(coordinate: LatLon): Boolean = coordinate.latitude in LATITUDES && coordinate.longitude in LONGITUDES

    /**
     * Offered only in the lower 48: a location in the box whose country is the US, or, with no location to go on, a
     * device set to the US.
     */
    fun isOffered(location: LatLon?, countryCode: String?, deviceCountry: String?): Boolean =
        if (location == null) deviceCountry == US else covers(location) && countryCode == US

    /** Whether there is a radar to fetch: turned on, offered, online, and the table itself inside the coverage. */
    fun shouldFetch(show: Boolean, offered: Boolean, networkAvailable: Boolean, center: LatLon): Boolean =
        show && offered && networkAvailable && covers(center)

    /** What a rebuild is keyed on: the terrain, the five-minute period and whether to fetch at all. */
    fun key(revision: Int, refreshPeriod: Long, fetch: Boolean): String = "$revision|$refreshPeriod|$fetch"

    /** After a failed fetch: keep the last image if it still fits, else retry once, else clear. */
    fun afterFailedFetch(
        cache: SpatialWeatherRadarCache?,
        bounds: GeoBounds,
        refreshPeriod: Long,
        retried: Boolean,
    ): RadarRecovery {
        val kept = cache?.fallback(bounds, refreshPeriod)
        return when {
            kept != null -> RadarRecovery.Keep(kept)
            retried -> RadarRecovery.Clear
            else -> RadarRecovery.Retry
        }
    }

    /** A box's bounds in the Mercator the terrain's texture is laid out in. */
    fun mercatorBounds(bounds: GeoBounds): MercatorBox = MercatorBox(
        minX = bounds.west / 180 * MERCATOR_WORLD_HALF,
        minY = MERCATOR_WORLD_HALF * (1 - 2 * SpatialFrame.mercatorY(bounds.south)),
        maxX = bounds.east / 180 * MERCATOR_WORLD_HALF,
        maxY = MERCATOR_WORLD_HALF * (1 - 2 * SpatialFrame.mercatorY(bounds.north)),
    )

    /** Pixel size for a box, width then height: the Mercator aspect ratio, longest edge [maxEdge]. */
    fun drapeSize(frame: SpatialFrame, maxEdge: Int = TEXTURE_EDGE): Pair<Int, Int> {
        val bounds = frame.bounds
        val lonFraction = (bounds.east - bounds.west) / FULL_TURN_DEGREES
        val latFraction = SpatialFrame.mercatorY(bounds.south) - SpatialFrame.mercatorY(bounds.north)
        val aspect = max(lonFraction, MIN_SPAN_FRACTION) / max(latFraction, MIN_SPAN_FRACTION)
        val width = if (aspect >= 1) maxEdge.toDouble() else maxEdge * aspect
        val height = if (aspect >= 1) maxEdge / aspect else maxEdge.toDouble()
        return max(MINIMUM_EDGE, width).roundToInt() to max(MINIMUM_EDGE, height).roundToInt()
    }

    /** One WMS GetMap of [bounds] at [width] by [height] pixels, transparent where there is no rain. */
    fun imageUrl(bounds: MercatorBox, width: Int, height: Int, refreshPeriod: Long): String {
        val box = listOf(bounds.minX, bounds.minY, bounds.maxX, bounds.maxY).joinToString(",") { it.toFixed2() }
        return "$ENDPOINT?SERVICE=WMS&VERSION=1.1.0&REQUEST=GetMap&LAYERS=$LAYER&STYLES=" +
            "&FORMAT=image/png&TRANSPARENT=true&SRS=EPSG:3857" +
            "&BBOX=$box&WIDTH=$width&HEIGHT=$height&period=$refreshPeriod"
    }

    /** The request for a terrain's box in a refresh period. */
    fun plan(frame: SpatialFrame, refreshPeriod: Long): RadarPlan {
        val (width, height) = drapeSize(frame)
        val bounds = mercatorBounds(frame.bounds)
        val cells = RadarCells.of(bounds, width, height)
        val url =
            if (cells != null) {
                imageUrl(cells.padded, cells.requestWidth, cells.requestHeight, refreshPeriod)
            } else {
                imageUrl(bounds, width, height, refreshPeriod)
            }
        return RadarPlan(url, width, height, cells)
    }

    /**
     * Fetches the plan's image and returns it at the drape's size. [decode] reads the PNG and [smooth] draws the plan's
     * cells smooth at a width and height. Anything but the image asked for throws, never a blank drape.
     */
    suspend fun fetch(
        plan: RadarPlan,
        client: HttpClient,
        decode: (ByteArray) -> RadarRaster?,
        smooth: (RadarRaster, RadarCells, Int, Int) -> RadarRaster?,
    ): RadarRaster {
        val bytes =
            withTimeoutOrNull(TIMEOUT) {
                val response = client.get(plan.url)
                if (!response.status.isSuccess()) unavailable("Radar status ${response.status}")
                response.bodyAsBytes()
            } ?: unavailable("Radar timed out")
        val image = decode(bytes) ?: unavailable("Radar answer is not an image")
        if (image.width != plan.requestWidth || image.height != plan.requestHeight) {
            unavailable("Radar image is ${image.width} by ${image.height}")
        }
        val cells = plan.cells ?: return image
        return smooth(image, cells, plan.width, plan.height) ?: unavailable("Radar cells could not be drawn")
    }
}

private fun unavailable(message: String): Nothing = throw RadarUnavailableException(message)

private fun Double.toFixed2(): String {
    val hundredths = (abs(this) * HUNDREDTHS_PER_UNIT).roundToLong()
    val sign = if (this < 0 && hundredths != 0L) "-" else ""
    return "$sign${hundredths / HUNDREDTHS_PER_UNIT}.${(hundredths % HUNDREDTHS_PER_UNIT).toString().padStart(2, '0')}"
}

private const val FULL_TURN_DEGREES = 360
private const val MIN_SPAN_FRACTION = 1e-9
private const val HUNDREDTHS_PER_UNIT = 100
