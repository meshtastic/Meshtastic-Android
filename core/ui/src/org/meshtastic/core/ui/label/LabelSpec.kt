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
import org.meshtastic.core.repository.LabelPrintPrefs
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.proto.SharedContact

private const val RADIO_SEPARATOR = " · "

/**
 * The first channel's name, or the preset's for the default channel, over the region and preset. The default channel is
 * named after its preset, so its second line says what it is instead of repeating the name.
 */
internal fun channelLabelContent(
    channelSet: ChannelSet,
    modemPresetName: String,
    defaultChannel: String,
    action: String,
): ChannelLabelContent {
    val firstName = channelSet.settings.firstOrNull()?.name.orEmpty()
    val lora = channelSet.lora_config
    val region = lora?.region?.takeIf { it != RegionCode.UNSET }?.name.orEmpty()
    val detail =
        when {
            firstName.isEmpty() -> defaultChannel
            lora?.use_preset == true -> modemPresetName
            else -> ""
        }
    return ChannelLabelContent(
        title = firstName.ifEmpty { modemPresetName },
        radio = listOf(region, detail).filter { it.isNotEmpty() }.joinToString(RADIO_SEPARATOR),
        action = action,
    )
}

/** A label the print sheet can draw: what it says, what its QR encodes, and the words in its band. */
sealed interface LabelSpec {
    val band: String

    /** A contact as labeltastic's name tag. The QR encodes [contact], which is what Share Contact shows. */
    data class NameTag(val content: NameTagContent, val contact: SharedContact, override val band: String) : LabelSpec

    /** A channel set as a channel label. The QR encodes [url], the link Share Channels shows. */
    data class Channels(val content: ChannelLabelContent, val url: String, override val band: String) : LabelSpec

    /**
     * The connected radio as a connect label: the name tag's layout around [link], the meshtastic/design#177 connect
     * link. [linkWithoutPin] is set only when [link] carries the radio's fixed pairing PIN, which is in the QR alone
     * and never printed as text. The bottom row says how scanning connects: [network], the link's transport, with
     * [pinWord] after it when the QR carries the PIN.
     */
    data class Connect(
        val content: NameTagContent,
        val link: String,
        val linkWithoutPin: String?,
        override val band: String,
        val network: String,
        val pinWord: String,
    ) : LabelSpec {
        /** This label, or the same without the PIN in its QR when [include] is false. */
        fun withPin(include: Boolean): Connect =
            if (include || linkWithoutPin == null) this else copy(link = linkWithoutPin, linkWithoutPin = null)

        /** How scanning connects: the transport, and that the QR carries the PIN when it does. */
        private val how: String
            get() = if (linkWithoutPin != null) "$network$RADIO_SEPARATOR$pinWord" else network

        /** The bottom row, longest first: the node ID and how scanning connects, then how scanning connects alone. */
        val footers: List<String>
            get() = listOf("${content.nodeId}$RADIO_SEPARATOR$how", how)

        /** The line under a card's node ID, which the card prints on a row of its own. */
        val cardFooters: List<String>
            get() = listOf(how)
    }
}

/**
 * Lays [this] out for a label [lengthDots] long, or returns null when its QR does not fit the head at 2 dots per
 * module. A contact's long name is cut in the QR payload first; a channel or connect link has nothing to cut.
 */
fun LabelSpec.layout(lengthDots: Int, measurer: LabelTextMeasurer, encoder: QrEncoder = LabelQrEncoder): LabelLayout? =
    when (this) {
        is LabelSpec.NameTag ->
            fitQr(contactQrPayloads(contact), encoder)?.let { nameTagLayout(content, it, lengthDots, band, measurer) }

        is LabelSpec.Channels ->
            fitQr(sequenceOf(url), encoder)?.let { channelLabelLayout(content, it, lengthDots, band, measurer) }

        is LabelSpec.Connect ->
            fitQr(sequenceOf(link), encoder)?.let {
                // The band is what says scanning connects, so it stays on 30 mm labels too.
                nameTagLayout(content, it, lengthDots, band, measurer, alwaysBand = true, footers = footers)
            }
    }

/**
 * What the B1 prints on 50 mm wide labels [lengthMm] long: the card, the round label or the badge. Null when the QR is
 * too dense for it. A contact's long name is cut in the QR before that, as on the D110's labels.
 */
fun LabelSpec.cardLayout(
    measurer: LabelTextMeasurer,
    lengthMm: Int = CARD_LENGTH_MM,
    encoder: QrEncoder = LabelQrEncoder,
): LabelLayout? = when (lengthMm) {
    ROUND_LABEL_MM -> roundLayout(measurer, encoder)
    BADGE_LENGTH_MM -> badgeLayout(measurer, encoder)
    else -> sizedCardLayout(measurer, CardSize.of(lengthMm), encoder)
}

