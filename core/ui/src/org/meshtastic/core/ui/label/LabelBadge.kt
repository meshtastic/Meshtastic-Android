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

import org.meshtastic.core.ble.niimbot.NiimbotModel
import kotlin.math.roundToInt

/** 70 mm of feed on 50 mm wide stock: labeltastic's badge, a stick-on name tag read along the feed. */
internal const val BADGE_LENGTH_MM = 70

/** A badge's contact code has the room for 4 dots per module, so a long name is cut in the QR to keep them. */
internal const val BADGE_MIN_DOTS_PER_MODULE = 4

/** The 48 mm head may sit off center on 50 mm stock, so ink keeps 2 mm from both ends and 1 mm from both edges. */
private const val BADGE_END_DOTS = 16
private const val BADGE_EDGE_DOTS = 8
private const val BADGE_RADIUS_DOTS = 14

/** Black kept on each side of the words in the band and the strip. */
private const val BADGE_PAD_DOTS = 12
private const val BADGE_WHITE_MIN_SIZE = 12

private const val BADGE_BAND_DOTS = 84
private const val BADGE_HEADLINE_SIZE = 46
private const val BADGE_HEADLINE_Y = 30
private const val BADGE_SUBLINE_SIZE = 26
private const val BADGE_SUBLINE_Y = 66

/** The row under the band, for one line the full width of the badge. */
private const val BADGE_TOP_LINE_DOTS = 50
private const val BADGE_TOP_LINE_SIZE = 42
private const val BADGE_TOP_LINE_MIN_SIZE = 18
private const val BADGE_TOP_LINE_DROP = 2

private const val BADGE_STRIP_DOTS = 38
private const val BADGE_STRIP_TEXT_SIZE = 28
private const val BADGE_MARK_DOTS = 22
private const val BADGE_MARK_GAP_DOTS = 12

private const val BADGE_QR_INSET_DOTS = 4
private const val BADGE_QR_GAP_DOTS = 12
private const val BADGE_LINE_GAP = 4
private const val BADGE_BLOCK_GAP = 10
private const val BADGE_HOW_FIT_SIZE = 16

/** The square the QR is centered in: what the band, the row under it and the strip leave, less the inset. */
internal val BADGE_QR_SIDE =
    NiimbotModel.B1.headDots -
        2 * BADGE_EDGE_DOTS -
        BADGE_BAND_DOTS -
        BADGE_TOP_LINE_DOTS -
        BADGE_STRIP_DOTS -
        2 * BADGE_QR_INSET_DOTS

/**
 * How a line beside the QR is sized: from [start] down to [wrapMin] on one line, or on two from [wrapStart] rather than
 * on one smaller than [wrapBelow].
 */
private class BadgeLine(val start: Int, val wrapBelow: Int, val wrapStart: Int, val wrapMin: Int)

private val BADGE_SHORT_NAME = BadgeLine(start = 110, wrapBelow = 44, wrapStart = 64, wrapMin = 40)
private val BADGE_CONNECT_SHORT_NAME = BadgeLine(start = 96, wrapBelow = 40, wrapStart = 56, wrapMin = 36)
private val BADGE_HOW = BadgeLine(start = 20, wrapBelow = 0, wrapStart = 20, wrapMin = 12)
private val BADGE_TITLE = BadgeLine(start = 72, wrapBelow = 32, wrapStart = 44, wrapMin = 22)

/**
 * What every badge shares, as labeltastic's `_Badge` places it: a rounded band across the top with the band's first
 * word large over the rest of it, [topLine] the full width under the band, a rounded strip along the bottom with
 * [strip] and the mark in white, and the QR at the right of what is left. The column beside the QR is for the big name.
 */
