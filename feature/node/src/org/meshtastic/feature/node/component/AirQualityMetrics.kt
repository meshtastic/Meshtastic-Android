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
package org.meshtastic.feature.node.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.AirQualityIndex
import org.meshtastic.core.model.util.UnitConversions.toTempString
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.aqi
import org.meshtastic.core.resources.aqi_value_with_severity
import org.meshtastic.core.resources.co2
import org.meshtastic.core.resources.co2_humidity
import org.meshtastic.core.resources.co2_temperature
import org.meshtastic.core.resources.micrograms_per_cubic_meter
import org.meshtastic.core.resources.nox_index
import org.meshtastic.core.resources.pm10
import org.meshtastic.core.resources.pm1_0
import org.meshtastic.core.resources.pm2_5
import org.meshtastic.core.resources.pm_sensor_status
import org.meshtastic.core.resources.pm_status_unknown_flags
import org.meshtastic.core.resources.ppm
import org.meshtastic.core.resources.voc_index
import org.meshtastic.core.ui.component.Co2Severity
import org.meshtastic.core.ui.component.GasIndex
import org.meshtastic.core.ui.component.IndexScale
import org.meshtastic.core.ui.component.PmAqiSeverity
import org.meshtastic.core.ui.icon.AirQuality
import org.meshtastic.core.ui.icon.Humidity
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Temperature
import org.meshtastic.feature.node.metrics.PmStatusFault
import org.meshtastic.feature.node.model.IndexReading
import org.meshtastic.feature.node.model.MetricInfo
import org.meshtastic.feature.node.model.VectorMetricInfo
import org.meshtastic.proto.AirQualityMetrics
import org.meshtastic.proto.Telemetry

/** Computes the EPA NowCast AQI (value + severity) from [pm25History], or null if there isn't enough data yet. */
private fun nowCastAqi(pm25History: List<Telemetry>): Pair<Int, PmAqiSeverity>? {
    val readings = pm25History.mapNotNull { telemetry ->
        telemetry.air_quality_metrics?.pm25_standard?.let { telemetry.time.toLong() to it.toDouble() }
    }
    val nowCastPm25 = AirQualityIndex.computeNowCastPm25(readings, nowSeconds) ?: return null
    val aqiValue = AirQualityIndex.pm25ToAqi(nowCastPm25)
    return PmAqiSeverity.fromAqi(aqiValue)?.let { aqiValue to it }
}

private fun buildAirQualityCards(
    metrics: AirQualityMetrics,
    aqiCard: MetricInfo?,
    gasIndexCards: MetricGroup,
    statusValues: List<String>,
    ugm3: String,
    ppmUnit: String,
    icon: ImageVector,
    tempIcon: ImageVector,
    humidityIcon: ImageVector,
    isFahrenheit: Boolean,
): List<MetricGroup> = buildList {
    // Indexes lead, then CO₂, then the raw particulate readings. AQI is derived from PM2.5, so it shows only while
    // that raw reading is present. Each index is its own group so the packing pairs AQI with VOC.
    aqiCard?.takeIf { metrics.pm25_standard != null }?.let { add(it.asGroup()) }
    gasIndexCards.forEach { add(it.asGroup()) }
    // The SCD4x CO₂ sensor also reports its own temperature/humidity (#5873) — surfaced here so a node can double as a
    // weather station without a separate BME sensor. All three come from that one sensor, so they share a column.
    // `?.` hides only genuinely-absent readings.
    add(
        listOfNotNull(
            metrics.co2?.let { co2 -> VectorMetricInfo(Res.string.co2, "$co2 $ppmUnit", icon) },
            metrics.co2_temperature?.let { temp ->
                VectorMetricInfo(Res.string.co2_temperature, temp.toTempString(isFahrenheit), tempIcon)
            },
            metrics.co2_humidity?.let { hum ->
                VectorMetricInfo(Res.string.co2_humidity, "${NumberFormatter.format(hum, 0)}%", humidityIcon)
            },
        ),
    )
    // A present reading of 0 is a valid value (e.g. clean air at 0 µg/m³), so only the `?.` null-check (an
    // absent metric) hides a card — matching the #5793 chart/CSV zero-suppression fix.
    metrics.pm25_standard?.let { pm -> add(VectorMetricInfo(Res.string.pm2_5, "$pm $ugm3", icon).asGroup()) }
    metrics.pm10_standard?.let { pm -> add(VectorMetricInfo(Res.string.pm1_0, "$pm $ugm3", icon).asGroup()) }
    metrics.pm100_standard?.let { pm -> add(VectorMetricInfo(Res.string.pm10, "$pm $ugm3", icon).asGroup()) }
    // One card per fault: the info card has no wrapping, so a joined list would make one very wide card.
    statusValues.forEach { add(VectorMetricInfo(Res.string.pm_sensor_status, it, icon).asGroup()) }
}

/**
 * The PM sensor's status register decoded to one display string per set bit, each mapped to whether it is a fault
 * (true) or a warning. Empty when the register is absent or 0 (a healthy sensor); the export carries it raw either way.
 */
