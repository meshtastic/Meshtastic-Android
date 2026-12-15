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

import android.content.res.Resources
import android.icu.util.LocaleData
import android.icu.util.ULocale
import android.os.Build
import androidx.core.text.util.LocalePreferences
import java.util.Locale

private fun platformSystemLocales(): List<Locale> {
    val locales = Resources.getSystem().configuration.locales
    return (0 until locales.size()).map { locales[it] }
}

internal fun Locale.withSystemRegionIfMissing(): Locale = withSystemRegionIfMissing(::platformSystemLocales)

actual fun getSystemMeasurementSystem(): MeasurementSystem = resolveMeasurementSystem(
    locale = Locale.getDefault(),
    systemLocales = ::platformSystemLocales,
    sdkInt = Build.VERSION.SDK_INT,
    icuBucket = { locale ->
        when (LocaleData.getMeasurementSystem(ULocale.forLocale(locale))) {
            LocaleData.MeasurementSystem.SI -> IcuMeasurementBucket.SI
            LocaleData.MeasurementSystem.US -> IcuMeasurementBucket.US
            LocaleData.MeasurementSystem.UK -> IcuMeasurementBucket.UK
            else -> IcuMeasurementBucket.OTHER
        }
    },
)

// LocalePreferences resolves from CLDR data and, on Android 14+, the user's Regional preferences
// override. Kelvin (a valid regional preference) falls back to Celsius, which the app can display.
// The same region fill as distance, so a language-only app locale cannot split the two systems.
actual fun getSystemTemperatureUnit(): TemperatureUnit = resolveTemperatureUnit(
    locale = Locale.getDefault(),
    systemLocales = ::platformSystemLocales,
    preferredUnit = { locale ->
        when (LocalePreferences.getTemperatureUnit(locale)) {
            LocalePreferences.TemperatureUnit.FAHRENHEIT -> TemperatureUnit.FAHRENHEIT
            else -> TemperatureUnit.CELSIUS
        }
    },
)
