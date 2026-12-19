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
package org.meshtastic.core.ui.telemetry

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.common.util.NumberFormatter
import org.meshtastic.core.model.util.UnitConversions.toTempString
import org.meshtastic.core.model.widget.TelemetryReading
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.model.widget.finite
import org.meshtastic.core.model.widget.present
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.aqi
import org.meshtastic.core.resources.cardinal_e
import org.meshtastic.core.resources.cardinal_n
import org.meshtastic.core.resources.cardinal_ne
import org.meshtastic.core.resources.cardinal_nw
import org.meshtastic.core.resources.cardinal_s
import org.meshtastic.core.resources.cardinal_se
import org.meshtastic.core.resources.cardinal_sw
import org.meshtastic.core.resources.cardinal_w
import org.meshtastic.core.resources.channel_1
import org.meshtastic.core.resources.channel_2
import org.meshtastic.core.resources.channel_3
import org.meshtastic.core.resources.channel_4
import org.meshtastic.core.resources.channel_5
import org.meshtastic.core.resources.channel_6
import org.meshtastic.core.resources.channel_7
import org.meshtastic.core.resources.channel_8
import org.meshtastic.core.resources.co2
import org.meshtastic.core.resources.co2_level_evacuate
import org.meshtastic.core.resources.co2_level_good
import org.meshtastic.core.resources.co2_level_poor
import org.meshtastic.core.resources.co2_level_stuffy
import org.meshtastic.core.resources.co2_level_unsafe
import org.meshtastic.core.resources.current
import org.meshtastic.core.resources.dew_point
import org.meshtastic.core.resources.gas_resistance
import org.meshtastic.core.resources.humidity
import org.meshtastic.core.resources.iaq
import org.meshtastic.core.resources.lux
import org.meshtastic.core.resources.micrograms_per_cubic_meter
import org.meshtastic.core.resources.nox
import org.meshtastic.core.resources.pm10
import org.meshtastic.core.resources.pm1_0
import org.meshtastic.core.resources.pm2_5
import org.meshtastic.core.resources.ppm
import org.meshtastic.core.resources.pressure
import org.meshtastic.core.resources.pressure_high
import org.meshtastic.core.resources.pressure_low
import org.meshtastic.core.resources.radiation
import org.meshtastic.core.resources.rainfall_1h
import org.meshtastic.core.resources.soil_moisture
import org.meshtastic.core.resources.soil_temperature
import org.meshtastic.core.resources.temperature
import org.meshtastic.core.resources.voc
import org.meshtastic.core.resources.voltage
import org.meshtastic.core.resources.weight
import org.meshtastic.core.resources.widget_telemetry_dew
import org.meshtastic.core.resources.widget_telemetry_gust
import org.meshtastic.core.resources.wind
import org.meshtastic.core.ui.component.Co2Severity
import org.meshtastic.core.ui.component.GasIndex
import org.meshtastic.core.ui.component.IndexScale
import org.meshtastic.core.ui.component.PmAqiSeverity
import org.meshtastic.core.ui.component.getIaq

/** Shown in place of a value the node has stopped sending; the same mark the app uses for a missing temperature. */
const val TELEMETRY_MISSING_VALUE = "--"

/**
 * At or below this, the pressure tile reads Low, matching Apple's pressure tile so a reading says the same on both
 * clients.
 */
private const val LOW_PRESSURE_HPA = 1009.144f