@Composable
private fun pmStatusValues(flags: Int?): Map<String, Boolean> {
    val nonZero = flags?.takeIf { it != 0 } ?: return emptyMap()
    val faults = PmStatusFault.decode(nonZero).associate { stringResource(it.labelRes) to !it.isWarning }
    val unknown =
        PmStatusFault.unknownBitsHex(nonZero)?.let { stringResource(Res.string.pm_status_unknown_flags, it) to false }
    return if (unknown == null) faults else faults + unknown
}

/**
 * Severity color for a metric's value text, or null to keep the default card color. The AQI tone is resolved by the
 * caller because [PmAqiSeverity.color] is `@Composable`. Status cards share one label, so faults are told from warnings
 * by value.
 */
private fun metricValueColor(
    metric: MetricInfo,
    co2Color: Color?,
    aqiColor: Color?,
    vocColor: Color?,
    noxColor: Color?,
    faultColor: Color,
    faultValues: Set<String>,
): Color? = when (metric.label) {
    Res.string.co2 -> co2Color
    Res.string.aqi -> aqiColor
    Res.string.voc_index -> vocColor
    Res.string.nox_index -> noxColor
    Res.string.pm_sensor_status -> faultColor.takeIf { metric.value in faultValues }
    else -> null
}

/** A VOC or NOx index card carrying its band name and index bar, or null when the node doesn't report [raw]. */
@Composable
private fun gasIndexCard(
    label: StringResource,
    raw: Float?,
    gasIndex: GasIndex,
    scale: IndexScale,
    icon: ImageVector,
): MetricInfo? {
    val index = GasIndex.displayIndex(raw) ?: return null
    val text =
        stringResource(Res.string.aqi_value_with_severity, index, stringResource(gasIndex.severity(index).labelRes))
    return VectorMetricInfo(label, text, icon, index = IndexReading(index, scale))
}

/**
 * Displays air quality info cards for a node showing PM1.0, PM2.5, PM10, the VOC and NOx indexes and CO₂ values. A card
 * is shown for each metric the node actually reports; a present reading of 0 (e.g. clean air at 0 µg/m³) is a valid
 * value and is shown — only absent metrics are hidden. CO₂, VOC and NOx value text is color-coded by severity.
 *
 * When [pm25History] has enough recent readings for an EPA NowCast (design#54), an additional AQI card is shown
 * alongside the raw PM2.5 card, color-coded by EPA severity category. Below that threshold, only the raw readings are
 * shown — never a computed AQI from insufficient data.
 */
@Composable
internal fun AirQualityInfoCards(
    node: Node,
    pm25History: List<Telemetry> = emptyList(),
    isFahrenheit: Boolean = false,
) {
    val metrics = node.airQualityMetrics
    val ugm3 = stringResource(Res.string.micrograms_per_cubic_meter)
    val ppmUnit = stringResource(Res.string.ppm)

    val aqi = nowCastAqi(pm25History)
    // The category name always accompanies the value, so the AQI card never relies on color alone.
    val icon = MeshtasticIcons.AirQuality
    val aqiCard = aqi?.let { (value, severity) ->
        val text = stringResource(Res.string.aqi_value_with_severity, value, stringResource(severity.labelRes))
        VectorMetricInfo(Res.string.aqi, text, icon, index = IndexReading(value, IndexScale.Aqi))
    }
    val vocSeverity = GasIndex.displayIndex(metrics.pm_voc_idx)?.let(GasIndex.VOC::severity)
    val vocCard = gasIndexCard(Res.string.voc_index, metrics.pm_voc_idx, GasIndex.VOC, IndexScale.Voc, icon)
    val noxSeverity = GasIndex.displayIndex(metrics.pm_nox_idx)?.let(GasIndex.NOX::severity)
    val noxCard = gasIndexCard(Res.string.nox_index, metrics.pm_nox_idx, GasIndex.NOX, IndexScale.Nox, icon)
    val gasIndexCards = listOfNotNull(vocCard, noxCard)
    val status = pmStatusValues(metrics.pm_status_flags)
    val statusValues = status.keys.toList()
    val tempIcon = MeshtasticIcons.Temperature
    val humidityIcon = MeshtasticIcons.Humidity
    val cards =
        remember(
            metrics,
            aqiCard,
            gasIndexCards,
            statusValues,
            ugm3,
            ppmUnit,
            icon,
            tempIcon,
            humidityIcon,
            isFahrenheit,
        ) {
            buildAirQualityCards(
                metrics,
                aqiCard,
                gasIndexCards,
                statusValues,
                ugm3,
                ppmUnit,
                icon,
                tempIcon,
                humidityIcon,
                isFahrenheit,
            )
        }

    if (cards.none { it.isNotEmpty() }) return

    val co2Color = Co2Severity.fromPpm(metrics.co2 ?: 0)?.textColor()
    val aqiColor = aqi?.second?.color()
    val vocColor = vocSeverity?.color()
    val noxColor = noxSeverity?.color()
    val faultColor = MaterialTheme.colorScheme.error
    val faultValues = status.filterValues { it }.keys

    MetricCardFlow(
        groups = cards,
        valueColor = { metric ->
            metricValueColor(metric, co2Color, aqiColor, vocColor, noxColor, faultColor, faultValues)
        },
    )
}
