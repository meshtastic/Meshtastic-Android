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
@file:Suppress("MagicNumber")

package org.meshtastic.feature.xr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.formatString
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.util.toDistanceString
import org.meshtastic.core.model.util.toElevationString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_link_blocked
import org.meshtastic.core.resources.xr_link_clear
import org.meshtastic.core.resources.xr_link_details
import org.meshtastic.core.resources.xr_link_marginal
import org.meshtastic.core.resources.xr_link_title
import org.meshtastic.core.resources.xr_link_unknown
import org.meshtastic.core.resources.xr_relay_details
import org.meshtastic.core.resources.xr_relay_title
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Text is resolved in Compose so locale and the app's Units setting also apply to bitmap cards. */
internal data class LinkPanelText(
    val system: MeasurementSystem,
    val background: Int,
    val foreground: Int,
    val secondary: Int,
    val verdicts: List<String>,
    val linkTitle: String,
    val linkDetails: String,
    val relayTitle: String,
    val relayDetails: String,
) {
    fun distance(meters: Double): String = meters.roundToInt().toDistanceString(system)

    fun height(meters: Double): String = meters.roundToInt().toElevationString(system)
}

@Composable
internal fun linkPanelText(units: ContourUnits?): LinkPanelText = LinkPanelText(
    if (units == ContourUnits.Imperial) MeasurementSystem.IMPERIAL else MeasurementSystem.METRIC,
    MaterialTheme.colorScheme.surface.copy(alpha = 0.95f).toArgb(),
    MaterialTheme.colorScheme.onSurface.toArgb(),
    MaterialTheme.colorScheme.onSurfaceVariant.toArgb(),
    listOf(
        stringResource(Res.string.xr_link_clear),
        stringResource(Res.string.xr_link_marginal),
        stringResource(Res.string.xr_link_blocked),
        stringResource(Res.string.xr_link_unknown),
    ),
    stringResource(Res.string.xr_link_title),
    stringResource(Res.string.xr_link_details),
    stringResource(Res.string.xr_relay_title),
    stringResource(Res.string.xr_relay_details),
)

/** The relay's card: how many nodes it would reach, then each node with its verdict's dot. */
internal object RelayPanel {
    /** Pixel width of the card. */
    const val WIDTH = 760

    fun draw(plan: RelayPlan, mastMeters: Double, frequencyMHz: Double, labels: LinkPanelText): Bitmap {
        val rows = plan.links.sortedBy { it.second.verdict.ordinal }.take(MAX_ROWS)
        val width = WIDTH
        val height = 150 + rows.size * 52 + 24
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = labels.background }
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 36f, 36f, paint)
        val title =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labels.foreground
                typeface = Typeface.DEFAULT_BOLD
                textSize = 44f
            }
        canvas.drawFittedText(formatString(labels.relayTitle, plan.seen, plan.links.size), 36f, 70f, width - 72f, title)
        val sub =
            Paint(title).apply {
                typeface = Typeface.DEFAULT
                textSize = 30f
                color = labels.secondary
            }
        canvas.drawFittedText(
            formatString(labels.relayDetails, labels.height(mastMeters), NumberFormatter.format(frequencyMHz, 0)),
            36f,
            114f,
            width - 72f,
            sub,
        )
        val name =
            Paint(sub).apply {
                textSize = 34f
                color = labels.foreground
            }
        rows.forEachIndexed { i, (marker, profile) ->
            val y = 150f + i * 52f + 34f
            paint.color = verdictColor(profile.verdict).toArgb()
            canvas.drawCircle(56f, y - 11f, 13f, paint)
            canvas.drawFittedText(
                marker.node.shortName.ifBlank { NodeAddress.numToDefaultId(marker.node.id.toInt()) },
                88f,
                y,
                width - 320f,
                name,
            )
            val detail =
                if (profile.hasTerrain) {
                    labels.distance(profile.distanceMeters)
                } else {
                    labels.verdicts[LinkVerdict.Unknown.ordinal]
                }
            canvas.drawFittedText(detail, width - 220f, y, 184f, sub)
        }
        return bitmap
    }

    private const val MAX_ROWS = 8
}

/**
 * The link's side view, as a planner draws it: the ground, the line, the first Fresnel zone around it and where the
 * ground breaks into it, under the two names, the distance and the verdict. Height is stretched to fit, as such
 * profiles always are.
 */
internal object LinkPanel {
    const val WIDTH = 960
    const val HEIGHT = 480

    /** Pixel height of the card's smaller text, for sizing the card so it reads at the user's font scale. */
    const val SMALL_TEXT_PX = 30f