/**
 * Formats [reading] the way the node details tiles do: the same labels, locale units and precision
 * (meshtastic/design#53 and #99), with temperature and pressure as whole numbers and pressure always in hPa.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod")
fun telemetryReadingText(reading: TelemetryReading, state: TelemetryWidgetState.Showing): TelemetryReadingText {
    val snapshot = state.snapshot
    val env = snapshot.environment
    val aq = snapshot.airQuality
    val imperial = state.units == MeasurementSystem.IMPERIAL
    val fahrenheit = state.isFahrenheit
    val ugm3 = Res.string.micrograms_per_cubic_meter.asText()
    return when (reading) {
        TelemetryReading.Temperature ->
            tile(
                Res.string.temperature,
                env?.temperature.finite()?.toTempString(fahrenheit),
            )

        TelemetryReading.Humidity ->
            tile(
                Res.string.humidity,
                env?.relative_humidity.finite()?.let { "${NumberFormatter.format(it, 0)}%" },
                detail =
                snapshot.dewPoint()?.toTempString(fahrenheit)?.let {
                    Res.string.widget_telemetry_dew.asText(it)
                },
            )

        TelemetryReading.Pressure -> {
            val hpa = env?.barometric_pressure.finite()
            tile(
                Res.string.pressure,
                hpa?.let { "${NumberFormatter.format(it, 0)} hPa" },
                detail =
                hpa?.let {
                    (if (it <= LOW_PRESSURE_HPA) Res.string.pressure_low else Res.string.pressure_high).asText()
                },
            )
        }

        TelemetryReading.DewPoint -> tile(Res.string.dew_point, snapshot.dewPoint()?.toTempString(fahrenheit))

        TelemetryReading.GasResistance ->
            tile(
                Res.string.gas_resistance,
                env?.gas_resistance.finite()?.let { "${NumberFormatter.format(it, 2)} MΩ" },
            )

        TelemetryReading.Iaq -> {
            val iaq = env?.iaq.present()
            val level = iaq?.let { getIaq(it) }
            tile(
                Res.string.iaq,
                iaq?.toString(),
                detail = level?.let { it.label.asText() },
                index = iaq?.let { TelemetryIndex(it, IndexScale.Iaq) },
            )
        }

        TelemetryReading.Lux ->
            tile(
                Res.string.lux,
                env?.lux.finite()?.let { "${NumberFormatter.format(it, 0)} lx" },
            )

        TelemetryReading.Wind -> {
            val direction = env?.wind_direction?.let { cardinal(it) }
            val gust =
                env?.wind_gust.finite()?.let {
                    Res.string.widget_telemetry_gust.asText(MetricFormatter.windSpeed(it, imperial))
                }
            tile(
                Res.string.wind,
                env?.wind_speed.finite()?.let { MetricFormatter.windSpeed(it, imperial) },
                detail =
                listOfNotNull(direction, gust).takeIf { it.isNotEmpty() }?.let { TelemetryText.Joined(it, " · ") },
            )
        }

        TelemetryReading.Rain ->
            tile(
                Res.string.rainfall_1h,
                env?.rainfall_1h.finite()?.let { MetricFormatter.rainfall(it, imperial) },
            )

        TelemetryReading.SoilTemperature ->
            tile(
                Res.string.soil_temperature,
                env?.soil_temperature.finite()?.toTempString(fahrenheit),
            )

        TelemetryReading.SoilMoisture ->
            tile(
                Res.string.soil_moisture,
                env?.soil_moisture.present()?.let { "$it%" },
            )

        TelemetryReading.Radiation ->
            tile(
                Res.string.radiation,
                env?.radiation.finite()?.let { "${NumberFormatter.format(it, 1)} µR/h" },
            )

        TelemetryReading.Weight ->
            tile(
                Res.string.weight,
                env?.weight.finite()?.let { MetricFormatter.weight(it, imperial) },
            )

        TelemetryReading.Aqi -> {
            val aqi = snapshot.aqi
            val severity = aqi?.let { PmAqiSeverity.fromAqi(it) }
            tile(
                Res.string.aqi,
                aqi?.toString(),
                detail = severity?.let { it.labelRes.asText() },
                index = aqi?.let { TelemetryIndex(it, IndexScale.Aqi) },
            )
        }

        TelemetryReading.Voc -> {
            val index = GasIndex.displayIndex(aq?.pm_voc_idx)
            val severity = index?.let { GasIndex.VOC.severity(it) }
            tile(
                Res.string.voc,
                index?.toString(),
                detail = severity?.let { it.labelRes.asText() },
                index = index?.let { TelemetryIndex(it, IndexScale.Voc) },
            )
        }

        TelemetryReading.Nox -> {
            val index = GasIndex.displayIndex(aq?.pm_nox_idx)
            val severity = index?.let { GasIndex.NOX.severity(it) }
            tile(
                Res.string.nox,
                index?.toString(),
                detail = severity?.let { it.labelRes.asText() },
                index = index?.let { TelemetryIndex(it, IndexScale.Nox) },
            )
        }

        TelemetryReading.Pm1 -> tile(Res.string.pm1_0, aq?.pm10_standard?.let { quantity(it, ugm3) })

        TelemetryReading.Pm25 -> tile(Res.string.pm2_5, aq?.pm25_standard?.let { quantity(it, ugm3) })

        TelemetryReading.Pm10 -> tile(Res.string.pm10, aq?.pm100_standard?.let { quantity(it, ugm3) })

        TelemetryReading.Co2 -> {
            val co2 = aq?.co2
            val severity = co2?.let { Co2Severity.fromPpm(it) }
            tile(
                Res.string.co2,
                co2?.let { quantity(it, Res.string.ppm.asText()) },
                detail = severity?.let { it.labelRes().asText() },
                band = severity?.color,
            )
        }

        is TelemetryReading.PowerVoltage ->
            TelemetryReadingText(
                label = channelName(reading.channel, state.channelLabels) ?: Res.string.voltage.asText(),
                value = snapshot.powerVoltage(reading.channel)?.let { MetricFormatter.voltage(it).asText() },
            )

        is TelemetryReading.PowerCurrent ->
            TelemetryReadingText(
                label = channelName(reading.channel, state.channelLabels) ?: Res.string.current.asText(),
                value = snapshot.powerCurrent(reading.channel)?.let { MetricFormatter.current(it).asText() },
            )
    }
}

private fun tile(
    label: StringResource,
    value: String?,
    detail: TelemetryText? = null,
    band: Color? = null,
    bandNight: Color? = null,
    index: TelemetryIndex? = null,
) = tile(label, value?.asText(), detail, band, bandNight, index)

private fun tile(
    label: StringResource,
    value: TelemetryText?,
    detail: TelemetryText? = null,
    band: Color? = null,
    bandNight: Color? = null,
    index: TelemetryIndex? = null,
) = TelemetryReadingText(
    label = label.asText(),
    value = value,
    detail = detail,
    band = band,
    bandNight = bandNight,
    index = index,
)

private fun quantity(amount: Int, unit: TelemetryText): TelemetryText =
    TelemetryText.Joined(listOf(amount.toString().asText(), unit), " ")

private val CHANNEL_NAMES =
    listOf(
        Res.string.channel_1,
        Res.string.channel_2,
        Res.string.channel_3,
        Res.string.channel_4,
        Res.string.channel_5,
        Res.string.channel_6,
        Res.string.channel_7,
        Res.string.channel_8,
    )

/** The channel as node details names it: the node's own label, or Channel N when it has none. */
private fun channelName(channel: Int, labels: List<String>): TelemetryText? =
    labels.getOrNull(channel)?.takeIf { it.isNotBlank() }?.asText() ?: CHANNEL_NAMES.getOrNull(channel)?.asText()

