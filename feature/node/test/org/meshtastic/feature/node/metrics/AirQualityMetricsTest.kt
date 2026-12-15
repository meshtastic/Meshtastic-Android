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
package org.meshtastic.feature.node.metrics

import org.meshtastic.proto.AirQualityMetrics
import org.meshtastic.proto.Telemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests for the air-quality chart's value extraction ([AirQuality.getValue]).
 *
 * Locks the BUG B fix: a present-and-zero reading (a PM sensor in clean air reports 0 µg/m³) must be plotted, while a
 * genuinely absent field stays null so the metric is neither charted nor offered as a selectable chip. Also pins the
 * assumption that a partial-sensor node (e.g. CO2 only) leaves the other fields unset/null rather than zero.
 */
class AirQualityMetricsTest {

    private fun telemetry(aq: AirQualityMetrics) =
        Telemetry.Builder().also { wb -> wb.air_quality_metrics = aq }.build()

    @Test
    fun `getValue returns present non-zero readings`() {
        val t =
            telemetry(
                AirQualityMetrics.Builder()
                    .also { wb ->
                        wb.pm10_standard = 1
                        wb.pm25_standard = 2
                        wb.pm100_standard = 3
                        wb.co2 = 800
                    }
                    .build(),
            )
        assertEquals(1f, AirQuality.PM1_0.getValue(t))
        assertEquals(2f, AirQuality.PM2_5.getValue(t))
        assertEquals(3f, AirQuality.PM10.getValue(t))
        assertEquals(800f, AirQuality.CO2.getValue(t))
    }

    @Test
    fun `getValue plots a present-zero reading instead of suppressing it`() {
        // BUG B regression: clean air reads 0 µg/m³ and must chart as 0f, not be dropped to null.
        val t =
            telemetry(
                AirQualityMetrics.Builder()
                    .also { wb ->
                        wb.pm10_standard = 0
                        wb.pm25_standard = 0
                        wb.pm100_standard = 0
                        wb.co2 = 0
                    }
                    .build(),
            )
        assertEquals(0f, AirQuality.PM1_0.getValue(t))
        assertEquals(0f, AirQuality.PM2_5.getValue(t))
        assertEquals(0f, AirQuality.PM10.getValue(t))
        assertEquals(0f, AirQuality.CO2.getValue(t))
    }

    @Test
    fun `getValue returns null for an absent field so a partial-sensor node does not chart spurious series`() {
        // A CO2-only node leaves the PM fields unset (Wire decodes an unset optional uint32 to null).
        val t = telemetry(AirQualityMetrics.Builder().also { wb -> wb.co2 = 450 }.build())
        assertNull(AirQuality.PM1_0.getValue(t))
        assertNull(AirQuality.PM2_5.getValue(t))
        assertNull(AirQuality.PM10.getValue(t))
        assertEquals(450f, AirQuality.CO2.getValue(t))
    }

    @Test
    fun `getValue returns null for every series when there are no air quality metrics`() {
        val t = Telemetry.Builder().build()
        AirQuality.entries.forEach {
            assertNull(it.getValue(t), "${it.name} should be null without air_quality_metrics")
        }
    }

    @Test
    fun `metricsWithData drops selected series that have no reading so the legend is not ever-present`() {
        // Issue 5873, CO2-only node: PM2.5 is default-selected but never reported, so it must not survive into the
        // legend.
        val co2Only = listOf(sample(AirQualityMetrics.Builder().also { wb -> wb.co2 = 450 }.build()))
        assertEquals(listOf(AirQuality.CO2), metricsWithData(listOf(AirQuality.PM2_5, AirQuality.CO2), co2Only))
    }

    @Test
    fun `metricsWithData keeps a series once it has any reading in the frame`() {
        val mixed =
            listOf(
                sample(AirQualityMetrics.Builder().also { wb -> wb.co2 = 450 }.build()),
                sample(AirQualityMetrics.Builder().also { wb -> wb.pm25_standard = 8 }.build()),
            )
        assertEquals(
            listOf(AirQuality.PM2_5, AirQuality.CO2),
            metricsWithData(listOf(AirQuality.PM2_5, AirQuality.CO2), mixed),
        )
    }

    @Test
    fun `a node reporting only the VOC and NOx indexes offers both as chart series`() {
        val indexesOnly =
            listOf(
                sample(
                    AirQualityMetrics.Builder()
                        .also { wb ->
                            wb.pm_voc_idx = 120f
                            wb.pm_nox_idx = 3f
                        }
                        .build(),
                ),
            )
        assertEquals(listOf(AirQuality.VOC, AirQuality.NOX), metricsWithData(AirQuality.entries, indexesOnly))
        assertEquals(120f, AirQuality.VOC.getValue(indexesOnly.single()))
        assertEquals(3f, AirQuality.NOX.getValue(indexesOnly.single()))
    }

    @Test
    fun `with an AQI the log starts on the indexes and CO2 without the particulates`() {
        val available = listOf(AirQuality.AQI, AirQuality.CO2, AirQuality.PM2_5, AirQuality.PM1_0, AirQuality.PM10)
        assertEquals(setOf(AirQuality.AQI, AirQuality.CO2), defaultAirQualitySelection(available))
    }

    @Test
    fun `without an AQI the log starts on PM2 5 and CO2`() {
        val available = listOf(AirQuality.CO2, AirQuality.PM2_5, AirQuality.PM1_0, AirQuality.PM10)
        assertEquals(setOf(AirQuality.CO2, AirQuality.PM2_5), defaultAirQualitySelection(available))
    }

