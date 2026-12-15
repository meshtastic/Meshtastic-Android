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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.air_quality_index_aqi
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.iaq_level_range
import org.meshtastic.core.resources.iaq_level_range_open
import org.meshtastic.core.resources.indoor_air_quality_iaq
import org.meshtastic.core.resources.nox_index
import org.meshtastic.core.resources.voc_index

/** One band of an [IndexScale]: its name, the index values it covers and the fill its bar segment and legend use. */
@Immutable data class IndexBand(val label: StringResource, val range: IntRange, val color: Color)

/**
 * A banded index drawn as one gradient bar from 0 to [max], each band holding its color across its span. [title] names
 * the index in its legend.
 */
@Immutable
data class IndexScale(val title: StringResource, val bands: List<IndexBand>, val max: Int = INDEX_MAX) {

    /** Where [value] falls along the bar, from 0 to 1. */
    fun fraction(value: Int): Float = (value.toFloat() / max).coerceIn(0f, 1f)

    /** The band [value] falls in; a value past the last band's range reads as the last band. */
    fun bandOf(value: Int): IndexBand = bands.firstOrNull { value in it.range } ?: bands.last()

    /**
     * Gradient stops for the bar: each band is solid across its span and blends into the next over [BLEND] either side
     * of the edge, so a reading near an edge still reads as one band.
     */
    fun gradientStops(): List<Pair<Float, Color>> = bands.flatMap { band ->
        val start = fraction(band.range.first)
        val end = fraction(band.range.last)
        listOf((start + BLEND).coerceAtMost(end) to band.color, (end - BLEND).coerceAtLeast(start) to band.color)
    }

    companion object {
        const val INDEX_MAX = 500
        private const val BLEND = 0.02f

        /**
         * EPA's category fills, used only as bar and legend swatches; the category text keeps [PmAqiSeverity]'s tones.
         */
        val Aqi =
            IndexScale(
                Res.string.air_quality_index_aqi,
                PmAqiSeverity.entries.map { IndexBand(it.labelRes, it.range, it.fill) },
            )

        val Iaq =
            IndexScale(
                Res.string.indoor_air_quality_iaq,
                org.meshtastic.core.ui.component.Iaq.entries.map { IndexBand(it.label, it.range, it.color) },
            )

        val Voc = gasIndexScale(Res.string.voc_index, GasIndex.VOC)

        val Nox = gasIndexScale(Res.string.nox_index, GasIndex.NOX)

        private fun gasIndexScale(title: StringResource, index: GasIndex) = IndexScale(
            title,
            GasIndexSeverity.entries.map { IndexBand(it.labelRes, index.range(it), it.fill) },
        )
    }
}

/** [value] on [scale]'s gradient bar, marked with a dot in its band's color. */
@Composable
fun IndexBar(value: Int, scale: IndexScale, modifier: Modifier = Modifier) {
    val stops = remember(scale) { scale.gradientStops().toTypedArray() }
    val ring = MaterialTheme.colorScheme.surface
    val dot = scale.bandOf(value).color
    val fraction = scale.fraction(value)
    Canvas(modifier = modifier.fillMaxWidth().height(BAR_HEIGHT)) {
        val barHeight = size.height / 2
        val top = (size.height - barHeight) / 2
        drawRoundRect(
            brush = Brush.horizontalGradient(colorStops = stops),
            topLeft = Offset(0f, top),
            size = Size(size.width, barHeight),
            cornerRadius = CornerRadius(barHeight / 2),
        )
        val radius = size.height / 2
        val x = (fraction * size.width).coerceIn(radius, size.width - radius)
        drawCircle(ring, radius = radius, center = Offset(x, size.height / 2))
        drawCircle(dot, radius = radius * DOT_FRACTION, center = Offset(x, size.height / 2))
    }
}

/** Every band of [scale] with its swatch and range, as an index's legend lists them. */
@Composable
fun IndexLegend(scale: IndexScale, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        scale.bands.forEach { band ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.size(20.dp, 15.dp).clip(RoundedCornerShape(5.dp)).background(band.color))
                Spacer(modifier = Modifier.width(8.dp))
                val label = stringResource(band.label)
                Text(
                    text =
                    if (band.range.last == Int.MAX_VALUE) {
                        stringResource(Res.string.iaq_level_range_open, label, band.range.first)
                    } else {
                        stringResource(Res.string.iaq_level_range, label, band.range.first, band.range.last)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

/** [scale]'s legend in a dialog. */
@Composable
fun IndexLegendDialog(scale: IndexScale, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    MeshtasticDialog(
        onDismiss = onDismiss,
        dismissText = stringResource(Res.string.close),
        title = stringResource(scale.title),
        text = { IndexLegend(scale, modifier.verticalScroll(rememberScrollState())) },
    )
}

private val BAR_HEIGHT = 12.dp
private const val DOT_FRACTION = 0.7f