private fun LabelSpec.sizedCardLayout(measurer: LabelTextMeasurer, size: CardSize, encoder: QrEncoder): LabelLayout? =
    when (this) {
        is LabelSpec.NameTag ->
            fitQr(contactQrPayloads(contact), encoder, size.qrSide, CARD_MIN_DOTS_PER_MODULE)?.let {
                nameCardLayout(content, it, band, measurer, size = size)
            }

        is LabelSpec.Channels ->
            fitQr(sequenceOf(url), encoder, size.qrSide)?.let { channelCardLayout(content, it, band, measurer, size) }

        is LabelSpec.Connect ->
            fitQr(sequenceOf(link), encoder, size.qrSide, CARD_MIN_DOTS_PER_MODULE)?.let {
                nameCardLayout(content, it, band, measurer, cardFooters, size)
            }
    }

/**
 * labeltastic's `render_badge` cuts a contact's long name for 4 dots per module and prints what the last cut leaves at
 * fewer. Here a contact that no cut gets to 4 prints as it does on the card: at 3, or not at all.
 */
private fun LabelSpec.badgeLayout(measurer: LabelTextMeasurer, encoder: QrEncoder): LabelLayout? = when (this) {
    is LabelSpec.NameTag -> {
        val payloads = contactQrPayloads(contact)
        val qr =
            fitQr(payloads, encoder, BADGE_QR_SIDE, BADGE_MIN_DOTS_PER_MODULE)
                ?: fitQr(payloads, encoder, BADGE_QR_SIDE, CARD_MIN_DOTS_PER_MODULE)
        qr?.let { nameBadgeLayout(content, it, band, measurer) }
    }

    is LabelSpec.Channels ->
        fitQr(sequenceOf(url), encoder, BADGE_QR_SIDE)?.let { channelBadgeLayout(content, it, band, measurer) }

    is LabelSpec.Connect ->
        fitQr(sequenceOf(link), encoder, BADGE_QR_SIDE, CARD_MIN_DOTS_PER_MODULE)?.let {
            nameBadgeLayout(content, it, band, measurer, cardFooters)
        }
}

private fun LabelSpec.roundLayout(measurer: LabelTextMeasurer, encoder: QrEncoder): LabelLayout? = when (this) {
    is LabelSpec.NameTag ->
        fitQr(contactQrPayloads(contact), encoder, ROUND_QR_SIDE, CARD_MIN_DOTS_PER_MODULE)?.let {
            roundNameLayout(content, it, band, measurer)
        }

    is LabelSpec.Channels ->
        fitQr(sequenceOf(url), encoder, ROUND_QR_SIDE)?.let { roundChannelLayout(content, it, band, measurer) }

    is LabelSpec.Connect ->
        fitQr(sequenceOf(link), encoder, ROUND_QR_SIDE, CARD_MIN_DOTS_PER_MODULE)?.let {
            roundNameLayout(content, it, band, measurer, footers)
        }
}

/**
 * Die-cut lengths along the feed that the sheet offers for this model, in millimeters. A B1's 50 is the round label and
 * its 70 the badge.
 */
val NiimbotModel.labelLengthsMm: List<Int>
    get() =
        when (this) {
            NiimbotModel.D110 -> D110_LENGTHS_MM
            NiimbotModel.B1 -> listOf(CARD_LENGTH_MM, ROUND_LABEL_MM, BADGE_LENGTH_MM, CARD_LONG_LENGTH_MM)
        }

private val D110_LENGTHS_MM = listOf(30, 40)

/**
 * [lengthMm] when this model prints it. The remembered length may be another printer's: then it is the default length
 * where the model has it, else the model's shortest.
 */
fun NiimbotModel.lengthOrDefault(lengthMm: Int): Int = when {
    lengthMm in labelLengthsMm -> lengthMm
    LabelPrintPrefs.DEFAULT_LABEL_LENGTH_MM in labelLengthsMm -> LabelPrintPrefs.DEFAULT_LABEL_LENGTH_MM
    else -> labelLengthsMm.first()
}

/** The label [model] prints on labels [lengthMm] long: the D110's name tag, or the B1's card. */
fun LabelSpec.layout(
    model: NiimbotModel,
    lengthMm: Int,
    measurer: LabelTextMeasurer,
    encoder: QrEncoder = LabelQrEncoder,
): LabelLayout? = when (model) {
    NiimbotModel.D110 -> layout(labelLengthDots(lengthMm), measurer, encoder)
    NiimbotModel.B1 -> cardLayout(measurer, lengthMm, encoder)
}
