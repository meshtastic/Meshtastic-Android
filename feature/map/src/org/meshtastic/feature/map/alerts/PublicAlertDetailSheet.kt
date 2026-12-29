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
package org.meshtastic.feature.map.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasureUnitKind
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.currentLocaleCode
import org.meshtastic.core.common.util.formatMeasure
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.DamageThreat
import org.meshtastic.core.model.alert.PublicAlert
import org.meshtastic.core.model.alert.TornadoDetection
import org.meshtastic.core.model.alert.areaName
import org.meshtastic.core.model.alert.eventName
import org.meshtastic.core.model.alert.statusNote
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.public_alerts_approximate_area
import org.meshtastic.core.resources.public_alerts_damage_catastrophic
import org.meshtastic.core.resources.public_alerts_damage_considerable
import org.meshtastic.core.resources.public_alerts_damage_destructive
import org.meshtastic.core.resources.public_alerts_hail
import org.meshtastic.core.resources.public_alerts_instructions
import org.meshtastic.core.resources.public_alerts_issued
import org.meshtastic.core.resources.public_alerts_sender
import org.meshtastic.core.resources.public_alerts_source
import org.meshtastic.core.resources.public_alerts_text_language
import org.meshtastic.core.resources.public_alerts_tornado_observed
import org.meshtastic.core.resources.public_alerts_tornado_possible
import org.meshtastic.core.resources.public_alerts_tornado_radar
import org.meshtastic.core.resources.public_alerts_via_mqtt
import org.meshtastic.core.resources.public_alerts_wind
import org.meshtastic.core.ui.util.LocalMeasurementSystem

private val SECTION_SPACING = 12.dp
private val LINE_SPACING = 4.dp
private val SHEET_PADDING = 16.dp
private const val MM_PER_INCH = 25.4
private const val KMH_PER_MPS = 3.6f

/** Everything the alert has, in the order a reader needs it. Opened from the alerts list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PublicAlertDetailSheet(group: AlertGroup, names: Map<Int, AlertSenderName>, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        AlertDetailContent(group = group, names = names)
    }
}

@Composable
internal fun AlertDetailContent(group: AlertGroup, names: Map<Int, AlertSenderName>) {
    val alert = group.shown.alert
    val isImperial = LocalMeasurementSystem.current == MeasurementSystem.IMPERIAL
    val appLanguage = remember { currentLocaleCode() }
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(SHEET_PADDING),
        verticalArrangement = Arrangement.spacedBy(SECTION_SPACING),
    ) {
        Text(text = alert.eventName().asString(), style = MaterialTheme.typography.headlineSmall)
        SeverityLine(alert.severity)
        alert.statusNote()?.let { AlertStatusBanner(it) }
        IssuerText(alert, appLanguage)
        Column {
            Text(text = alert.areaName().asString(), style = MaterialTheme.typography.bodyLarge)
            if (alert.area.approximate) {
                Text(
                    text = stringResource(Res.string.public_alerts_approximate_area),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        TimeLines(alert.issued, expiryLabel(group))
        HazardLines(alert, isImperial)
        if (alert.source.isNotBlank()) {
            Text(
                text = stringResource(Res.string.public_alerts_source, alert.source),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        HorizontalDivider()
        group.copies.forEach { copy ->
            Column {
                Text(
                    text = stringResource(Res.string.public_alerts_sender, names.nameOf(copy.senderNum).longName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(text = verificationLabel(copy), style = MaterialTheme.typography.bodySmall)
                if (copy.viaMqtt) {
                    Text(
                        text = stringResource(Res.string.public_alerts_via_mqtt),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun IssuerText(alert: PublicAlert, appLanguage: String) {
    if (alert.text.isBlank()) return
    Column(verticalArrangement = Arrangement.spacedBy(LINE_SPACING)) {
        Text(
            text = stringResource(Res.string.public_alerts_instructions),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(text = alert.text, style = MaterialTheme.typography.bodyMedium)
        val language = alert.language
        if (language.isNotBlank() && !language.substringBefore('-').equals(appLanguage, ignoreCase = true)) {
            Text(
                text = stringResource(Res.string.public_alerts_text_language, language),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun TimeLines(issued: Long, expiry: String) {
    Column {
        if (issued > 0) {
            Text(
                text = stringResource(Res.string.public_alerts_issued, formatAlertTime(issued)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            text = expiry,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun HazardLines(alert: PublicAlert, isImperial: Boolean) {
    val style = MaterialTheme.typography.bodyMedium
    Column(verticalArrangement = Arrangement.spacedBy(LINE_SPACING)) {
        tornadoResource(alert.tornado)?.let { Text(text = stringResource(it), style = style) }
        damageResource(alert.damageThreat)?.let { Text(text = stringResource(it), style = style) }
        if (alert.maxWindGustKmh > 0) {
            Text(
                text = stringResource(Res.string.public_alerts_wind, windText(alert.maxWindGustKmh, isImperial)),
                style = style,
            )
        }
        if (alert.maxHailSizeMm > 0) {
            Text(
                text = stringResource(Res.string.public_alerts_hail, hailText(alert.maxHailSizeMm, isImperial)),
                style = style,
            )
        }
    }
}

private fun tornadoResource(tornado: TornadoDetection): StringResource? = when (tornado) {
    TornadoDetection.Unspecified -> null
    TornadoDetection.Possible -> Res.string.public_alerts_tornado_possible
    TornadoDetection.RadarIndicated -> Res.string.public_alerts_tornado_radar
    TornadoDetection.Observed -> Res.string.public_alerts_tornado_observed
}

private fun damageResource(threat: DamageThreat): StringResource? = when (threat) {
    DamageThreat.Unspecified -> null
    DamageThreat.Considerable -> Res.string.public_alerts_damage_considerable
    DamageThreat.Destructive -> Res.string.public_alerts_damage_destructive
    DamageThreat.Catastrophic -> Res.string.public_alerts_damage_catastrophic
}

/** The wire carries km/h; the formatter takes m/s and shows the unit the reader expects. */
private fun windText(kmh: Int, isImperial: Boolean): String =
    MetricFormatter.windSpeed(kmh / KMH_PER_MPS, isImperial, 0)

private fun hailText(mm: Int, isImperial: Boolean): String = if (isImperial) {
    formatMeasure(mm / MM_PER_INCH, MeasureUnitKind.INCH, 1)
} else {
    formatMeasure(mm.toDouble(), MeasureUnitKind.MILLIMETER, 0)
}
