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
package org.meshtastic.feature.coverage

import org.meshtastic.feature.map.kml.jsonString
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Turns a [CoverageGrid] into filled iso-bands ("signal ≥ X dBm" polygons) as GeoJSON.
 *
 * This is the shape a map can actually draw coverage with, and the shape the hosted Site Planner exports. Emitting the
 * sample points instead produces a swarm of markers that the map clusters, which is what the first version did.
 *
 * Bands do not overlap: nested fills would paint over each other and hide the chosen colors, and a single overlay
 * transparency is only meaningful when each pixel is painted once. See [bandPolygons].
 */
internal fun CoverageGrid.bands(floors: List<Double>): List<CoverageBand> {
    val bands = floors.zip(bandPolygons(floors)) { floor, polygons -> CoverageBand(floor, polygons) }
    return bands.filter { it.polygons.isNotEmpty() }
}

/** One iso-band, labeled by the weakest signal it contains. */
internal class CoverageBand(val thresholdDbm: Double, val polygons: List<CoveragePolygon>)

/**
 * The coverage as GeoJSON polygons with simplestyle-spec fills: what the map draws as a layer.
 *
 * Bands run from the receiver's sensitivity upward, so the outermost polygon is "a node here can hear this site at all"
 * and the inner ones are progressively stronger signal.
 */
fun CoverageGrid.toGeoJson(style: CoverageStyle = CoverageStyle(), bandCount: Int = DEFAULT_BANDS): String {
    val step = (style.maxDbm - style.minDbm) / bandCount
    // The strongest band is open-ended: a cell above the picker's ceiling is still coverage, and
    // dropping it would punch a hole through the middle of the plot.
    val floors = (0 until bandCount).map { index -> style.minDbm + step * index }

    val features =
        bands(floors)
            .map { band ->
                // Spread across the band INDEX, not its lower bound. Coloring a band by where its
                // floor sits samples the last one at 5/6, so the palette's brightest end never appears.
                val index = ((band.thresholdDbm - style.minDbm) / step).roundToInt()
                val t = (index.toDouble() / (bandCount - 1).coerceAtLeast(1)).coerceIn(0.0, 1.0)
                val color = style.palette.colorAt(t)
                // GeoJSON MultiPolygon nests coordinates[polygon][ring][position]. Emitting the rings
                // one level flatter makes a Polygon-with-holes wearing a MultiPolygon label, which MapLibre
                // silently drops - the layer is added and nothing draws.
                val polygons =
                    band.polygons.joinToString(",") { polygon ->
                        "[" +
                            polygon.joinToString(",") { ring ->
                                "[" +
                                    ring.joinToString(",") { (lon, lat) ->
                                        "[${lon.toCoordinate()},${lat.toCoordinate()}]"
                                    } +
                                    "]"
                            } +
                            "]"
                    }
                """    {"type":"Feature","geometry":{"type":"MultiPolygon","coordinates":[$polygons]},""" +
                    """"properties":{"title":"\u2265 ${band.thresholdDbm.toFixed1()} dBm",""" +
                    """"dbm":${band.thresholdDbm.toFixed1()},"fill":"$color",""" +
                    """"fill-opacity":${style.opacity.toFixed1()},""" +
                    """"stroke":"$color","stroke-opacity":0.0,"stroke-width":0}}"""
            }
            .joinToString(",\n")

    if (features.isEmpty()) return EMPTY_FEATURE_COLLECTION

    return """{
  "type": "FeatureCollection",
  "properties": {"generator": "meshtastic-kp1812", "name": ${site.name.jsonString()}, "model": "ITU-R P.1812",
    "palette": "${style.palette.key}", "min_dbm": ${style.minDbm.toFixed1()}, "max_dbm": ${style.maxDbm.toFixed1()},
    "$SITE_LATITUDE_KEY": ${site.latitude.toCoordinate()}, "$SITE_LONGITUDE_KEY": ${site.longitude.toCoordinate()},
    "$SITE_RADIUS_KM_KEY": ${site.radiusKm.toFixed1()}},
  "features": [
$features
  ]
}
"""
}

private const val DEFAULT_BANDS = 6

/** Root properties naming the transmitter and how far coverage was computed, for readers that shade the rest. */
internal const val SITE_LATITUDE_KEY = "latitude"
internal const val SITE_LONGITUDE_KEY = "longitude"
internal const val SITE_RADIUS_KM_KEY = "radius_km"
private const val EMPTY_FEATURE_COLLECTION =
    """{"type":"FeatureCollection","properties":{"generator":"meshtastic-kp1812"},"features":[]}"""

/** One decimal place, without `String.format`, which is JVM-only and does not exist on Kotlin/Native or wasm. */
internal fun Double.toFixed1(): String {
    val scaled = (this * TENTHS).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val magnitude = abs(scaled)
    return "$sign${magnitude / TENTHS}.${magnitude % TENTHS}"
}

private const val TENTHS = 10

/**
 * A coordinate at six decimal places, about 10 cm, with trailing zeros dropped.
 *
 * RFC 7946 section 11.2: more precision than the data has nearly doubles a polygon-heavy document, and every reader of
 * this layer holds the whole text in memory.
 */
internal fun Double.toCoordinate(): String {
    val scaled = (this * MICRODEGREES).roundToLong()
    val sign = if (scaled < 0) "-" else ""
    val magnitude = abs(scaled)
    val fraction = (magnitude % MICRODEGREES).toString().padStart(COORDINATE_DECIMALS, '0').trimEnd('0')
    return if (fraction.isEmpty()) "$sign${magnitude / MICRODEGREES}" else "$sign${magnitude / MICRODEGREES}.$fraction"
}

private const val COORDINATE_DECIMALS = 6
private const val MICRODEGREES = 1_000_000
