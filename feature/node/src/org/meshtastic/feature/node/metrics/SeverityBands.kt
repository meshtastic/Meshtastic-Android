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
package org.meshtastic.feature.node.metrics

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.decoration.Decoration
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.Insets
import com.patrykandpatrick.vico.compose.common.Position
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.snr
import org.meshtastic.core.ui.component.Co2Severity
import org.meshtastic.core.ui.component.GasIndex
import org.meshtastic.core.ui.component.GasIndexSeverity
import org.meshtastic.core.ui.component.Iaq
import org.meshtastic.core.ui.component.PmAqiSeverity
import org.meshtastic.core.ui.component.Quality
import org.meshtastic.core.ui.component.minSnr

private const val BAND_ALPHA = 0.15f
private const val BAND_LINE_ALPHA = 0.6f
private const val LABEL_BACKGROUND_ALPHA = 0.7f
private val BAND_LINE_THICKNESS = 1.dp

/** A severity band covering values from [start] up to, but not including, [end]. */
internal data class SeverityBand(val start: Double, val end: Double, val color: Color, val label: String)

/** Bands from their starts in ascending order, each ending where the next begins. */
private fun bandsOf(starts: List<Triple<Number, Color, String>>): List<SeverityBand> =
    starts.mapIndexed { index, (start, color, label) ->
        val end = starts.getOrNull(index + 1)?.first?.toDouble() ?: Double.POSITIVE_INFINITY
        SeverityBand(start.toDouble(), end, color, label)
    }

@Composable
internal fun iaqBands(): List<SeverityBand> =
    bandsOf(Iaq.entries.map { Triple(it.range.first, it.color, stringResource(it.label)) })

@Composable
internal fun snrBands(snrLimit: Float): List<SeverityBand> {
    val snr = stringResource(Res.string.snr)
    return bandsOf(
        Quality.entries.mapNotNull { quality ->
            quality.minSnr(snrLimit)?.let { Triple(it, quality.color(), "$snr ${stringResource(quality.nameRes)}") }
        },
    )
}

/** The bands for an air quality chart that draws only [metric], or none when it has no defined limits. */
@Composable
internal fun airQualityBands(metric: AirQuality): List<SeverityBand> = when (metric) {
    AirQuality.AQI ->
        bandsOf(PmAqiSeverity.entries.map { Triple(it.range.first, it.fill, stringResource(it.labelRes)) })

    AirQuality.VOC -> gasIndexBands(GasIndex.VOC)

    AirQuality.NOX -> gasIndexBands(GasIndex.NOX)

    AirQuality.CO2 -> bandsOf(Co2Severity.entries.map { Triple(it.minPpm, it.color, it.label) })

    AirQuality.PM1_0,
    AirQuality.PM2_5,
    AirQuality.PM10,
    -> emptyList()
}

@Composable
private fun gasIndexBands(index: GasIndex): List<SeverityBand> =
    bandsOf(GasIndexSeverity.entries.map { Triple(index.range(it).first, it.fill, stringResource(it.labelRes)) })

/** The parts of [bands] inside an axis running from [minY] to [maxY]. */
internal fun visibleBands(bands: List<SeverityBand>, minY: Double, maxY: Double): List<SeverityBand> = bands
    .filter { it.end > minY && it.start < maxY }
    .map { it.copy(start = maxOf(it.start, minY), end = minOf(it.end, maxY)) }

/** Shades [bands] behind the lines on [axis], or with [filled] off, only rules a line at its start. */
@Composable
internal fun rememberSeverityBands(
    bands: List<SeverityBand>,
    axis: Axis.Position.Vertical,
    filled: Boolean = true,
): Decoration {
    val label =
        rememberTextComponent(
            style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            padding = Insets(horizontal = 4.dp),
            background = ShapeComponent(Fill(MaterialTheme.colorScheme.surface.copy(alpha = LABEL_BACKGROUND_ALPHA))),
        )
    return remember(bands, axis, filled, label) { SeverityBandDecoration(bands, axis, filled, label) }
}

private data class SeverityBandDecoration(
    val bands: List<SeverityBand>,
    val axis: Axis.Position.Vertical,
    val filled: Boolean,
    val label: TextComponent,
) : Decoration {
    override fun drawUnderLayers(context: CartesianDrawingContext) {
        with(context) {
            forEachBand { band, top, bottom ->
                if (filled) {
                    ShapeComponent(Fill(band.color.copy(alpha = BAND_ALPHA)))
                        .draw(context, layerBounds.left, top, layerBounds.right, bottom)
                }
                // A band cut off by the axis starts below it, so the bottom edge is no limit.
                if (bottom < layerBounds.bottom) {
                    ShapeComponent(Fill(band.color.copy(alpha = BAND_LINE_ALPHA)))
                        .draw(context, layerBounds.left, bottom - BAND_LINE_THICKNESS.pixels, layerBounds.right, bottom)
                }
            }
        }
    }

    // The grid is drawn after decorations, so names go on top of it to stay readable.
    override fun drawOverLayers(context: CartesianDrawingContext) {
        with(context) {
            val atStart = axis == Axis.Position.Vertical.Start
            forEachBand { band, top, bottom ->
                // A band too thin for its name goes unlabeled rather than running into its neighbor.
                if (bottom - top >= label.getHeight(context, band.label)) {
                    label.draw(
                        context = context,
                        text = band.label,
                        x = if (atStart == isLtr) layerBounds.left else layerBounds.right,
                        y = bottom,
                        horizontalPosition = if (atStart) Position.Horizontal.End else Position.Horizontal.Start,
                        verticalPosition = Position.Vertical.Top,
                        maxWidth = layerBounds.width.toInt(),
                    )
                }
            }
        }
    }

    private fun CartesianDrawingContext.forEachBand(draw: (SeverityBand, top: Float, bottom: Float) -> Unit) {
        val range = ranges.getYRange(axis)
        fun canvasY(y: Double) = layerBounds.bottom - ((y - range.minY) / range.length).toFloat() * layerBounds.height
        visibleBands(bands, range.minY, range.maxY).forEach { draw(it, canvasY(it.end), canvasY(it.start)) }
    }
}