    fun draw(fromName: String, toName: String, profile: LinkProfile, labels: LinkPanelText): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = labels.background
        canvas.drawRoundRect(RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()), 36f, 36f, paint)
        canvas.drawHeader(fromName, toName, profile, labels)
        // Synthetic fallback ground cannot support a profile chart or clearance verdict.
        if (profile.hasTerrain) canvas.drawChart(profile, labels, paint)
        return bitmap
    }

    private fun Canvas.drawHeader(fromName: String, toName: String, profile: LinkProfile, labels: LinkPanelText) {
        val canvas = this

        val text =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labels.foreground
                typeface = Typeface.DEFAULT_BOLD
                textSize = 44f
            }
        canvas.drawFittedText(formatString(labels.linkTitle, fromName, toName), 36f, 70f, WIDTH / 2f - 72f, text)
        val sub =
            Paint(text).apply {
                typeface = Typeface.DEFAULT
                textSize = 30f
                color = labels.secondary
            }
        canvas.drawFittedText(
            formatString(
                labels.linkDetails,
                labels.distance(profile.distanceMeters),
                NumberFormatter.format(profile.frequencyMHz, 0),
            ),
            36f,
            112f,
            WIDTH - 72f,
            sub,
        )
        val verdict = profile.verdict
        val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = verdictColor(verdict).toArgb() }
        val label = labels.verdicts[verdict.ordinal]
        val badgeText =
            Paint(text).apply {
                textSize = 30f
                color = 0xFF111111.toInt()
            }
        val labelWidth = (WIDTH / 2f - 76f)
        badgeText.textSize *= min(1f, labelWidth / badgeText.measureText(label).coerceAtLeast(1f))
        val badgeWidth = badgeText.measureText(label) + 40f
        canvas.drawRoundRect(RectF(WIDTH - 36f - badgeWidth, 40f, WIDTH - 36f, 88f), 24f, 24f, badge)
        canvas.drawText(label, WIDTH - 16f - badgeWidth, 75f, badgeText)
    }

    private fun Canvas.drawChart(profile: LinkProfile, labels: LinkPanelText, paint: Paint) {
        val canvas = this
        // The chart: meters up the side, the link along the bottom.
        val left = 36f
        val right = WIDTH - 36f
        val top = 140f
        val bottom = HEIGHT - 36f
        val samples = profile.samples
        val low = samples.minOf { min(it.ground, it.line - it.radius) }
        val high = samples.maxOf { max(it.ground, it.line + it.radius) }
        val span = (high - low).coerceAtLeast(1.0)
        fun x(t: Double) = (left + (right - left) * t).toFloat()
        fun y(meters: Double) = (bottom - (bottom - top) * (meters - low) / span).toFloat()

        val zone = Path()
        samples.forEachIndexed { i, s ->
            if (i == 0) zone.moveTo(x(s.t), y(s.line + s.radius)) else zone.lineTo(x(s.t), y(s.line + s.radius))
        }
        samples.asReversed().forEach { s -> zone.lineTo(x(s.t), y(s.line - s.radius)) }
        zone.close()
        paint.color = 0x553FA9F5
        canvas.drawPath(zone, paint)

        val ground = Path()
        ground.moveTo(x(0.0), bottom)
        samples.forEach { ground.lineTo(x(it.t), y(it.ground)) }
        ground.lineTo(x(1.0), bottom)
        ground.close()
        paint.color = 0xFF6B5A43.toInt()
        canvas.drawPath(ground, paint)

        // Where the ground reaches into the zone, in the verdict's color, so the culprit stands out.
        val hit = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 8f }
        for (i in 0 until samples.size - 1) {
            val s = samples[i]
            if (s.verdict == LinkVerdict.Clear) continue
            hit.color = verdictColor(s.verdict).toArgb()
            canvas.drawLine(x(s.t), y(s.ground), x(samples[i + 1].t), y(samples[i + 1].ground), hit)
        }

        val line =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labels.foreground
                strokeWidth = 5f
            }
        canvas.drawLine(x(0.0), y(samples.first().line), x(1.0), y(samples.last().line), line)
    }
}

private fun Rgb.toArgb(): Int =
    (0xFF shl 24) or ((r * 255).toInt() shl 16) or ((g * 255).toInt() shl 8) or (b * 255).toInt()

/** Keep translations and user-assigned names inside their card rather than clipping adjacent labels. */
private fun Canvas.drawFittedText(text: String, x: Float, y: Float, width: Float, paint: Paint) {
    val fitted = Paint(paint)
    fitted.textSize *= min(1f, width / fitted.measureText(text).coerceAtLeast(1f))
    drawText(text, x, y, fitted)
}
