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
import org.meshtastic.feature.map.terrain.spatial.LinkProfile
import org.meshtastic.feature.map.terrain.spatial.LinkVerdict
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
        val links = plan.links.map { it.first to it.second.profile }
        val rows = links.sortedBy { it.second.verdict.ordinal }.take(MAX_ROWS)
        val width = WIDTH
        val height = CardLayout.ROWS_TOP + rows.size * CardLayout.ROW_HEIGHT + CardLayout.BOTTOM_PADDING
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = labels.background }
        canvas.drawRoundRect(
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            CardLayout.CORNER,
            CardLayout.CORNER,
            paint,
        )
        val title =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labels.foreground
                typeface = Typeface.DEFAULT_BOLD
                textSize = CardLayout.TITLE_TEXT
            }
        canvas.drawFittedText(
            formatString(labels.relayTitle, plan.seen, plan.links.size),
            CardLayout.MARGIN,
            CardLayout.TITLE_BASELINE,
            width - 2 * CardLayout.MARGIN,
            title,
        )
        val sub =
            Paint(title).apply {
                typeface = Typeface.DEFAULT
                textSize = SMALL_TEXT
                color = labels.secondary
            }
        canvas.drawFittedText(
            formatString(labels.relayDetails, labels.height(mastMeters), NumberFormatter.format(frequencyMHz, 0)),
            CardLayout.MARGIN,
            CardLayout.RELAY_DETAILS_BASELINE,
            width - 2 * CardLayout.MARGIN,
            sub,
        )
        val name =
            Paint(sub).apply {
                textSize = CardLayout.NAME_TEXT
                color = labels.foreground
            }
        canvas.drawRows(rows, labels, paint, name, sub)
        return bitmap
    }

    private const val MAX_ROWS = 8

    private fun Canvas.drawRows(
        rows: List<Pair<NodeMarker, LinkProfile>>,
        labels: LinkPanelText,
        paint: Paint,
        name: Paint,
        sub: Paint,
    ) {
        val canvas = this
        val width = WIDTH
        rows.forEachIndexed { i, (marker, profile) ->
            val y = (CardLayout.ROWS_TOP + i * CardLayout.ROW_HEIGHT).toFloat() + CardLayout.ROW_BASELINE
            paint.color = verdictColor(profile.verdict).toArgb()
            canvas.drawCircle(CardLayout.DOT_X, y - CardLayout.DOT_RISE, CardLayout.DOT_RADIUS, paint)
            canvas.drawFittedText(
                marker.node.shortName.ifBlank { NodeAddress.numToDefaultId(marker.node.id.toInt()) },
                CardLayout.NAME_X,
                y,
                width - CardLayout.NAME_RESERVE,
                name,
            )
            val detail =
                if (profile.hasTerrain) {
                    labels.distance(profile.distanceMeters)
                } else {
                    labels.verdicts[LinkVerdict.Unknown.ordinal]
                }
            canvas.drawFittedText(detail, width - CardLayout.DETAIL_INSET, y, CardLayout.DETAIL_WIDTH, sub)
        }
    }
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
    const val SMALL_TEXT_PX = SMALL_TEXT

    fun draw(fromName: String, toName: String, profile: LinkProfile, labels: LinkPanelText): Bitmap {
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = labels.background
        canvas.drawRoundRect(
            RectF(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat()),
            CardLayout.CORNER,
            CardLayout.CORNER,
            paint,
        )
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
                textSize = CardLayout.TITLE_TEXT
            }
        canvas.drawFittedText(
            formatString(labels.linkTitle, fromName, toName),
            CardLayout.MARGIN,
            CardLayout.TITLE_BASELINE,
            WIDTH / 2f - 2 * CardLayout.MARGIN,
            text,
        )
        val sub =
            Paint(text).apply {
                typeface = Typeface.DEFAULT
                textSize = SMALL_TEXT
                color = labels.secondary
            }
        canvas.drawFittedText(
            formatString(
                labels.linkDetails,
                labels.distance(profile.distanceMeters),
                NumberFormatter.format(profile.frequencyMHz, 0),
            ),
            CardLayout.MARGIN,
            CardLayout.LINK_DETAILS_BASELINE,
            WIDTH - 2 * CardLayout.MARGIN,
            sub,
        )
        val verdict = profile.verdict
        val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = verdictColor(verdict).toArgb() }
        val label = labels.verdicts[verdict.ordinal]
        val badgeText =
            Paint(text).apply {
                textSize = SMALL_TEXT
                color = CardLayout.BADGE_TEXT_COLOR.toInt()
            }
        val labelWidth = (WIDTH / 2f - CardLayout.BADGE_RESERVE)
        badgeText.textSize *= min(1f, labelWidth / badgeText.measureText(label).coerceAtLeast(1f))
        val badgeWidth = badgeText.measureText(label) + CardLayout.BADGE_PADDING
        val badgeRight = WIDTH - CardLayout.MARGIN
        canvas.drawRoundRect(
            RectF(badgeRight - badgeWidth, CardLayout.BADGE_TOP, badgeRight, CardLayout.BADGE_BOTTOM),
            CardLayout.BADGE_CORNER,
            CardLayout.BADGE_CORNER,
            badge,
        )
        canvas.drawText(label, WIDTH - CardLayout.BADGE_TEXT_INSET - badgeWidth, CardLayout.BADGE_BASELINE, badgeText)
    }

    private fun Canvas.drawChart(profile: LinkProfile, labels: LinkPanelText, paint: Paint) {
        val canvas = this
        // The chart: meters up the side, the link along the bottom.
        val left = CardLayout.MARGIN
        val right = WIDTH - CardLayout.MARGIN
        val top = CardLayout.CHART_TOP
        val bottom = HEIGHT - CardLayout.MARGIN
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
        paint.color = CardLayout.ZONE_COLOR
        canvas.drawPath(zone, paint)

        val ground = Path()
        ground.moveTo(x(0.0), bottom)
        samples.forEach { ground.lineTo(x(it.t), y(it.ground)) }
        ground.lineTo(x(1.0), bottom)
        ground.close()
        paint.color = CardLayout.GROUND_COLOR.toInt()
        canvas.drawPath(ground, paint)

        // Where the ground reaches into the zone, in the verdict's color, so the culprit stands out.
        val hit = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = CardLayout.HIT_STROKE }
        for (i in 0 until samples.size - 1) {
            val s = samples[i]
            if (s.verdict == LinkVerdict.Clear) continue
            hit.color = verdictColor(s.verdict).toArgb()
            canvas.drawLine(x(s.t), y(s.ground), x(samples[i + 1].t), y(samples[i + 1].ground), hit)
        }

        val line =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = labels.foreground
                strokeWidth = CardLayout.LINE_STROKE
            }
        canvas.drawLine(x(0.0), y(samples.first().line), x(1.0), y(samples.last().line), line)
    }
}

