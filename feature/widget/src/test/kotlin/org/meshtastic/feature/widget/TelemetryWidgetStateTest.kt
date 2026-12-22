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

import androidx.datastore.preferences.core.mutablePreferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.widget.TelemetryLastKnown
import org.meshtastic.core.model.widget.TelemetryLog
import org.meshtastic.core.model.widget.TelemetryReading
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.model.widget.telemetrySnapshot
import org.meshtastic.core.model.widget.telemetryWidgetState
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.proto.Telemetry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
    fun `last known readings survive the round trip through widget state`() {
        val node =
            telemetryNode(
                environment = weather,
                airQuality = airQuality { co2 = 0 },
                power = power { ch2_voltage = 5.1f },
                powerChannelLabels = listOf("Solar", "Battery"),
            )
        val known =
            TelemetryLastKnown.of(
                node,
                telemetrySnapshot(node, TelemetryLog.of(listOf(row(NOW, environment = weather)), NOW)),
            )
        val prefs = mutablePreferencesOf().apply { storeLastKnown(known) }
        assertEquals(known, prefs.lastKnownTelemetry())
    }

    @Test
    fun `a node with no channel labels reads back unchanged`() {
        val node = telemetryNode(power = power { ch1_voltage = 3.3f }, powerChannelLabels = listOf(""))
        val known = TelemetryLastKnown.of(node, telemetrySnapshot(node, TelemetryLog()))
        val prefs = mutablePreferencesOf().apply { storeLastKnown(known) }
        assertEquals(known, prefs.lastKnownTelemetry())
    }

    @Test
    fun `the picker offers telemetry nodes with ours first and defaults to ours`() {
        val ours = telemetryNode(num = 1, environment = weather, lastHeard = 10)
        val newer = telemetryNode(num = 2, power = power { ch1_voltage = 3.3f }, lastHeard = 20)
        val silent = testNode(3, lastHeard = 30)
        val nodes = listOf(silent, newer, ours)
        assertEquals(listOf(1, 2), telemetryCandidates(nodes, ourNodeNum = 1).map { it.num })
        assertEquals(1, defaultTelemetryNode(nodes, ourNodeNum = 1)?.num)
        assertNull(defaultTelemetryNode(nodes, ourNodeNum = 3))
    }

    @Test
    fun `the picker query matches long name short name and id among telemetry nodes only`() {
        val solar = telemetryNode(num = 0x11, environment = weather, lastHeard = 10)
        val ridge = telemetryNode(num = 0x22, power = power { ch1_voltage = 3.3f }, lastHeard = 20)
        val silent = testNode(0x33, lastHeard = 30)
        val nodes = listOf(silent, ridge, solar)
        fun found(query: String) = telemetryCandidates(nodes, ourNodeNum = null, query).map { it.num }

        assertEquals(listOf(0x11), found(solar.user.long_name.uppercase()))
        assertEquals(listOf(0x22), found(ridge.user.short_name.lowercase()))
        assertEquals(listOf(0x22), found(" !00000022 "))
        assertEquals(listOf(0x22, 0x11), found(" "))
        assertEquals(emptyList(), found(silent.user.id))
        assertEquals(emptyList(), found("zzz"))
    }

    @Test
    fun `a value splits from its unit only after a number`() {
        assertEquals("1,016" to "hPa", splitUnit("1,016 hPa"))
        assertEquals("9.4" to "mph", splitUnit("9.4\u00A0mph"))
        assertEquals("21°C" to null, splitUnit("21°C"))
        assertEquals("1\u202F016" to "hPa", splitUnit("1\u202F016\u00A0hPa"))
        assertEquals("1 016" to "hPa", splitUnit("1 016 hPa"))
        assertEquals(MISSING_VALUE to null, splitUnit(MISSING_VALUE))
    }

    @Test
    fun `saving settings for a new node forgets the old node's readings and starts on page one`() {
        val prefs =
            mutablePreferencesOf().apply {
                storeTelemetrySettings(1, emptySet())
                putReadingSet(TELEMETRY_SEEN_KEY, setOf(TelemetryReading.Rain))
                this[TELEMETRY_PAGE_KEY] = 2
                storeTelemetrySettings(2, setOf(TelemetryReading.Lux))
            }
        assertEquals(2, prefs[TELEMETRY_NODE_NUM_KEY])
        assertEquals(setOf(TelemetryReading.Lux), prefs.readingSet(TELEMETRY_HIDDEN_KEY))
        assertEquals(emptySet(), prefs.readingSet(TELEMETRY_SEEN_KEY))
        assertEquals(0, prefs[TELEMETRY_PAGE_KEY])
    }

    @Test
    fun `saving settings for the same node keeps the readings it has seen`() {
        val prefs =
            mutablePreferencesOf().apply {
                storeTelemetrySettings(1, emptySet())
                putReadingSet(TELEMETRY_SEEN_KEY, setOf(TelemetryReading.Rain))
                storeTelemetrySettings(1, setOf(TelemetryReading.PowerCurrent(3)))
            }
        assertEquals(setOf(TelemetryReading.Rain), prefs.readingSet(TELEMETRY_SEEN_KEY))
        assertEquals(setOf(TelemetryReading.PowerCurrent(3)), prefs.readingSet(TELEMETRY_HIDDEN_KEY))
    }

    @Test
    fun `remembering readings adds to the stored set instead of replacing it`() {
        val node = telemetryNode(environment = weather)
        val known = TelemetryLastKnown.of(node, telemetrySnapshot(node, TelemetryLog()))
        val prefs =
            mutablePreferencesOf().apply {
                storeTelemetrySettings(node.num, emptySet())
                rememberReported(node.num, setOf(TelemetryReading.Lux), known)
                rememberReported(node.num, setOf(TelemetryReading.Temperature), known)
            }
        assertEquals(setOf(TelemetryReading.Lux, TelemetryReading.Temperature), prefs.readingSet(TELEMETRY_SEEN_KEY))
        assertEquals(known, prefs.lastKnownTelemetry())
    }

    @Test
    fun `readings for a node setup has moved away from are not remembered`() {
        val node = telemetryNode(num = 1, environment = weather)
        val known = TelemetryLastKnown.of(node, telemetrySnapshot(node, TelemetryLog()))
        val prefs =
            mutablePreferencesOf().apply {
                storeTelemetrySettings(2, emptySet())
                rememberReported(1, setOf(TelemetryReading.Rain), known)
            }
        assertEquals(emptySet(), prefs.readingSet(TELEMETRY_SEEN_KEY))
        assertNull(prefs.lastKnownTelemetry())
    }

    @Test
    fun `the redraw key follows what the widget shows and ignores last heard`() {
        val node = telemetryNode(environment = weather, powerChannelLabels = listOf("Solar"))
        assertEquals(node.telemetryKey(), node.copy(lastHeard = node.lastHeard + 60).telemetryKey())
        val changes =
            listOf(
                node.copy(environmentMetrics = environment { temperature = 3f }),
                node.copy(airQualityMetrics = airQuality { co2 = 400 }),
                node.copy(powerMetrics = power { ch1_voltage = 4f }),
                node.copy(powerChannelLabels = listOf("Battery")),
                node.copy(user = node.user.newBuilder().short_name("NEW").build()),
            )
        changes.forEach { assertTrue(it.telemetryKey() != node.telemetryKey()) }
    }

    @Test
    fun `a tap opens power metrics only when power is all the widget shows`() {
        val power = power { ch1_voltage = 12f }
        assertEquals("power", metricsScreen(showing(telemetryNode(power = power))))
        assertEquals("environment", metricsScreen(showing(telemetryNode(environment = weather, power = power))))
        assertEquals("environment", metricsScreen(showing(telemetryNode(airQuality = airQuality { co2 = 500 }))))
    }

    @Test
    fun `the page button wraps to the first page`() {
        assertEquals(1, TelemetryPageAction.nextPage(0, 3))
        assertEquals(0, TelemetryPageAction.nextPage(2, 3))
        // A page stored before readings were hidden counts against the pages there are now.
        assertEquals(2, TelemetryPageAction.nextPage(4, 3))
        assertEquals(0, TelemetryPageAction.nextPage(null, 1))
    }

    @Test
    fun `the log is summed up on the default dispatcher and not where the widget collects it`() = runTest {
        val collector = UnconfinedTestDispatcher(testScheduler)
        val logs =
            object : MeshLogRepository by FakeMeshLogRepository() {
                override fun getTelemetryFrom(nodeNum: Int): Flow<List<Telemetry>> =
                    flowOf(listOf(row(NOW, environment = weather)))
            }
        val dataSource =
            TelemetryWidgetDataSource(
                FakeNodeRepository(),
                logs,
                FakeLocaleUnitsProvider(),
                object : ApplicationCoroutineScope, CoroutineScope by backgroundScope {},
                CoroutineDispatchers(io = collector, main = collector, default = StandardTestDispatcher(testScheduler)),
            )
        val seen = mutableListOf<TelemetryLog>()
        backgroundScope.launch(collector) { dataSource.log(1).collect(seen::add) }
        assertEquals(emptyList(), seen)
        testScheduler.runCurrent()
        assertTrue(TelemetryReading.Temperature in seen.single().reported)
    }
}
