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
package org.meshtastic.core.model.widget

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TelemetryWidgetStateTest {

    private val weather = environment {
        temperature = 21.5f
        relative_humidity = 48f
        barometric_pressure = 1016f
    }

    private fun showing(
        node: org.meshtastic.core.model.Node,
        history: List<org.meshtastic.proto.Telemetry> = emptyList(),
        hidden: Set<TelemetryReading> = emptySet(),
        seen: Set<TelemetryReading> = emptySet(),
    ) = assertIs<TelemetryWidgetState.Showing>(
        telemetryWidgetState(node.num, hidden, seen, inputsOf(node), TelemetryLog.of(history, NOW), now = NOW),
    )

    @Test
    fun `readings follow the design order across groups`() {
        val node =
            telemetryNode(
                environment = weather,
                airQuality = airQuality { co2 = 650 },
                power = power { ch1_voltage = 12.8f },
            )
        assertEquals(
            listOf(
                TelemetryReading.Temperature,
                TelemetryReading.Humidity,
                TelemetryReading.Pressure,
                TelemetryReading.DewPoint,
                TelemetryReading.Co2,
                TelemetryReading.PowerVoltage(0),
            ),
            showing(node).readings,
        )
    }

    // PM2.5 in the last two hours, enough for a NowCast AQI (EPA: 2 of the 3 most recent hours).
    private fun pmHistory(hoursAgo: Long = 0) = listOf(
        row(NOW - hoursAgo * 3_600 - 60, airQuality = airQuality { pm25_standard = 12 }),
        row(NOW - hoursAgo * 3_600 - 3_700, airQuality = airQuality { pm25_standard = 12 }),
    )

    private val sensirion = airQuality {
        pm10_standard = 8
        pm25_standard = 12
        pm100_standard = 15
        co2 = 650
        pm_voc_idx = 120f
        pm_nox_idx = 3f
    }

    @Test
    fun `indexes lead their group ahead of the raw readings they stand for`() {
        val node =
            telemetryNode(
                environment =
                environment {
                    gas_resistance = 50f
                    iaq = 40
                },
                airQuality = sensirion,
            )
        val state =
            assertIs<TelemetryWidgetState.Showing>(
                telemetryWidgetState(
                    node.num,
                    emptySet(),
                    emptySet(),
                    inputsOf(node),
                    TelemetryLog.of(pmHistory(), NOW),
                    now = NOW,
                    showRaw = true,
                ),
            )
        assertEquals(
            listOf(
                TelemetryReading.Iaq,
                TelemetryReading.GasResistance,
                TelemetryReading.Aqi,
                TelemetryReading.Voc,
                TelemetryReading.Nox,
                TelemetryReading.Co2,
                TelemetryReading.Pm25,
                TelemetryReading.Pm1,
                TelemetryReading.Pm10,
            ),
            state.readings,
        )
    }

    @Test
    fun `raw readings an index stands for start hidden behind it`() {
        val node =
            telemetryNode(
                environment =
                environment {
                    gas_resistance = 50f
                    iaq = 40
                },
                airQuality = sensirion,
            )
        assertEquals(
            listOf(
                TelemetryReading.Iaq,
                TelemetryReading.Aqi,
                TelemetryReading.Voc,
                TelemetryReading.Nox,
                TelemetryReading.Co2,
            ),
            showing(node, pmHistory()).readings,
        )
    }

    @Test
    fun `hiding the AQI brings back the particulates it stood for`() {
        val node = telemetryNode(airQuality = sensirion)
        assertEquals(
            listOf(
                TelemetryReading.Voc,
                TelemetryReading.Nox,
                TelemetryReading.Co2,
                TelemetryReading.Pm25,
                TelemetryReading.Pm1,
                TelemetryReading.Pm10,
            ),
            showing(node, pmHistory(), hidden = setOf(TelemetryReading.Aqi)).readings,
        )
    }

    @Test
    fun `once the AQI lapses its tile goes and the particulates return`() {
        val lapsed = pmHistory(hoursAgo = 13)
        val node = telemetryNode(airQuality = sensirion)
        val state = showing(node, lapsed, seen = setOf(TelemetryReading.Aqi))
        assertNull(state.snapshot.aqi)
        assertEquals(
            listOf(
                TelemetryReading.Voc,
                TelemetryReading.Nox,
                TelemetryReading.Co2,
                TelemetryReading.Pm25,
                TelemetryReading.Pm1,
                TelemetryReading.Pm10,
            ),
            state.readings,
        )
    }

    @Test
    fun `the AQI lapses when a clock hour starts with only one of the three most recent hours holding a reading`() {
        // design#53 rule 7: 2 of the 3 most recent clock hours. NOW starts an hour, so the readings fill the two before
        // it and the older one leaves the recent three when the next hour starts.
        assertEquals(NOW + 3_600, aqiLapse(pmHistory(), NOW, TimeZone.UTC))
        // One reading is short of the 2 of 3 recent hours, so there is no AQI to lapse.
        assertNull(aqiLapse(pmHistory().take(1), NOW, TimeZone.UTC))
    }

    @Test
    fun `the derived AQI is not stored with the last known readings`() {
        val node = telemetryNode(airQuality = sensirion)
        val state = showing(node, pmHistory())
        assertNotNull(state.snapshot.aqi)
        // A stored copy that kept it would never equal what reads back, and the widget would rewrite it every render.
        assertNull(TelemetryLastKnown.of(node, state.snapshot).snapshot.aqi)
    }

    @Test
    fun `a hidden reading is left out and the rest keep their order`() {
        val state = showing(telemetryNode(environment = weather), hidden = setOf(TelemetryReading.Humidity))
        assertEquals(
            listOf(TelemetryReading.Temperature, TelemetryReading.Pressure, TelemetryReading.DewPoint),
            state.readings,
        )
    }

    @Test
    fun `a reading the node stopped sending keeps its tile with no value`() {
        val now = telemetryNode(environment = weather)
        val earlier = row(NOW - 600, environment = environment { lux = 320f })
        val state = showing(now, history = listOf(earlier))
        assertTrue(TelemetryReading.Lux in state.readings)
        assertFalse(state.snapshot.hasValue(TelemetryReading.Lux))
    }

    @Test
    fun `a reading remembered by the instance keeps its tile after the log drops it`() {
        val state = showing(telemetryNode(environment = weather), seen = setOf(TelemetryReading.Rain))
        assertTrue(TelemetryReading.Rain in state.readings)
        assertFalse(state.snapshot.hasValue(TelemetryReading.Rain))
    }

    @Test
    fun `a reported zero is a value`() {
        val node =
            telemetryNode(
                environment = environment { soil_moisture = 0 },
                airQuality = airQuality { pm25_standard = 0 },
                power = power { ch1_current = 0f },
            )
        val snapshot = showing(node).snapshot
        assertEquals(0, snapshot.value(TelemetryReading.SoilMoisture))
        assertEquals(0, snapshot.value(TelemetryReading.Pm25))
        assertEquals(0f, snapshot.value(TelemetryReading.PowerCurrent(0)))
    }

    @Test
    fun `the log's sentinels read as absent`() {
        val logged = environment {
            temperature = Float.NaN
            iaq = Int.MIN_VALUE
        }
        assertEquals(emptySet(), TelemetryLog.of(listOf(row(NOW, environment = logged)), NOW).reported)
    }

    @Test
    fun `the newest matching log row dates the reading`() {
        val state =
            showing(telemetryNode(environment = weather), history = listOf(row(NOW - 300, environment = weather)))
        assertEquals((NOW - 300).toInt(), state.updatedAt)
        assertFalse(state.isStale)
    }

    @Test
    fun `a log row that does not match the node's values dates nothing`() {
        val older = environment { temperature = 19f }
        val state = showing(telemetryNode(environment = weather), history = listOf(row(NOW - 300, environment = older)))
        assertNull(state.updatedAt)
    }

    @Test
    fun `an undated group leaves the age unknown rather than taking an older group's time`() {
        val battery = power { ch1_voltage = 12.6f }
        val node = telemetryNode(environment = weather, power = battery)
        val history = listOf(row(NOW - 10_800, power = battery))
        val state = showing(node, history = history)
        assertNull(state.updatedAt)
        assertFalse(state.isStale)
    }

    @Test
    fun `a reading over two hours old is stale`() {
        val history = listOf(row(NOW - STALE_AFTER.inWholeSeconds - 1, environment = weather))
        assertTrue(showing(telemetryNode(environment = weather), history = history).isStale)
    }

    @Test
    fun `without a logged time a node unheard for two hours is stale`() {
        val quiet = telemetryNode(environment = weather, lastHeard = (NOW - STALE_AFTER.inWholeSeconds - 60).toInt())
        assertTrue(showing(quiet).isStale)
        assertFalse(showing(telemetryNode(environment = weather)).isStale)
    }

    @Test
    fun `an empty node DB shows the last known readings for the same node`() {
        val node = telemetryNode(num = 5, environment = weather)
        val known = TelemetryLastKnown.of(node, telemetrySnapshot(node, TelemetryLog()))
        val state = telemetryWidgetState(5, emptySet(), emptySet(), TelemetryWidgetInputs(), TelemetryLog(), known, NOW)
        assertEquals(weather, assertIs<TelemetryWidgetState.Showing>(state).snapshot.environment)
        assertEquals(
            TelemetryWidgetState.NodeNotFound,
            telemetryWidgetState(6, emptySet(), emptySet(), TelemetryWidgetInputs(), TelemetryLog(), known, NOW),
        )
    }

    @Test
    fun `a node missing from a populated DB is not found`() {
        val other = telemetryNode(num = 2, environment = weather)
        assertEquals(
            TelemetryWidgetState.NodeNotFound,
            telemetryWidgetState(9, emptySet(), emptySet(), inputsOf(other), TelemetryLog(), now = NOW),
        )
    }

    @Test
    fun `a long log leaves a render only the rows NowCast counts and the same AQI`() {
        // A reading a minute, steady enough that NowCast still gives its oldest three hours a say in the AQI.
        val history =
            List(5_000) { row(NOW - it * 60L, airQuality = airQuality { pm25_standard = if (it < 9 * 60) 50 else 40 }) }
        val log = TelemetryLog.of(history, NOW)
        assertTrue(log.recentPm25.size <= 13 * 60 + 1, "${log.recentPm25.size} rows kept")
        // Renders up to the next log change read the same summary.
        listOf(NOW, NOW + 3_599).forEach { now ->
            assertEquals(nowCastAqi(history, now, TimeZone.UTC), nowCastAqi(log.recentPm25, now, TimeZone.UTC))
        }
    }

    @Test
    fun `only the newest row of a group dates its reading`() {
        val history =
            listOf(
                row(NOW - 60, power = power { ch1_voltage = 5f }),
                row(NOW - 120, environment = environment { temperature = 19f }),
                row(NOW - 300, environment = weather),
            )
        assertNull(showing(telemetryNode(environment = weather), history).updatedAt)
    }
}