private fun Rgb.toArgb(): Int = (CardLayout.OPAQUE shl CardLayout.ALPHA_SHIFT) or
    ((r * CardLayout.CHANNEL_MAX).toInt() shl CardLayout.RED_SHIFT) or
    ((g * CardLayout.CHANNEL_MAX).toInt() shl CardLayout.GREEN_SHIFT) or
    (b * CardLayout.CHANNEL_MAX).toInt()

/** Keep translations and user-assigned names inside their card rather than clipping adjacent labels. */
private fun Canvas.drawFittedText(text: String, x: Float, y: Float, width: Float, paint: Paint) {
    val fitted = Paint(paint)
    fitted.textSize *= min(1f, width / fitted.measureText(text).coerceAtLeast(1f))
    drawText(text, x, y, fitted)
}

private const val SMALL_TEXT = 30f

/** The cards' bitmap layout, in pixels. */
private object CardLayout {
    const val MARGIN = 36f
    const val CORNER = 36f
    const val TITLE_TEXT = 44f
    const val NAME_TEXT = 34f
    const val TITLE_BASELINE = 70f
    const val RELAY_DETAILS_BASELINE = 114f
    const val LINK_DETAILS_BASELINE = 112f
    const val ROWS_TOP = 150
    const val ROW_HEIGHT = 52
    const val BOTTOM_PADDING = 24
    const val ROW_BASELINE = 34f
    const val DOT_X = 56f
    const val DOT_RISE = 11f
    const val DOT_RADIUS = 13f
    const val NAME_X = 88f
    const val NAME_RESERVE = 320f
    const val DETAIL_INSET = 220f
    const val DETAIL_WIDTH = 184f
    const val BADGE_RESERVE = 76f
    const val BADGE_PADDING = 40f
    const val BADGE_TOP = 40f
    const val BADGE_BOTTOM = 88f
    const val BADGE_CORNER = 24f
    const val BADGE_TEXT_INSET = 16f
    const val BADGE_BASELINE = 75f
    const val BADGE_TEXT_COLOR = 0xFF111111
    const val CHART_TOP = 140f
    const val ZONE_COLOR = 0x553FA9F5
    const val GROUND_COLOR = 0xFF6B5A43
    const val HIT_STROKE = 8f
    const val LINE_STROKE = 5f
    const val OPAQUE = 0xFF
    const val CHANNEL_MAX = 255
    const val ALPHA_SHIFT = 24
    const val RED_SHIFT = 16
    const val GREEN_SHIFT = 8
}
