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
package org.meshtastic.core.ui.label

import org.meshtastic.core.ble.niimbot.LabelPrinterModel
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The diameter of the round die-cut label on 50 mm wide stock, which the sheet offers as a length. */
internal const val ROUND_LABEL_MM = 50

/** Ink keeps 1.25 mm inside the die cut. */
private const val ROUND_MARGIN_DOTS = 10
private const val ROUND_CAP_DOTS = 92
private const val ROUND_BAND_ROW_DOTS = 40
private const val ROUND_BAND_TEXT_SIZE = 24

/** The mark rides in the cap over the band's words. */
private const val ROUND_MARK_DOTS = 28
private const val ROUND_MARK_TOP = 18
private const val ROUND_MIN_TEXT_SIZE = 12
private const val ROUND_TITLE_SIZE = 40
private const val ROUND_TITLE_Y = 118
private const val ROUND_QR_TOP = 142

/** The square the QR is centered in, between the title and the two lines under it. */
internal const val ROUND_QR_SIDE = 188
private const val ROUND_MIDDLE_SIZE = 20
private const val ROUND_MIDDLE_Y = 342
private const val ROUND_BOTTOM_SIZE = 16
private const val ROUND_BOTTOM_Y = 366

/**
 * What every round label shares: a black cap across the top of the circle with the mark and the band's words low in it,
 * where the circle is wide enough for them, and the QR in the middle. Each line of text is centered and fitted to the
 * chord of the circle at its height.
 */
private class RoundBuilder(qr: FittedQr, bandText: String, val type: LabelTypesetter) {
    val ops = mutableListOf<LabelOp>()
    val width = LabelPrinterModel.B1.headDots
    val height = labelLengthDots(ROUND_LABEL_MM)
    val radius = ROUND_LABEL_MM * DOTS_PER_MM / 2 - ROUND_MARGIN_DOTS

    init {
        val rowTop = ROUND_CAP_DOTS - ROUND_BAND_ROW_DOTS
        val room = room(rowTop + ROUND_BAND_ROW_DOTS / 2, ROUND_BAND_TEXT_SIZE)
        ops += LabelOp.Band(0, 0, width, rowTop, text = "", size = ROUND_BAND_TEXT_SIZE, condensed = false)
        val markWidth = (MARK_UNITS_WIDE / MARK_UNITS_TALL * ROUND_MARK_DOTS).roundToInt()
        ops +=
            LabelOp.Mark(
                right = (width + markWidth) / 2,
                bottom = ROUND_MARK_TOP + ROUND_MARK_DOTS,
                height = ROUND_MARK_DOTS,
                white = true,
            )
        ops +=
            LabelOp.Band(
                x = 0,
                y = rowTop,
                width = width,
                height = ROUND_BAND_ROW_DOTS,
                text = bandText,
                size = ROUND_BAND_TEXT_SIZE,
                side = (width - room) / 2,
                condensed = false,
            )
        val inset = (ROUND_QR_SIDE - qr.modules.size * qr.dotsPerModule) / 2
        ops += LabelOp.Qr(qr.modules, (width - ROUND_QR_SIDE) / 2 + inset, ROUND_QR_TOP + inset, qr.dotsPerModule)
    }

    /** The width inside the circle of a line [size] tall centered at [yCenter]: the shorter of its two chords. */
    fun room(yCenter: Int, size: Int): Int {
        val reach = maxOf(abs(yCenter - size / 2 - height / 2), abs(yCenter + size / 2 - height / 2))
        return if (reach >= radius) 0 else 2 * sqrt((radius * radius - reach * reach).toFloat()).toInt()
    }

    fun line(text: String, size: Int, yCenter: Int) {
        val fitted = type.fit(text, room(yCenter, size), size, ROUND_MIN_TEXT_SIZE)
        val x = ((width - type.width(fitted.text, fitted.size)) / 2).roundToInt()
        ops += LabelOp.Text(fitted.text, x, yCenter, fitted.size)
    }

    fun layout() = LabelLayout(
        width = width,
        height = height,
        ops = ops,
        headDots = width,
        acrossHead = true,
        inkToEdge = true,
        clipRadius = radius,
    )

    private fun abs(value: Int) = if (value < 0) -value else value
}

/**
 * A name tag on a 50 mm round label: the short name over the QR, the long name and the node ID under it. The first of
 * [footers] that fits takes the node ID's line, as on the D110's labels.
 */
internal fun roundNameLayout(
    content: NameTagContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
    footers: List<String> = emptyList(),
): LabelLayout {
    val round = RoundBuilder(qr, bandText, LabelTypesetter(measurer))
    val short = cleanLabelText(content.shortName).ifEmpty { content.nodeId.takeLast(FALLBACK_SHORT_LENGTH).uppercase() }
    val bottomRoom = round.room(ROUND_BOTTOM_Y, ROUND_BOTTOM_SIZE)
    val bottom =
        footers.firstOrNull { round.type.width(it, ROUND_BOTTOM_SIZE) <= bottomRoom }
            ?: footers.lastOrNull()
            ?: content.nodeId
    round.line(short, ROUND_TITLE_SIZE, ROUND_TITLE_Y)
    round.line(cleanLabelText(content.longName).ifEmpty { "?" }, ROUND_MIDDLE_SIZE, ROUND_MIDDLE_Y)
    round.line(bottom, ROUND_BOTTOM_SIZE, ROUND_BOTTOM_Y)
    return round.layout()
}

/** A channel set on a 50 mm round label: its name over the QR, the radio settings and what scanning does under it. */
internal fun roundChannelLayout(
    content: ChannelLabelContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
): LabelLayout {
    val round = RoundBuilder(qr, bandText, LabelTypesetter(measurer))
    round.line(cleanLabelText(content.title), ROUND_TITLE_SIZE, ROUND_TITLE_Y)
    round.line(cleanLabelText(content.radio), ROUND_MIDDLE_SIZE, ROUND_MIDDLE_Y)
    round.line(content.action, ROUND_BOTTOM_SIZE, ROUND_BOTTOM_Y)
    return round.layout()
}
