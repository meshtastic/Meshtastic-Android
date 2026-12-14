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
@file:Suppress("MatchingDeclarationName")

package org.meshtastic.core.common.util

import java.util.Locale

/** ICU's measurement-system buckets, as the platform lookup reports them. [OTHER] is anything ICU cannot classify. */
internal enum class IcuMeasurementBucket {
    SI,
    US,
    UK,
    OTHER,
}

private const val ICU_MEASUREMENT_SYSTEM_MIN_SDK = 28

internal fun resolveMeasurementSystem(
    locale: Locale,
    systemLocales: () -> List<Locale>,
    sdkInt: Int,
    icuBucket: (Locale) -> IcuMeasurementBucket,
): MeasurementSystem {
    val override = measurementSystemOverride(locale.getUnicodeLocaleType(MEASUREMENT_SYSTEM_EXTENSION))
    if (override != null) return override

    val resolved = locale.withSystemRegionIfMissing(systemLocales)

    // getMeasurementSystem is API 28+; below that the region table is the only source available.
    return if (sdkInt < ICU_MEASUREMENT_SYSTEM_MIN_SDK) {
        measurementSystemForRegion(resolved.country)
    } else {
        when (icuBucket(resolved)) {
            IcuMeasurementBucket.SI -> MeasurementSystem.METRIC

            IcuMeasurementBucket.US -> MeasurementSystem.IMPERIAL

            // The UK measures road distance in miles, so it groups with imperial for distance; its Celsius
            // temperatures come from getSystemTemperatureUnit().
            IcuMeasurementBucket.UK -> MeasurementSystem.IMPERIAL

            // Never fall through to imperial: that is what made a region-less locale print feet for most of the world.
            IcuMeasurementBucket.OTHER -> MeasurementSystem.METRIC
        }
    }
}

internal fun resolveTemperatureUnit(
    locale: Locale,
    systemLocales: () -> List<Locale>,
    preferredUnit: (Locale) -> TemperatureUnit,
): TemperatureUnit = preferredUnit(locale.withSystemRegionIfMissing(systemLocales))

/**
 * Returns this locale with the device's region filled in when it carries none.
 *
 * [Locale.getDefault] is the *app* locale, and the in-app language picker offers bare tags like `en`. ICU completes a
 * missing region from likely-subtags, which turns `en` into `en_US` — so choosing English in Settings silently switched
 * a user in a metric country to feet. Picking a language must not pick a measurement system, so the region comes from
 * the system configuration, which no per-app locale overrides.
 */
internal fun Locale.withSystemRegionIfMissing(systemLocales: () -> List<Locale>): Locale {
    if (country.isNotEmpty()) return this

    val region = systemLocales().map { it.country }.firstOrNull { it.isNotEmpty() }

    // Builder rejects locales carrying legacy or ill-formed fields, and a system locale can lack a
    // region of its own; the unmodified locale is the safe answer in both cases.
    return region?.let { code -> runCatching { Locale.Builder().setLocale(this).setRegion(code).build() }.getOrNull() }
        ?: this
}
