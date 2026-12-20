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
 * A zoom band's minor/index spacing, always in meters — [ContourIntervals.forZoom]'s `metric` flag only picks which
 * round-number family (meters vs. feet-converted-to-meters) generated the values.
 */
data class ContourIntervalBand(val minorMeters: Float, val indexMeters: Float)

/**
 * The zoom-banded contour interval table, ported verbatim from the sibling iOS app's `ContourGenerator.swift:38-58`
 * (`ContourIntervals.intervals(forZoom:metric:)`). `indexMeters` is always `5 × minorMeters` in every band; every 5th
 * minor line is an index line.
 */
object ContourIntervals {

    /** The band for [zoom], in meters, from the metric or the feet family. */
    fun forZoom(zoom: Int, metric: Boolean): ContourIntervalBand {
        val band = ZOOM_BANDS.firstOrNull { zoom <= it.maxZoom } ?: FINEST_BAND
        return if (metric) band.metric else feetBand(band.minorFeet)
    }

    private fun feetBand(minorFeet: Float): ContourIntervalBand {
        val minorMeters = minorFeet * FOOT_METERS
        return ContourIntervalBand(minorMeters, minorMeters * INDEX_MULTIPLIER)
    }

    /** Every minor-interval level up to [maxElevationMeters], for [ContourGenerator.generate]'s `levels` param. */
    fun levelsForZoom(zoom: Int, metric: Boolean, maxElevationMeters: Float): List<Float> {
        val minor = forZoom(zoom, metric).minorMeters
        if (minor <= 0f || maxElevationMeters <= 0f) return emptyList()
        val levelCount = (maxElevationMeters / minor).toInt()
        return (1..levelCount).map { it * minor }
    }

    /** Whether [elevationMeters] (assumed to be one of [levelsForZoom]'s own outputs) is an index line, not minor. */
    fun isIndexLevel(elevationMeters: Float, zoom: Int, metric: Boolean): Boolean {
        val band = forZoom(zoom, metric)
        if (band.indexMeters <= 0f) return false
        val steps = elevationMeters / band.indexMeters
        return kotlin.math.abs(steps - kotlin.math.round(steps)) < INDEX_LEVEL_TOLERANCE
    }

    private const val FOOT_METERS = 0.3048f
    private const val INDEX_MULTIPLIER = 5f
    private const val INDEX_LEVEL_TOLERANCE = 1e-3f
}

/** One row of the iOS table: the band for zooms up to [maxZoom], in meters and as a feet minor interval. */
private class ZoomBand(val maxZoom: Int, val metric: ContourIntervalBand, val minorFeet: Float)

private val REGIONAL_BAND = ZoomBand(maxZoom = 10, ContourIntervalBand(500f, 2_500f), minorFeet = 2_000f)
private val AREA_BAND = ZoomBand(maxZoom = 12, ContourIntervalBand(100f, 500f), minorFeet = 500f)
private val LOCAL_BAND = ZoomBand(maxZoom = 14, ContourIntervalBand(50f, 250f), minorFeet = 200f)
private val FINEST_BAND = ZoomBand(maxZoom = Int.MAX_VALUE, ContourIntervalBand(20f, 100f), minorFeet = 100f)
private val ZOOM_BANDS = listOf(REGIONAL_BAND, AREA_BAND, LOCAL_BAND)