private class BadgeBuilder(
    val width: Int,
    qr: FittedQr,
    bandText: String,
    topLine: String,
    strip: String,
    val type: LabelTypesetter,
) {
    val ops = mutableListOf<LabelOp>()
    private val left = BADGE_END_DOTS
    private val fullRoom = width - 2 * BADGE_END_DOTS
    private val bandBottom = BADGE_EDGE_DOTS + BADGE_BAND_DOTS
    private val bodyTop = bandBottom + BADGE_TOP_LINE_DOTS
    private val stripTop = NiimbotModel.B1.headDots - BADGE_EDGE_DOTS - BADGE_STRIP_DOTS

    /** The width of the column beside the QR. */
    val room: Int

    init {
        val innerRoom = fullRoom - 2 * BADGE_PAD_DOTS
        ops += LabelOp.Block(left, BADGE_EDGE_DOTS, fullRoom, BADGE_BAND_DOTS, BADGE_RADIUS_DOTS)
        bandWords(bandText, innerRoom)

        ops += LabelOp.Block(left, stripTop, fullRoom, BADGE_STRIP_DOTS, BADGE_RADIUS_DOTS)
        val stripY = stripTop + BADGE_STRIP_DOTS / 2
        val markWidth = (MARK_UNITS_WIDE / MARK_UNITS_TALL * BADGE_MARK_DOTS).roundToInt()
        ops +=
            LabelOp.Mark(
                right = left + fullRoom - BADGE_PAD_DOTS,
                bottom = stripY - BADGE_MARK_DOTS / 2 + BADGE_MARK_DOTS,
                height = BADGE_MARK_DOTS,
                white = true,
            )
        val stripRoom = innerRoom - markWidth - BADGE_MARK_GAP_DOTS
        val stripText = type.fit(strip, stripRoom, BADGE_STRIP_TEXT_SIZE, BADGE_WHITE_MIN_SIZE)
        ops += LabelOp.Text(stripText.text, left + BADGE_PAD_DOTS, stripY, stripText.size, white = true)

        val top = type.fit(topLine, fullRoom, BADGE_TOP_LINE_SIZE, BADGE_TOP_LINE_MIN_SIZE)
        centered(top, bandBottom + BADGE_TOP_LINE_DOTS / 2 + BADGE_TOP_LINE_DROP, fullRoom)

        val box = left + fullRoom - BADGE_QR_SIDE
        val inset = (BADGE_QR_SIDE - qr.modules.size * qr.dotsPerModule) / 2
        ops += LabelOp.Qr(qr.modules, box + inset, bodyTop + BADGE_QR_INSET_DOTS + inset, qr.dotsPerModule)
        room = box - BADGE_QR_GAP_DOTS - left
    }

    /**
     * labeltastic sets HELLO over MY NODE IS. The band's words are one translated string here, so its first word is the
     * large line and the rest the small one; a band without a space is one line in the middle.
     */
    private fun bandWords(bandText: String, innerRoom: Int) {
        val headline = bandText.substringBefore(' ')
        val subline = bandText.substringAfter(' ', "")
        val headlineY = if (subline.isEmpty()) BADGE_BAND_DOTS / 2 else BADGE_HEADLINE_Y
        val large = type.fit(headline, innerRoom, BADGE_HEADLINE_SIZE, BADGE_WHITE_MIN_SIZE)
        centered(large, BADGE_EDGE_DOTS + headlineY, fullRoom, white = true)
        if (subline.isNotEmpty()) {
            val small = type.fit(subline, innerRoom, BADGE_SUBLINE_SIZE, BADGE_WHITE_MIN_SIZE)
            centered(small, BADGE_EDGE_DOTS + BADGE_SUBLINE_Y, fullRoom, white = true)
        }
    }

    /** [fitted] centered in the [room] dots from the left margin. */
    private fun centered(fitted: FittedText, yCenter: Int, room: Int, white: Boolean = false) {
        val x = left + ((room - type.width(fitted.text, fitted.size)) / 2).roundToInt()
        ops += LabelOp.Text(fitted.text, x, yCenter, fitted.size, white)
    }

    /** [text] as one line, or as two rather than one smaller than [sizes] allow. */
    fun lines(text: String, sizes: BadgeLine): WrappedText {
        val fitted = type.fit(text, room, sizes.start, sizes.wrapMin)
        val wrapped =
            if (fitted.size < sizes.wrapBelow) type.wrapTwo(text, room, sizes.wrapStart, sizes.wrapMin) else null
        return wrapped ?: WrappedText(listOf(fitted.text), fitted.size)
    }

    /** [blocks] centered as one in the column beside the QR, each line centered across it. */
    fun stack(blocks: List<WrappedText>) {
        val heights = blocks.sumOf { it.lines.size * (it.size + BADGE_LINE_GAP) - BADGE_LINE_GAP }
        val total = heights + BADGE_BLOCK_GAP * (blocks.size - 1)
        var y = bodyTop + (stripTop - bodyTop - total) / 2
        for (block in blocks) {
            for (line in block.lines) {
                centered(FittedText(line, block.size), y + block.size / 2, room)
                y += block.size + BADGE_LINE_GAP
            }
            y += BADGE_BLOCK_GAP - BADGE_LINE_GAP
        }
    }

    fun layout() = LabelLayout(
        width = width,
        height = NiimbotModel.B1.headDots,
        ops = ops,
        headDots = NiimbotModel.B1.headDots,
        inkToEdge = true,
    )
}

/**
 * A name tag as labeltastic's `render_badge` lays it out for 50 x 70 mm labels, like a stick-on one: the band across
 * the top, the long name the full width under it, the short name big beside the QR, and the node ID and the mark in a
 * strip along the bottom. With [footers], the first that fits goes under the short name, as `render_connect_badge` says
 * how scanning connects.
 */
internal fun nameBadgeLayout(
    content: NameTagContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
    footers: List<String> = emptyList(),
): LabelLayout {
    val long = cleanLabelText(content.longName).ifEmpty { "?" }
    val type = LabelTypesetter(measurer)
    val badge = BadgeBuilder(labelLengthDots(BADGE_LENGTH_MM), qr, bandText, long, content.nodeId, type)
    val short = cleanLabelText(content.shortName).ifEmpty { content.nodeId.takeLast(FALLBACK_SHORT_LENGTH).uppercase() }
    if (footers.isEmpty()) {
        badge.stack(listOf(badge.lines(short, BADGE_SHORT_NAME)))
    } else {
        val how = footers.firstOrNull { type.width(it, BADGE_HOW_FIT_SIZE) <= badge.room } ?: footers.last()
        badge.stack(listOf(badge.lines(short, BADGE_CONNECT_SHORT_NAME), badge.lines(how, BADGE_HOW)))
    }
    return badge.layout()
}

/**
 * A channel set as labeltastic's `render_channel_badge`: the radio settings the full width under the band, the
 * channel's name big beside the QR, and what scanning does in the strip.
 */
internal fun channelBadgeLayout(
    content: ChannelLabelContent,
    qr: FittedQr,
    bandText: String,
    measurer: LabelTextMeasurer,
): LabelLayout {
    val width = labelLengthDots(BADGE_LENGTH_MM)
    val badge =
        BadgeBuilder(width, qr, bandText, cleanLabelText(content.radio), content.action, LabelTypesetter(measurer))
    badge.stack(listOf(badge.lines(cleanLabelText(content.title), BADGE_TITLE)))
    return badge.layout()
}