private val CARDINALS =
    listOf(
        Res.string.cardinal_n,
        Res.string.cardinal_ne,
        Res.string.cardinal_e,
        Res.string.cardinal_se,
        Res.string.cardinal_s,
        Res.string.cardinal_sw,
        Res.string.cardinal_w,
        Res.string.cardinal_nw,
    )

private const val DEGREES_PER_CARDINAL = 45
private const val FULL_CIRCLE = 360

/** The compass point the wind comes from, to the nearest of eight. */
private fun cardinal(degrees: Int): TelemetryText {
    val normalized = ((degrees % FULL_CIRCLE) + FULL_CIRCLE) % FULL_CIRCLE
    val index = ((normalized + DEGREES_PER_CARDINAL / 2) / DEGREES_PER_CARDINAL) % CARDINALS.size
    return CARDINALS[index].asText()
}

private fun Co2Severity.labelRes(): StringResource = when (this) {
    Co2Severity.GOOD -> Res.string.co2_level_good
    Co2Severity.STUFFY -> Res.string.co2_level_stuffy
    Co2Severity.POOR -> Res.string.co2_level_poor
    Co2Severity.UNSAFE -> Res.string.co2_level_unsafe
    Co2Severity.EVACUATE -> Res.string.co2_level_evacuate
}

/** A string named without resolving it, so a reading's text can be compared on the JVM and resolved where it shows. */
sealed interface TelemetryText {
    data class Literal(val text: String) : TelemetryText

    /** [args] are [TelemetryText] or plain format arguments. */
    data class Resource(val res: StringResource, val args: List<Any> = emptyList()) : TelemetryText

    /** Empty parts are left out, so a missing part does not leave a stray separator. */
    data class Joined(val parts: List<TelemetryText>, val separator: String) : TelemetryText
}

/**
 * One reading as the Telemetry widget and wall board show it. [value] is null for a reading the node has stopped
 * sending. [detail] is the reading's own second line, naming a band in [band], or [bandNight] in a dark theme.
 */
data class TelemetryReadingText(
    val label: TelemetryText,
    val value: TelemetryText?,
    val detail: TelemetryText? = null,
    val band: Color? = null,
    val bandNight: Color? = null,
    val index: TelemetryIndex? = null,
)

/** [value] on [scale], drawn as a gradient bar. */
data class TelemetryIndex(val value: Int, val scale: IndexScale)

/** The translated text. */
@Composable
fun TelemetryText.resolve(): String = when (this) {
    is TelemetryText.Literal -> text
    is TelemetryText.Resource -> resolveResource(res, args.map { (it as? TelemetryText)?.resolve() ?: it })
    is TelemetryText.Joined -> parts.map { it.resolve() }.filter { it.isNotEmpty() }.joinToString(separator)
}

@Composable
private fun resolveResource(res: StringResource, args: List<Any>): String = when (args.size) {
    0 -> stringResource(res)
    1 -> stringResource(res, args[0])
    2 -> stringResource(res, args[0], args[1])
    else -> error("A telemetry string takes at most two arguments")
}

private fun String.asText(): TelemetryText = TelemetryText.Literal(this)

private fun StringResource.asText(vararg args: Any): TelemetryText = TelemetryText.Resource(this, args.toList())
