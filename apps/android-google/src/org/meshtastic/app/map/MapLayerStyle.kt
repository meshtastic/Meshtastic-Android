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
package org.meshtastic.app.map

import co.touchlab.kermit.Logger
import com.google.maps.android.data.renderer.model.DataLayer
import com.google.maps.android.data.renderer.model.Feature
import com.google.maps.android.data.renderer.model.Geometry
import com.google.maps.android.data.renderer.model.LineStyle
import com.google.maps.android.data.renderer.model.MultiGeometry
import com.google.maps.android.data.renderer.model.PointGeometry
import com.google.maps.android.data.renderer.model.PointStyle
import com.google.maps.android.data.renderer.model.PolygonStyle
import org.meshtastic.feature.map.geojson.sanitizeImportedIconUrl
import org.meshtastic.feature.map.kml.ICON_URL_PROPERTY
import kotlin.math.roundToInt
import com.google.maps.android.data.renderer.model.Polygon as ModelPolygon

// simplestyle-spec fallbacks for imported GeoJSON overlays that omit these keys; tune here.
// 0.35 lets stacked contour bands read as a gradient.
private const val DEFAULT_GEOJSON_FILL_OPACITY = 0.35f
private const val DEFAULT_GEOJSON_STROKE_WIDTH = 2f

// rgb(r, g, b) has three parts; rgba() appends the alpha as a fourth.
private const val RGB_PARTS = 3

/**
 * Apply simplestyle-spec (https://github.com/mapbox/simplestyle-spec) properties to a parsed GeoJSON layer.
 *
 * The maps-utils GeoJSON mapper reads `fill`/`stroke`/`stroke-width`/`fill-opacity`/`stroke-opacity` itself, but
 * attaches no style at all to a feature carrying none of those keys — which is every Meshtastic Site Planner coverage
 * export that predates them, and leaves the opacity slider nothing to fade. So each feature's style is resolved here,
 * adding what the mapper does not cover: the legacy `color` fallback, `rgb()`/`rgba()` colors, `stroke-opacity` on
 * lines, a default fill opacity so stacked contour bands read as a gradient, and the imported `icon-url` it has no
 * marker styling for. Geometry is classified the way the mapper classifies it, except that a point without an
 * `icon-url` is left alone — the mapper styles no point at all, and there is nothing of ours to add.
 */
internal fun DataLayer.applySimpleStyleSpec(): DataLayer = copy(features = features.map { it.applySimpleStyleSpec() })

internal fun Feature.applySimpleStyleSpec(): Feature {
    val fill = cssColor("fill") ?: cssColor("color")
    val fillOpacity = stringProperty("fill-opacity")?.toFloatOrNull()
    val strokeOpacity = stringProperty("stroke-opacity")?.toFloatOrNull()
    val stroke =
        (cssColor("stroke") ?: cssColor("color"))?.let {
            if (strokeOpacity != null) ArgbColor.withAlpha(it, strokeOpacity) else it
        }
    val strokeWidth = stringProperty("stroke-width")?.toFloatOrNull() ?: DEFAULT_GEOJSON_STROKE_WIDTH
    return when {
        // A KML icon reaches us as the `icon-url` the converter writes; the mapper reads no icon property at all, and
        // sorts a MultiPoint into the line branch below, so without this the map loses the icons it has always drawn.
        geometry.isPointLike() ->
            stringProperty(ICON_URL_PROPERTY)?.let(::sanitizeImportedIconUrl)?.let {
                copy(style = PointStyle(iconUrl = it))
            } ?: this

        geometry.isPolygonal() ->
            copy(
                style =
                PolygonStyle(
                    fillColor = fill?.resolveFillAlpha(fillOpacity) ?: ArgbColor.TRANSPARENT,
                    strokeColor = stroke ?: ArgbColor.BLACK,
                    strokeWidth = strokeWidth,
                ),
            )

        else -> copy(style = LineStyle(color = stroke ?: ArgbColor.BLACK, width = strokeWidth))
    }
}

/**
 * The same layer with every feature's alpha scaled by [opacity].
 *
 * maps-utils draws an imported layer as ordinary map objects — polygons, polylines, markers — so unlike a tile overlay
 * there is nothing layer-wide to fade. Scaling rather than replacing the alpha keeps an import's own relative
 * transparency: a coverage export whose contour bands are already translucent stays a gradient as the layer fades.
 *
 * Points included: [PointStyle] carries an ARGB colour the renderer turns into marker alpha, so a point-only layer
 * would otherwise stay fully visible at 0%.
 */
internal fun DataLayer.scaledByOpacity(opacity: Float): DataLayer =
    if (opacity >= 1f) this else copy(features = features.map { it.scaledByOpacity(opacity) })

private fun Feature.scaledByOpacity(opacity: Float): Feature = when (val featureStyle = style) {
    is PolygonStyle ->
        copy(
            style =
            featureStyle.copy(
                fillColor = ArgbColor.scaleAlpha(featureStyle.fillColor, opacity),
                strokeColor = ArgbColor.scaleAlpha(featureStyle.strokeColor, opacity),
            ),
        )

    is LineStyle -> copy(style = featureStyle.copy(color = ArgbColor.scaleAlpha(featureStyle.color, opacity)))

    is PointStyle -> copy(style = featureStyle.copy(color = ArgbColor.scaleAlpha(featureStyle.color, opacity)))

    else -> this
}

/** Point or MultiPoint (a multi-geometry whose members are all points). */
private fun Geometry.isPointLike(): Boolean = this is PointGeometry ||
    (this is MultiGeometry && geometries.isNotEmpty() && geometries.all { it is PointGeometry })

/** Polygon or MultiPolygon — recursive, so a nested collection is classified the way the mapper classifies it. */
private fun Geometry.isPolygonal(): Boolean =
    this is ModelPolygon || (this is MultiGeometry && geometries.isNotEmpty() && geometries.all { it.isPolygonal() })

private fun Feature.stringProperty(key: String): String? = properties[key] as? String

private fun Feature.cssColor(key: String): Int? = stringProperty(key)?.let { parseCssColor(it) }

/**
 * Resolve a polygon fill's alpha: `fill-opacity` wins when present; otherwise keep any alpha the color already carries
 * (`rgba()`/`#RRGGBBAA`), falling back to [DEFAULT_GEOJSON_FILL_OPACITY] for opaque fills.
 */
private fun Int.resolveFillAlpha(fillOpacity: Float?): Int = when {
    fillOpacity != null -> ArgbColor.withAlpha(this, fillOpacity)
    ArgbColor.alpha(this) < ArgbColor.OPAQUE -> this
    else -> ArgbColor.withAlpha(this, DEFAULT_GEOJSON_FILL_OPACITY)
}

/** Parse a hex (`#RRGGBB`/`#RRGGBBAA`), `rgb()/rgba()`, or named color to an ARGB int; null if invalid. */
private fun parseCssColor(raw: String): Int? {
    val value = raw.trim()
    return try {
        if (value.startsWith("rgb", ignoreCase = true)) {
            val parts = value.substringAfter('(').substringBefore(')').split(',').map { it.trim() }
            if (parts.size < RGB_PARTS) return null
            val alpha =
                if (parts.size > RGB_PARTS) {
                    (parts[RGB_PARTS].toFloat() * ArgbColor.OPAQUE).roundToInt()
                } else {
                    ArgbColor.OPAQUE
                }
            ArgbColor.argb(alpha, parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
        } else {
            ArgbColor.parse(value)
        }
    } catch (e: IllegalArgumentException) {
        Logger.withTag("MapView").w(e) { "Unparseable GeoJSON color: $raw" }
        null
    }
}
