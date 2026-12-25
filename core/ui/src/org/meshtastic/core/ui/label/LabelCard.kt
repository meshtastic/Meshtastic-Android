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

/** The card labeltastic lays out: 30 mm of feed on 50 mm wide stock, read across the head. */
internal const val CARD_LENGTH_MM = 30

/** 80 mm of feed on the same stock: the card again, read along the feed and scaled to the head. */
internal const val CARD_LONG_LENGTH_MM = 80
private const val CARD_BAND_DOTS = 40
private const val CARD_BAND_TEXT_SIZE = 24

/** The 48 mm head may sit off center on 50 mm stock, so ink keeps 2 mm from both edges. */
private const val CARD_MARGIN_DOTS = 16
private const val CARD_QR_INSET_DOTS = 4
private const val CARD_QR_GAP_DOTS = 8
private const val CARD_MARK_DOTS = 28
private const val CARD_MARK_GAP_DOTS = 8
private const val CARD_MIN_TEXT_SIZE = 12

/** A card's QR has the room for 3 dots per module, so a dense code is refused rather than printed finer. */
internal const val CARD_MIN_DOTS_PER_MODULE = 3

private const val CARD_SHORT_SIZE = 56
private const val CARD_SHORT_SIZE_WITH_FOOTER = 48
private const val CARD_SHORT_Y = 92
private const val CARD_LONG_SIZE = 24
private const val CARD_LONG_Y = 160
private const val CARD_LONG_WRAP_BELOW = 16
private const val CARD_LONG_WRAP_SIZE = 20
private const val CARD_LONG_WRAP_MIN = 13
private const val CARD_LONG_WRAP_Y = 157
private const val CARD_LINE_GAP = 2
private const val CARD_NODE_ID_SIZE = 20
private const val CARD_NODE_ID_Y = 208

/** With a footer, everything above it moves up to give it the bottom row. */
private const val CARD_FOOTER_LIFT = 20
private const val CARD_FOOTER_FIT_SIZE = 15
private const val CARD_FOOTER_SIZE = 16
private const val CARD_FOOTER_MIN_SIZE = 11
private const val CARD_FOOTER_Y = 214

private const val CARD_TITLE_SIZE = 44
private const val CARD_TITLE_Y = 90
private const val CARD_RADIO_SIZE = 22
private const val CARD_RADIO_Y = 152
private const val CARD_ACTION_SIZE = 18
private const val CARD_ACTION_Y = 210

/**
 * A card's canvas in reading orientation. The measures above are the 30 mm card's, 236 dots tall; [dots] scales one to
 * this card's height, so the 80 mm card is the same card 384 dots tall with the extra length in its text column.
 */
internal class CardSize private constructor(val width: Int, val height: Int, val acrossHead: Boolean) {
    fun dots(base: Int): Int = (base * height + BASE_HEIGHT / 2) / BASE_HEIGHT

    /** The square the QR is centered in: everything under the band less the inset top and bottom. */
    val qrSide: Int
        get() = height - dots(CARD_BAND_DOTS) - 2 * dots(CARD_QR_INSET_DOTS)

    companion object {
        private val BASE_HEIGHT = labelLengthDots(CARD_LENGTH_MM)

        /** The card for labels [lengthMm] long: the 80 mm one from that length up, else the 30 mm one. */
        fun of(lengthMm: Int): CardSize {
            val head = LabelPrinterModel.B1.headDots
            return if (lengthMm >= CARD_LONG_LENGTH_MM) {
                CardSize(width = labelLengthDots(CARD_LONG_LENGTH_MM), height = head, acrossHead = false)
            } else {
                CardSize(width = head, height = BASE_HEIGHT, acrossHead = true)
            }
        }
    }
}

/**
 * What every card shares, as labeltastic's `card_band` and `_card` place it: a black band across the top with the mark
 * in white at its left, the QR on the right under it, and a text column on the left.
 */
private class CardBuilder(val size: CardSize, qr: FittedQr, bandText: String, val type: LabelTypesetter) {
    val ops = mutableListOf<LabelOp>()
    val x = size.dots(CARD_MARGIN_DOTS)
    val width: Int

