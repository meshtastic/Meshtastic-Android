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

/**
 * Units follow the phone, and the phone is metric almost everywhere. Every case here used to produce feet: a
 * region-less app locale that ICU completed to `en_US`, a measurement-system override the region lookup discarded, and
 * an `else` branch that made imperial the fallback for anything unrecognized.
 *
 * The ICU lookup is replaced by CLDR's measurementData buckets (US, LR and MM are US; GB is UK; every other region is
 * SI), so these cases pin what this app does with the answer, not ICU's data.
 */
class MeasurementSystemTest {

    private fun cldrBucket(locale: Locale): IcuMeasurementBucket = when (locale.country) {
        "US",
        "LR",
        "MM",
        -> IcuMeasurementBucket.US

        "GB" -> IcuMeasurementBucket.UK

        else -> IcuMeasurementBucket.SI
    }

    private fun measurementSystemFor(
        appLocale: String,
        systemQualifiers: String,
        sdkInt: Int = LATEST_SDK,
        icuBucket: (Locale) -> IcuMeasurementBucket = ::cldrBucket,
    ): MeasurementSystem = resolveMeasurementSystem(
        locale = Locale.forLanguageTag(appLocale),
        systemLocales = { listOf(Locale.forLanguageTag(systemQualifiers)) },
        sdkInt = sdkInt,
        icuBucket = icuBucket,
    )

    // The reported bug: the in-app language picker offers a bare "en", which becomes the process
    // default locale. ICU completes it to en_US, so a user in Indonesia was shown feet.
    @Test
    fun `region-less app language keeps the device region`() {
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor(appLocale = "en", systemQualifiers = "id-ID"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor(appLocale = "en", systemQualifiers = "fr-FR"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor(appLocale = "fr", systemQualifiers = "id-ID"))
    }

    @Test
    fun `region-less app language still reports imperial on an imperial device`() {
        assertEquals(MeasurementSystem.IMPERIAL, measurementSystemFor(appLocale = "en", systemQualifiers = "en-US"))
    }

    // Android 16: Settings > System > Language & region > Measurement system.
    @Test
    fun `measurement-system override beats the region`() {
        assertEquals(
            MeasurementSystem.METRIC,
            measurementSystemFor(appLocale = "en-US-u-ms-metric", systemQualifiers = "en-US"),
        )
        assertEquals(
            MeasurementSystem.IMPERIAL,
            measurementSystemFor(appLocale = "fr-FR-u-ms-ussystem", systemQualifiers = "fr-FR"),
        )
        assertEquals(
            MeasurementSystem.IMPERIAL,
            measurementSystemFor(appLocale = "fr-FR-u-ms-uksystem", systemQualifiers = "fr-FR"),
        )
    }

    @Test
    fun `regions keep their own system`() {
        assertEquals(MeasurementSystem.IMPERIAL, measurementSystemFor("en-US", "en-US"))
        // The UK is its own bucket in ICU, and it measures road distance in miles.
        assertEquals(MeasurementSystem.IMPERIAL, measurementSystemFor("en-GB", "en-GB"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("en-ID", "id-ID"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("en-AU", "en-AU"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("en-CA", "en-CA"))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("de-DE", "de-DE"))
    }

    @Test
    fun `an ICU bucket nothing recognizes is metric`() {
        assertEquals(
            MeasurementSystem.METRIC,
            measurementSystemFor("en-US", "en-US", icuBucket = { IcuMeasurementBucket.OTHER }),
        )
    }

    @Test
    fun `the region-filled locale is what reaches the ICU lookup`() {
        val seen = mutableListOf<Locale>()
        measurementSystemFor(
            "en",
            "id-ID",
            icuBucket = {
                seen += it
                IcuMeasurementBucket.SI
            },
        )

        assertEquals(listOf("ID"), seen.map { it.country })
    }

    // Below API 28 android.icu has no getMeasurementSystem, so the lookup must not be touched.
    @Test
    fun `before API 28 the region table answers and ICU is never asked`() {
        val noIcu: (Locale) -> IcuMeasurementBucket = { error("ICU consulted below API 28") }

        assertEquals(MeasurementSystem.IMPERIAL, measurementSystemFor("en-US", "en-US", sdkInt = 27, icuBucket = noIcu))
        assertEquals(MeasurementSystem.IMPERIAL, measurementSystemFor("en-GB", "en-GB", sdkInt = 27, icuBucket = noIcu))
        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("en", "id-ID", sdkInt = 27, icuBucket = noIcu))
    }

    @Test
    fun `API 28 is the first level that asks ICU`() {
        assertEquals(
            MeasurementSystem.METRIC,
            measurementSystemFor("en-US", "en-US", sdkInt = 28, icuBucket = { IcuMeasurementBucket.SI }),
        )
    }

    @Test
    fun `an override is honored before any lookup`() {
        val noLookup: (Locale) -> IcuMeasurementBucket = { error("ICU consulted despite an override") }

        assertEquals(MeasurementSystem.METRIC, measurementSystemFor("en-US-u-ms-metric", "en-US", icuBucket = noLookup))
    }

    private companion object {
        const val LATEST_SDK = 34
    }
}
