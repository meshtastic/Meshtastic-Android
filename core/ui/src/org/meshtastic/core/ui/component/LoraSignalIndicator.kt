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

package org.meshtastic.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.bad
import org.meshtastic.core.resources.fair
import org.meshtastic.core.resources.good
import org.meshtastic.core.resources.ic_signal_cellular_4_bar
import org.meshtastic.core.resources.ic_signal_cellular_alt
import org.meshtastic.core.resources.ic_signal_cellular_alt_1_bar
import org.meshtastic.core.resources.ic_signal_cellular_alt_2_bar
import org.meshtastic.core.resources.none_quality
import org.meshtastic.core.resources.rssi
import org.meshtastic.core.resources.signal
import org.meshtastic.core.resources.signal_quality
import org.meshtastic.core.resources.snr
import org.meshtastic.core.resources.unknown
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import org.meshtastic.core.ui.theme.StatusColors.StatusOrange
import org.meshtastic.core.ui.theme.StatusColors.StatusOrangeText
import org.meshtastic.core.ui.theme.StatusColors.StatusRed
import org.meshtastic.core.ui.theme.StatusColors.StatusYellow
import org.meshtastic.core.ui.theme.StatusColors.StatusYellowText
import org.meshtastic.core.ui.util.LocalSnrLimit

// RSSI display bands match Apple's getRssiColor; quality needs SNR and a preset instead.
const val RSSI_GOOD_THRESHOLD = -115
const val RSSI_FAIR_THRESHOLD = -120
const val RSSI_BAD_THRESHOLD = -126

// SNR offsets (dB) below a preset's demodulation floor that delimit the quality bands, matching Meshtastic-Apple's
// getSnrColor(): within 5.5 dB below the limit is FAIR, within 7.5 dB is BAD, further down is NONE.
private const val SNR_FAIR_OFFSET = 5.5f
private const val SNR_BAD_OFFSET = 7.5f

@Stable
enum class Quality(
    @Stable val nameRes: StringResource,
    @Stable val icon: DrawableResource,
    @Stable val color: @Composable () -> Color,
) {
    NONE(Res.string.none_quality, Res.drawable.ic_signal_cellular_alt_1_bar, { colorScheme.StatusRed }),
    BAD(Res.string.bad, Res.drawable.ic_signal_cellular_alt_2_bar, { colorScheme.StatusOrange }),
    FAIR(Res.string.fair, Res.drawable.ic_signal_cellular_alt, { colorScheme.StatusYellow }),
    GOOD(Res.string.good, Res.drawable.ic_signal_cellular_4_bar, { colorScheme.StatusGreen }),
}

/** [Quality.color] for text, which needs more contrast than the icon does. */
val Quality.textColor: Color
    @Composable
    get() =
        when (this) {
            Quality.BAD -> colorScheme.StatusOrangeText
            Quality.FAIR -> colorScheme.StatusYellowText
            else -> color()
        }

private const val SIZE_ICON_DP = 16

/**
 * Displays a human readable description and icon representing the signal quality.
 *
 * A null [snr] means the packet carried no measurement, which is rendered as "Unknown" in a neutral tint. It must not
 * fall through to [Quality.NONE] — that band means "measured, and too weak to demodulate", a different claim.
 */
@Composable
fun LoraSignalIndicator(
    snr: Float?,
    modifier: Modifier = Modifier,
    snrLimit: Float = LocalSnrLimit.current,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val quality = snr?.let { determineSignalQuality(it, snrLimit) }
    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxSize().padding(8.dp),
    ) {
        Icon(
            modifier = Modifier.size(SIZE_ICON_DP.dp),
            imageVector = vectorResource(quality?.icon ?: Res.drawable.ic_signal_cellular_alt),
            contentDescription = stringResource(Res.string.signal_quality),
            tint = quality?.color?.invoke() ?: MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "${stringResource(Res.string.signal)} " + stringResource(quality?.nameRes ?: Res.string.unknown),
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
        )
    }
}

/** Renders nothing when [snr] is absent — 0 dB is a real reading, so it must not stand in for "no reading". */
@Composable
fun Snr(snr: Float?, modifier: Modifier = Modifier, snrLimit: Float = LocalSnrLimit.current) {
    if (snr == null) return
    val color: Color = determineSignalQuality(snr, snrLimit).textColor

    Text(
        modifier = modifier,
        text = "${stringResource(Res.string.snr)} ${MetricFormatter.snr(snr, decimalPlaces = 2)}",
        color = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

/** Renders nothing when [rssi] is absent — 0 dBm is a real reading, so it must not stand in for "no reading". */
@Composable
fun Rssi(rssi: Int?, modifier: Modifier = Modifier, label: String = stringResource(Res.string.rssi)) {
    if (rssi == null) return
    val color: Color =
        when {
            rssi > RSSI_GOOD_THRESHOLD -> Quality.GOOD.textColor
            rssi > RSSI_FAIR_THRESHOLD -> Quality.FAIR.textColor
            rssi > RSSI_BAD_THRESHOLD -> Quality.BAD.textColor
            else -> Quality.NONE.textColor
        }
    Text(
        modifier = modifier,
        text = "$label ${MetricFormatter.rssi(rssi)}",
        color = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

/**
 * Rates link quality from SNR relative to the radio's demodulation floor, [snrLimit] (`LoRaConfig?.snrLimit`, set by
 * its spreading factor). A given SNR means different things per spreading factor — e.g. -15 dB is excellent on LongSlow
 * (SF12) but unusable on ShortFast (SF7) — so a fixed threshold mis-rates most presets.
 *
 * RSSI alone cannot indicate whether a signal is demodulable without knowing the noise floor, so it is ignored unless
 * both [rssi] and [noiseFloor] are known (design#15, android#6826): when both are present, `(rssi - noiseFloor)` is
 * rated against the same floor-relative bands as SNR and the *worse* of the two tiers wins — a strong SNR reading over
 * a noisy channel is still a bad link. With either missing, the rating is SNR-only, unchanged from #5446.
 *
 * Without a noise floor, fixed RSSI thresholds cannot account for the preset's bandwidth, so rating stays SNR-only.
 */
fun determineSignalQuality(snr: Float, snrLimit: Float, rssi: Int? = null, noiseFloor: Int? = null): Quality {
    val snrMargin = snr - snrLimit
    val margin =
        if (rssi != null && noiseFloor != null) {
            minOf(snrMargin, (rssi - noiseFloor) - snrLimit)
        } else {
            snrMargin
        }
    return qualityForMargin(margin)
}

/** The lowest SNR rated this quality on a preset with this [snrLimit], or null for [Quality.NONE]. */
fun Quality.minSnr(snrLimit: Float): Float? = when (this) {
    Quality.GOOD -> snrLimit
    Quality.FAIR -> snrLimit - SNR_FAIR_OFFSET
    Quality.BAD -> snrLimit - SNR_BAD_OFFSET
    Quality.NONE -> null
}

/** Classifies a demodulation-floor margin (dB above the floor) into a [Quality] band. */
private fun qualityForMargin(margin: Float): Quality = when {
    margin > 0f -> Quality.GOOD
    margin > -SNR_FAIR_OFFSET -> Quality.FAIR
    margin >= -SNR_BAD_OFFSET -> Quality.BAD
    else -> Quality.NONE
}
