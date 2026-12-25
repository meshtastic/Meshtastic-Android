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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

/**
 * A link seen from the side: the ground, the line between the antennas and the first Fresnel zone around it, with the
 * ground that reaches into the zone in its verdict's color. Heights run up the side and the link along the bottom, so
 * the caller gives it a height to fill.
 */
@Composable
fun LinkProfileChart(
    profile: LinkProfile,
    labels: LinkChartLabels,
    colors: LinkChartColors,
    modifier: Modifier = Modifier,
) {
    val samples = profile.samples
    val low = samples.minOf { min(it.ground, it.line - it.radius) }
    val high = samples.maxOf { max(it.ground, it.line + it.radius) }
    val style = MaterialTheme.typography.labelSmall
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier) {
        Text(labels.height(high), style = style, color = ink)
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            drawProfile(samples, low, (high - low).coerceAtLeast(1.0), colors)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(labels.height(low), style = style, color = ink)
            Text(labels.distance(profile.distanceMeters), style = style, color = ink)
        }
    }
}

/** The colors a link's side view is drawn in; [marginal] and [blocked] mark the ground that reaches into the zone. */
class LinkChartColors(val ground: Color, val zone: Color, val line: Color, val marginal: Color, val blocked: Color)

/** How the side view writes a height and a distance in meters, in the user's units. */
class LinkChartLabels(val height: (Double) -> String, val distance: (Double) -> String)

private fun DrawScope.drawProfile(samples: List<ProfileSample>, low: Double, span: Double, colors: LinkChartColors) {
    fun x(t: Double) = (size.width * t).toFloat()
    fun y(meters: Double) = (size.height * (1 - (meters - low) / span)).toFloat()
    val zone = Path()
    zone.moveTo(x(0.0), y(samples.first().line))
    samples.forEach { zone.lineTo(x(it.t), y(it.line + it.radius)) }
    samples.asReversed().forEach { zone.lineTo(x(it.t), y(it.line - it.radius)) }
    zone.close()
    drawPath(zone, colors.zone)

    val ground = Path()
    ground.moveTo(0f, size.height)
    samples.forEach { ground.lineTo(x(it.t), y(it.ground)) }
    ground.lineTo(size.width, size.height)
    ground.close()
    drawPath(ground, colors.ground)

    for (i in 0 until samples.size - 1) {
        val here = samples[i]
        val next = samples[i + 1]
        val color = if (here.verdict == LinkVerdict.Blocked) colors.blocked else colors.marginal
        if (here.verdict != LinkVerdict.Clear) {
            drawLine(color, Offset(x(here.t), y(here.ground)), Offset(x(next.t), y(next.ground)), HIT_STROKE.toPx())
        }
    }
    val from = Offset(0f, y(samples.first().line))
    drawLine(colors.line, from, Offset(size.width, y(samples.last().line)), LINE_STROKE.toPx())
}

private val HIT_STROKE = 3.dp
private val LINE_STROKE = 1.5.dp
