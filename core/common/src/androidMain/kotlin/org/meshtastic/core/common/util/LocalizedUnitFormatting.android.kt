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
package org.meshtastic.core.common.util

import android.icu.number.LocalizedNumberFormatter
import android.icu.number.NumberFormatter
import android.icu.number.Precision
import android.os.Build
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import java.util.Locale

/**
 * Formatters are immutable and reusable but not free to build; the working set is tiny (locale × system × usage), so a
 * map keyed by all three amortizes construction across every node card on a scrolling list. Copy-on-write over an
 * atomic reference: a race can build the same formatter twice, and either result is equivalent.
 */
private val formatterCache = atomic(mapOf<String, LocalizedNumberFormatter>())

private inline fun cachedFormatter(key: String, build: () -> LocalizedNumberFormatter): LocalizedNumberFormatter {
    formatterCache.value[key]?.let {
        return it
    }
    val built = build()
    formatterCache.update { it + (key to built) }
    return built
}

actual fun formatLengthLocalized(meters: Double, system: MeasurementSystem): String? =
    formatWithUsage(lengthSpec(meters, system))

actual fun formatElevationLocalized(meters: Double, system: MeasurementSystem): String? {
    // Precision.integer() is API 33 alongside usage(); below, the fallback is the engine.
    val spec = elevationSpec(meters, system)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || spec == null) return null

    return runCatching {
        val locale = unitsLocale(spec)
        val formatter =
            cachedFormatter("${locale.toLanguageTag()}|elevation|${spec.unit}") {
                NumberFormatter.with().unit(spec.unit.toMeasureUnit()).precision(Precision.integer()).locale(locale)
            }
        formatter.format(spec.value).toString()
    }
        .getOrNull()
}

actual fun formatSpeedLocalized(metersPerSecond: Double, system: MeasurementSystem): String? =
    formatWithUsage(speedSpec(metersPerSecond, system))

actual fun formatRainfallLocalized(millimeters: Double, system: MeasurementSystem): String? =
    formatWithUsage(rainfallSpec(millimeters, system))

private fun formatWithUsage(spec: IcuUnitsSpec?): String? {
    // usage() is API 33; below that the caller's hand-rolled fallback is the engine.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || spec == null) return null

    return runCatching {
        val locale = unitsLocale(spec)
        val formatter =
            cachedFormatter("${locale.toLanguageTag()}|${spec.usage}|${spec.unit}") {
                NumberFormatter.with().usage(spec.usage).unit(spec.unit.toMeasureUnit()).locale(locale)
            }
        formatter.format(spec.value).toString()
    }
        .getOrNull()
}

/**
 * The formatting locale: the device region fills a region-less app language (see [getSystemMeasurementSystem]), and the
 * resolved system rides the `ms` Unicode keyword so CLDR's unit choice always agrees with the provider — including the
 * user's in-app override.
 */
private fun unitsLocale(spec: IcuUnitsSpec): Locale {
    val base = Locale.getDefault().withSystemRegionIfMissing()
    return Locale.Builder()
        .setLocale(base)
        .setUnicodeLocaleKeyword(MEASUREMENT_SYSTEM_EXTENSION, spec.measurementSystemKeyword)
        .build()
}