    @Test
    fun `a stored choice beats the default in both directions`() {
        val available = listOf(AirQuality.AQI, AirQuality.CO2, AirQuality.PM2_5)
        val defaults = defaultAirQualitySelection(available)
        val choices = mapOf(AirQuality.PM2_5.name to true, AirQuality.CO2.name to false)
        assertEquals(setOf(AirQuality.AQI, AirQuality.PM2_5), shownSeries(available, defaults, choices) { it.name })
    }

    @Test
    fun `the log hides particulates behind an AQI unless the user shows them`() {
        assertFalse(showInAirQualityLog(AirQuality.PM10, emptyMap(), hasAqi = true))
        assertTrue(showInAirQualityLog(AirQuality.PM10, emptyMap(), hasAqi = false))
        assertTrue(showInAirQualityLog(AirQuality.PM10, mapOf(AirQuality.PM10.name to true), hasAqi = true))
    }

    @Test
    fun `a node with none of the preferred series still opens to a chart`() {
        assertEquals(setOf(AirQuality.PM1_0), defaultAirQualitySelection(listOf(AirQuality.PM1_0)))
    }

    @Test
    fun `a non-finite VOC or NOx index is not plotted`() {
        val t =
            telemetry(
                AirQualityMetrics.Builder()
                    .also { wb ->
                        wb.pm_voc_idx = Float.NaN
                        wb.pm_nox_idx = Float.POSITIVE_INFINITY
                    }
                    .build(),
            )
        assertNull(AirQuality.VOC.getValue(t))
        assertNull(AirQuality.NOX.getValue(t))
    }

    // --- AQI series (issue #6381): derived from PM2.5 history, not carried by the telemetry proto ---

    @Test
    fun `getValue for AQI comes from the sample derived value rather than the telemetry`() {
        val t = telemetry(AirQualityMetrics.Builder().also { wb -> wb.pm25_standard = 25 }.build())
        assertNull(AirQuality.AQI.getValue(t), "AQI is not a proto field, so a bare Telemetry has none")
        assertEquals(78f, AirQuality.AQI.getValue(AirQualitySample(t, aqi = 78)))
        assertNull(AirQuality.AQI.getValue(AirQualitySample(t, aqi = null)))
    }

    @Test
    fun `getValue for AQI plots a zero AQI instead of suppressing it`() {
        // Pristine air is AQI 0 - a real value, and the same present-and-zero rule the PM series follow.
        assertEquals(
            0f,
            AirQuality.AQI.getValue(AirQualitySample(telemetry(AirQualityMetrics.Builder().build()), aqi = 0)),
        )
    }

    @Test
    fun `withNowCastAqi returns samples ascending by time regardless of input order`() {
        // The list view feeds newest-first data in; the chart needs oldest-first.
        val newestFirst = (3 downTo 0).map { hourlyTelemetry(it, pm25 = 10) }
        assertEquals(listOf(0, 1, 2, 3).map { HOUR * it }, withNowCastAqi(newestFirst).map { it.telemetry.time })
    }

    @Test
    fun `withNowCastAqi leaves the earliest sample without an AQI and fills in later ones`() {
        val samples = withNowCastAqi((0..3).map { hourlyTelemetry(it, pm25 = 10) })
        assertNull(samples.first().aqi, "one hour of history is below EPA's minimum-data rule")
        // 2024 EPA table: a steady 10 µg/m³ is AQI 53 (Moderate).
        assertEquals(listOf(53, 53, 53), samples.drop(1).map { it.aqi })
        assertEquals(listOf(AirQuality.AQI), metricsWithData(listOf(AirQuality.AQI), samples))
    }

    @Test
    fun `withNowCastAqi gives a CO2-only node no AQI so the series is never offered`() {
        val co2Only =
            (0..3).map { hour ->
                Telemetry.Builder()
                    .also { wb ->
                        wb.time = HOUR * hour
                        wb.air_quality_metrics = AirQualityMetrics.Builder().also { wb -> wb.co2 = 450 }.build()
                    }
                    .build()
            }
        val samples = withNowCastAqi(co2Only)
        assertEquals(emptyList(), samples.mapNotNull { it.aqi })
        assertEquals(emptyList(), metricsWithData(listOf(AirQuality.AQI), samples))
    }

    @Test
    fun `withNowCastAqi skips samples whose PM2_5 is absent without shifting the others' values`() {
        // A CO2-only sample interleaved with PM2.5 samples must not consume an entry of the AQI series.
        val telemetries =
            listOf(
                hourlyTelemetry(0, pm25 = 10),
                Telemetry.Builder()
                    .also { wb ->
                        wb.time = HOUR
                        wb.air_quality_metrics = AirQualityMetrics.Builder().also { wb -> wb.co2 = 450 }.build()
                    }
                    .build(),
                hourlyTelemetry(2, pm25 = 10),
                hourlyTelemetry(3, pm25 = 10),
            )
        val samples = withNowCastAqi(telemetries)
        assertNull(samples[1].aqi, "a sample with no PM2.5 reading gets no AQI")
        assertEquals(53, samples[3].aqi)
    }

    private fun hourlyTelemetry(hoursFromStart: Int, pm25: Int) = Telemetry.Builder()
        .also { wb ->
            wb.time = HOUR * hoursFromStart
            wb.air_quality_metrics = AirQualityMetrics.Builder().also { wb -> wb.pm25_standard = pm25 }.build()
        }
        .build()

    private fun sample(aq: AirQualityMetrics, aqi: Int? = null) = AirQualitySample(telemetry(aq), aqi)

    private companion object {
        const val HOUR = 3600
    }
}