    init {
        val band = size.dots(CARD_BAND_DOTS)
        val mark = size.dots(CARD_MARK_DOTS)
        val markWidth = (MARK_UNITS_WIDE / MARK_UNITS_TALL * mark).roundToInt()
        ops +=
            LabelOp.Band(
                x = 0,
                y = 0,
                width = size.width,
                height = band,
                text = bandText,
                size = size.dots(CARD_BAND_TEXT_SIZE),
                // The words are centered on the card and stay clear of the mark.
                side = x + markWidth + size.dots(CARD_MARK_GAP_DOTS),
                condensed = false,
            )
        ops += LabelOp.Mark(right = x + markWidth, bottom = (band + mark) / 2, height = mark, white = true)
        val box = size.width - x - size.qrSide
        val inset = (size.qrSide - qr.modules.size * qr.dotsPerModule) / 2
        ops += LabelOp.Qr(qr.modules, box + inset, band + size.dots(CARD_QR_INSET_DOTS) + inset, qr.dotsPerModule)
        width = box - size.dots(CARD_QR_GAP_DOTS) - x
    }

    /** One line of the text column. [textSize], [yCenter] and [minSize] are the 30 mm card's. */
    fun line(text: String, textSize: Int, yCenter: Int, minSize: Int = CARD_MIN_TEXT_SIZE) {
        val fitted = type.fit(text, width, size.dots(textSize), size.dots(minSize))
        ops += LabelOp.Text(fitted.text, x, size.dots(yCenter), fitted.size)
    }

    fun layout() = LabelLayout(
        width = size.width,
        height = size.height,
        ops = ops,
        headDots = LabelPrinterModel.B1.headDots,
        acrossHead = size.acrossHead,
        inkToEdge = true,
    )
}

/**
 * A name tag as labeltastic's `render_card` lays it out for 50 x 30 mm labels: the band on top, the QR on the right,
 * and the short name, the long name and the node ID on the left. The long name wraps to two lines before it is cut.
 * [footers] are tried longest first for a line under the node ID.
 */
internal fun nameCardLayout(
    content: NameTagContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
    footers: List<String> = emptyList(),
    size: CardSize = CardSize.of(CARD_LENGTH_MM),
): LabelLayout {
    val card = CardBuilder(size, qr, bandText, LabelTypesetter(measurer))
    val short = cleanLabelText(content.shortName).ifEmpty { content.nodeId.takeLast(FALLBACK_SHORT_LENGTH).uppercase() }
    val long = cleanLabelText(content.longName).ifEmpty { "?" }
    val lift = if (footers.isEmpty()) 0 else CARD_FOOTER_LIFT
    card.line(short, if (footers.isEmpty()) CARD_SHORT_SIZE else CARD_SHORT_SIZE_WITH_FOOTER, CARD_SHORT_Y - lift / 2)
    card.longName(long, lift)
    card.line(content.nodeId, CARD_NODE_ID_SIZE, CARD_NODE_ID_Y - lift)
    if (footers.isNotEmpty()) {
        val fitSize = size.dots(CARD_FOOTER_FIT_SIZE)
        val footer = footers.firstOrNull { card.type.width(it, fitSize) <= card.width } ?: footers.last()
        card.line(footer, CARD_FOOTER_SIZE, CARD_FOOTER_Y, CARD_FOOTER_MIN_SIZE)
    }
    return card.layout()
}

private fun CardBuilder.longName(long: String, lift: Int) {
    val fitted = type.fit(long, width, size.dots(CARD_LONG_SIZE), size.dots(CARD_MIN_TEXT_SIZE))
    val wrapped =
        if (fitted.size < size.dots(CARD_LONG_WRAP_BELOW)) {
            type.wrapTwo(long, width, size.dots(CARD_LONG_WRAP_SIZE), size.dots(CARD_LONG_WRAP_MIN))
        } else {
            null
        }
    if (wrapped != null) {
        val middle = size.dots(CARD_LONG_WRAP_Y - lift)
        val half = (wrapped.size + size.dots(CARD_LINE_GAP)) / 2
        ops += LabelOp.Text(wrapped.lines[0], x, middle - half, wrapped.size)
        ops += LabelOp.Text(wrapped.lines[1], x, middle + half, wrapped.size)
    } else {
        ops += LabelOp.Text(fitted.text, x, size.dots(CARD_LONG_Y - lift), fitted.size)
    }
}

/** A channel set as labeltastic's `render_channel_card`: the name, the radio settings and what scanning does. */
internal fun channelCardLayout(
    content: ChannelLabelContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
    size: CardSize = CardSize.of(CARD_LENGTH_MM),
): LabelLayout {
    val card = CardBuilder(size, qr, bandText, LabelTypesetter(measurer))
    card.line(cleanLabelText(content.title), CARD_TITLE_SIZE, CARD_TITLE_Y)
    card.line(cleanLabelText(content.radio), CARD_RADIO_SIZE, CARD_RADIO_Y)
    card.line(content.action, CARD_ACTION_SIZE, CARD_ACTION_Y)
    return card.layout()
}
