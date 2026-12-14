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

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/**
 * The region fill shared by the distance and temperature lookups. CLDR unitPreferenceData lists US, BS, BZ, KY, PR and
 * PW as Fahrenheit regions; the fake preference below mirrors that, so these cases pin what this app hands the
 * platform, not LocalePreferences' data.
 */
class LocaleResolutionTest {

    private val fahrenheitRegions = setOf("US", "BS", "BZ", "KY", "PR", "PW")

    private fun temperatureFor(
        appLocale: String,
        vararg systemTags: String,
        seen: MutableList<Locale> = mutableListOf(),
    ) = resolveTemperatureUnit(
        locale = Locale.forLanguageTag(appLocale),
        systemLocales = { systemTags.map(Locale::forLanguageTag) },
        preferredUnit = { locale ->
            seen += locale
            if (locale.country in fahrenheitRegions) TemperatureUnit.FAHRENHEIT else TemperatureUnit.CELSIUS
        },
    )

    // The in-app language picker offers bare tags like "en". Temperature takes the region from the
    // system configuration then, the same as distance, so picking a language cannot split the two.
    @Test
    fun `region-less app language takes the temperature region from the device`() {
        assertEquals(TemperatureUnit.FAHRENHEIT, temperatureFor("en", "en-US"))
        assertEquals(TemperatureUnit.CELSIUS, temperatureFor("en", "fr-FR"))
    }

    @Test
    fun `the first system locale that has a region supplies it`() {
        val seen = mutableListOf<Locale>()
        temperatureFor("en", "en", "fr-FR", "en-US", seen = seen)

        assertEquals(listOf("FR"), seen.map { it.country })
    }

    @Test
    fun `an app locale that has a region never consults the system`() {
        val seen = mutableListOf<Locale>()
        val unit =
            resolveTemperatureUnit(
                locale = Locale.forLanguageTag("en-GB"),
                systemLocales = { error("system locales read despite an app region") },
                preferredUnit = {
                    seen += it
                    TemperatureUnit.CELSIUS
                },
            )

        assertEquals(TemperatureUnit.CELSIUS, unit)
        assertEquals("GB", seen.single().country)
    }

    // Android 14 regional preferences surface as the "mu" extension; filling the region must not drop it.
    @Test
    fun `filling the region keeps the unicode extensions`() {
        val filled = Locale.forLanguageTag("en-u-mu-celsius").withSystemRegionIfMissing { listOf(Locale.US) }

        assertEquals("US", filled.country)
        assertEquals("celsius", filled.getUnicodeLocaleType("mu"))
    }

    @Test
    fun `no region anywhere leaves the locale untouched`() {
        val locale = Locale.forLanguageTag("en")

        assertSame(locale, locale.withSystemRegionIfMissing { listOf(Locale.forLanguageTag("en"), Locale.ENGLISH) })
    }
}
