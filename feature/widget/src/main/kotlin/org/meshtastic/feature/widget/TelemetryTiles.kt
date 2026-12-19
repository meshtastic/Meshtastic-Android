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
package org.meshtastic.feature.widget

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import org.meshtastic.app.R
import org.meshtastic.core.model.widget.TelemetryReading
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.ui.component.IndexScale
import org.meshtastic.core.ui.telemetry.TELEMETRY_MISSING_VALUE
import org.meshtastic.core.ui.telemetry.TelemetryText
import org.meshtastic.core.ui.telemetry.telemetryReadingText

/** Shown in place of a value the node has stopped sending; the same mark the app uses for a missing temperature. */
internal const val MISSING_VALUE = TELEMETRY_MISSING_VALUE

/** Formats [reading] as the shared [telemetryReadingText] does, with the widget's icon for it. */
internal fun telemetryTile(reading: TelemetryReading, state: TelemetryWidgetState.Showing): TelemetryTile {
    val text = telemetryReadingText(reading, state)
    return TelemetryTile(
        icon = telemetryIcon(reading),
        label = text.label.toWidgetText(),
        value = text.value?.toWidgetText(),
        detail = text.detail?.toWidgetText(),
        band = text.band,
        bandNight = text.bandNight,
        index = text.index?.let { TileIndex(it.value, it.scale) },
    )
}

private val ENVIRONMENT_ICONS =
    mapOf(
        TelemetryReading.Temperature to R.drawable.widget_ic_thermostat,
        TelemetryReading.Humidity to R.drawable.widget_ic_water_drop,
        TelemetryReading.Pressure to R.drawable.widget_ic_compress,
        TelemetryReading.DewPoint to R.drawable.widget_ic_dew_point,
        TelemetryReading.GasResistance to R.drawable.widget_ic_blur_on,
        TelemetryReading.Lux to R.drawable.widget_ic_light_mode,
        TelemetryReading.Wind to R.drawable.widget_ic_navigation,
        TelemetryReading.Rain to R.drawable.widget_ic_cloud,
        TelemetryReading.SoilTemperature to R.drawable.widget_ic_soil_temperature,
        TelemetryReading.SoilMoisture to R.drawable.widget_ic_soil_moisture,
        TelemetryReading.Radiation to R.drawable.widget_ic_radioactive,
        TelemetryReading.Weight to R.drawable.widget_ic_scale,
    )

/** The IAQ and every air quality reading share the air icon. */
@DrawableRes
private fun telemetryIcon(reading: TelemetryReading): Int = when (reading) {
    is TelemetryReading.PowerVoltage -> R.drawable.widget_ic_bolt
    is TelemetryReading.PowerCurrent -> R.drawable.widget_ic_power
    else -> ENVIRONMENT_ICONS[reading] ?: R.drawable.widget_ic_air
}

private fun TelemetryText.toWidgetText(): WidgetText = when (this) {
    is TelemetryText.Literal -> WidgetText.Literal(text)
    is TelemetryText.Resource -> WidgetText.Resource(res, args.map { (it as? TelemetryText)?.toWidgetText() ?: it })
    is TelemetryText.Joined -> WidgetText.Joined(parts.map { it.toWidgetText() }, separator)
}

/**
 * Splits "1,016 hPa" into the number and its unit at the first space, including the no-break spaces locale formatters
 * use. A value with no space, or whose first part holds no digit, stays whole.
 */
private val SPACES = setOf(' ', '\u00A0', '\u202F')

/** The unit as the tile's second line starts: followed by a dot when the tile's own line follows it. */
internal fun unitLine(unit: String?, hasDetail: Boolean): String? = unit?.let { if (hasDetail) "$it · " else it }

internal fun splitUnit(value: String): Pair<String, String?> {
    // A grouping space sits between digits ("1 016 hPa"); the unit's space is the first one not followed by a digit.
    val space =
        value.indices.firstOrNull { i ->
            value[i] in SPACES && value.getOrNull(i + 1)?.isDigit() != true
        } ?: -1
    val number = if (space > 0) value.substring(0, space) else return value to null
    return if (number.any { it.isDigit() }) number to value.substring(space + 1).trim() else value to null
}

/**
 * One tile as the widget draws it. [value] is null for a reading the node has stopped sending, which shows a dash.
 * [detail] is the tile's own second line, with a dot in [band] when the line names a band, or [bandNight] in a dark
 * theme when the band has its own dark tone.
 */
internal data class TelemetryTile(
    @DrawableRes val icon: Int,
    val label: WidgetText,
    val value: WidgetText?,
    val detail: WidgetText? = null,
    val band: Color? = null,
    val bandNight: Color? = null,
    val index: TileIndex? = null,
)

/** [value] on [scale], drawn as a gradient bar under the tile's line. */
internal data class TileIndex(val value: Int, val scale: IndexScale)

/** The value as drawn: a reading the node has stopped sending shows [MISSING_VALUE]. */
internal fun TelemetryTile.shownValue(): WidgetText = value ?: MISSING_VALUE.asText()

/** What a screen reader announces for the tile: the label and value, then its own line. */
internal fun TelemetryTile.description(): WidgetText = WidgetText.Joined(
    listOfNotNull(WidgetText.Joined(listOf(label, shownValue()), " "), detail),
    ", ",
)
