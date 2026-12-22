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

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.SizeMode
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.TelemetryLog
import org.meshtastic.core.model.widget.TelemetryWidgetInputs
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.model.widget.telemetryWidgetState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.co2
import org.meshtastic.core.resources.dew_point
import org.meshtastic.core.resources.humidity
import org.meshtastic.core.resources.iaq
import org.meshtastic.core.resources.iaq_level_excellent
import org.meshtastic.core.resources.lux
import org.meshtastic.core.resources.micrograms_per_cubic_meter
import org.meshtastic.core.resources.pm2_5
import org.meshtastic.core.resources.ppm
import org.meshtastic.core.resources.temperature
import org.meshtastic.core.resources.widget_telemetry_dew
import org.meshtastic.core.resources.widget_telemetry_stale
import org.meshtastic.core.resources.widget_telemetry_updated
import org.meshtastic.core.resources.wind
import org.meshtastic.proto.Telemetry
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Telemetry widget decides at each breakpoint: tiles, pages, footer, marks and what a tap does. */
class TelemetryPlanTest {

    private val savedLocale = Locale.getDefault()

    @BeforeTest fun pinLocale() = Locale.setDefault(Locale.US)

    @AfterTest fun restoreLocale() = Locale.setDefault(savedLocale)

    private val pressure = "1,016"

    private fun plan(size: DpSize, state: TelemetryWidgetState.Showing = createMockTelemetryState(), page: Int = 0) =
        telemetryPlan(state, page, size)

    private fun TelemetryPlan.tiles(): List<TelemetryTile> = when (val body = body) {
        is TelemetryBody.Grid -> body.tiles.filterNotNull()
        is TelemetryBody.Row -> body.tiles
        is TelemetryBody.One -> listOf(body.tile)
        is TelemetryBody.Empty -> emptyList()
    }

    private fun TelemetryPlan.tile(label: StringResource): TelemetryTile =
        tiles().single { it.label == WidgetText.Resource(label) }

    private fun TelemetryTile.text(): String = assertIs<WidgetText.Literal>(value).text

    private fun String.text() = WidgetText.Literal(this)

    private fun stateOf(
        node: Node,
        inputs: TelemetryWidgetInputs = inputsOf(node),
        history: List<Telemetry> = emptyList(),
    ) = assertIs<TelemetryWidgetState.Showing>(
        telemetryWidgetState(node.num, emptySet(), emptySet(), inputs, TelemetryLog.of(history, NOW), now = NOW),
    )

    @Test
    fun `narrower than two columns shows the first reading only`() {
        val plan = plan(WidgetSizes.TELEMETRY_ONE_TALL)
        val body = assertIs<TelemetryBody.One>(plan.body)
        assertEquals(WidgetText.Resource(Res.string.temperature), body.tile.label)
        assertEquals("21°C".text(), body.tile.value)
        assertEquals("BCS1", plan.chip.shortName)
        assertTrue(plan.chipOnTop)
    }

    @Test
    fun `two to three cells wide under two rows shows two in a row`() {
        val plan = plan(WidgetSizes.TELEMETRY_ROW_TALL)
        val body = assertIs<TelemetryBody.Row>(plan.body)
        assertEquals(2, body.tiles.size)
        assertEquals("48%".text(), body.tiles[1].value)
        assertEquals(true, plan.footer?.showChip)
    }

    @Test
    fun `four cells wide under two rows shows four in a row`() {
        val body = assertIs<TelemetryBody.Row>(plan(WidgetSizes.TELEMETRY_WIDE_ROW_TALL).body)
        assertEquals(4, body.tiles.size)
        assertEquals("48%".text(), body.tiles[1].value)
        assertEquals(pressure, splitUnit(body.tiles[2].text()).first)
    }

    @Test
    fun `a one-row cell keeps four compact tiles`() {
        val body = assertIs<TelemetryBody.Row>(plan(WidgetSizes.TELEMETRY_WIDE_ROW).body)
        assertEquals(4, body.tiles.size)
        assertTrue(body.compact)
        assertEquals("21°C".text(), body.tiles[0].value)
    }

    @Test
    fun `two by two shows the first four readings and a page button for the rest`() {
        val plan = plan(WidgetSizes.TELEMETRY_GRID)
        val tiles = plan.tiles()
        assertEquals(4, tiles.size)
        assertEquals(listOf("21°C".text(), "48%".text()), tiles.take(2).map { it.value })
        assertEquals(pressure, splitUnit(tiles[2].text()).first)
        // The Dew Point tile and the humidity tile's own labeled line both carry the value.
        assertEquals("10°C".text(), plan.tile(Res.string.dew_point).value)
        assertEquals(WidgetText.Resource(Res.string.widget_telemetry_dew, listOf("10°C")), tiles[1].detail)
        assertFalse(tiles.any { it.label == WidgetText.Resource(Res.string.iaq) })
        assertEquals(PageButtonSpec(page = 0, pageCount = 3), plan.footer?.pageButton)
    }

    @Test
    fun `the second page shows the next readings with their bands`() {
        val plan = plan(WidgetSizes.TELEMETRY_GRID, page = 1)
        assertEquals(PageButtonSpec(page = 1, pageCount = 3), plan.footer?.pageButton)
        val iaq = plan.tile(Res.string.iaq)
        assertEquals("42".text(), iaq.value)
        assertEquals(WidgetText.Resource(Res.string.iaq_level_excellent), iaq.detail)
        val co2 = plan.tile(Res.string.co2)
        assertEquals(
            WidgetText.Joined(listOf("640".text(), WidgetText.Resource(Res.string.ppm)), " "),
            co2.value,
        )
        assertNotNull(co2.band)
    }

    @Test
    fun `the unit leads the second line and a dot joins it to the tile's own line`() {
        assertEquals("ppm · ", unitLine("ppm", hasDetail = true))
        assertEquals("ppm", unitLine("ppm", hasDetail = false))
        assertNull(unitLine(null, hasDetail = true))
    }

    @Test
    fun `a short last page keeps the grid and wraps a stale stored page`() {
        // Nine readings make three pages; page 5 wraps to the third, which holds one tile in a 2x2 grid.
        val plan = plan(WidgetSizes.TELEMETRY_GRID, page = 5)
        val body = assertIs<TelemetryBody.Grid>(plan.body)
        assertEquals(4, body.tiles.size)
        assertEquals(1, plan.tiles().size)
        assertEquals(PageButtonSpec(page = 2, pageCount = 3), plan.footer?.pageButton)
        // The ninth reading, channel 1's current under its label.
        val tile = plan.tiles().single()
        assertEquals("Solar".text(), tile.label)
        assertEquals("412.5", splitUnit(tile.text()).first)
    }

    @Test
    fun `four readings or fewer show no page button`() {
        val state = createMockTelemetryState().let { it.copy(readings = it.readings.take(4)) }
        val plan = plan(WidgetSizes.TELEMETRY_GRID, state)
        assertEquals(4, plan.tiles().size)
        assertNull(plan.footer?.pageButton)
    }

    @Test
    fun `a reading the node stopped sending shows a dash and a zero shows zero`() {
        val node =
            telemetryNode(
                environment = environment { temperature = 0f },
                airQuality = airQuality { pm25_standard = 0 },
            )
        val history = listOf(row(NOW - 60, environment = environment { lux = 300f }))
        val plan = plan(WidgetSizes.TELEMETRY_GRID, stateOf(node, history = history))
        assertEquals("0°C".text(), plan.tile(Res.string.temperature).value)
        assertEquals(
            WidgetText.Joined(listOf("0".text(), WidgetText.Resource(Res.string.micrograms_per_cubic_meter)), " "),
            plan.tile(Res.string.pm2_5).value,
        )
        val lux = plan.tile(Res.string.lux)
        assertNull(lux.value)
        assertEquals(MISSING_VALUE.text(), lux.shownValue())
    }

    @Test
    fun `readings over two hours old are labeled and every tile keeps its value`() {
        val plan = plan(WidgetSizes.TELEMETRY_GRID, createMockTelemetryState().copy(isStale = true))
        val footer = assertNotNull(plan.footer)
        assertEquals(WidgetText.Resource(Res.string.widget_telemetry_stale), footer.age)
        assertTrue(footer.stale)
        assertEquals(listOf("21°C".text(), "48%".text()), plan.tiles().take(2).map { it.value })
        assertEquals(4, plan.tiles().size)
    }

    @Test
    fun `a fresh reading carries no stale label`() {
        val state = createMockTelemetryState(NOW)
        val footer = assertNotNull(plan(WidgetSizes.TELEMETRY_GRID, state).footer)
        assertFalse(footer.stale)
        assertEquals(
            WidgetText.Resource(
                Res.string.widget_telemetry_updated,
                listOf(WidgetText.Ago(assertNotNull(state.updatedAt))),
            ),
            footer.age,
        )
    }

    @Test
    fun `no node asks the user to choose one and opens setup for this widget`() {
        val screen = telemetryScreen(TelemetryWidgetState.NodeNotFound, 0, WIDGET_ID, WidgetSizes.TELEMETRY_GRID)
        assertEquals(WidgetClick.ChooseTelemetryNode(WIDGET_ID), screen.click)
        assertNotNull(screen.header)
        assertNull(screen.showing)
    }

    @Test
    fun `a node with readings opens its environment metrics`() {
        val screen = telemetryScreen(createMockTelemetryState(), 0, WIDGET_ID, WidgetSizes.TELEMETRY_GRID)
        assertEquals(WidgetClick.OpenDeepLink("nodes/${0x43B2A1}/environment"), screen.click)
    }

    @Test
    fun `the humidity tile carries the dew point as its own line`() {
        val node =
            telemetryNode(
                environment =
                environment {
                    temperature = 20f
                    relative_humidity = 50f
                },
            )
        val plan = plan(WidgetSizes.TELEMETRY_GRID, stateOf(node))
        val humidity = plan.tile(Res.string.humidity)
        assertEquals("50%".text(), humidity.value)
        // The Dew Point tile shows the bare value; the humidity tile's own line is labeled and spoken with it.
        assertEquals("9°C".text(), plan.tile(Res.string.dew_point).value)
        val dew = WidgetText.Resource(Res.string.widget_telemetry_dew, listOf("9°C"))
        assertEquals(dew, humidity.detail)
        assertEquals(
            WidgetText.Joined(
                listOf(
                    WidgetText.Joined(listOf(WidgetText.Resource(Res.string.humidity), "50%".text()), " "),
                    dew,
                ),
                ", ",
            ),
            humidity.description(),
        )
    }

    @Test
    fun `every breakpoint carries the mark once with readings, without them and with no node`() {
        val withReadings = createMockTelemetryState()
        val states = listOf(withReadings, withReadings.copy(readings = emptyList()))
        val sizes =
            listOf(
                WidgetSizes.TELEMETRY_ONE,
                WidgetSizes.TELEMETRY_ONE_TALL,
                WidgetSizes.TELEMETRY_ROW,
                WidgetSizes.TELEMETRY_ROW_TALL,
                WidgetSizes.TELEMETRY_WIDE_ROW,
                WidgetSizes.TELEMETRY_WIDE_ROW_TALL,
                WidgetSizes.TELEMETRY_GRID,
                WidgetSizes.TELEMETRY_WIDE_GRID,
            )
        for (size in sizes) {
            for (state in states) {
                val plan = plan(size, state)
                val statusLeadsWithMark = plan.body is TelemetryBody.Empty && WidgetSizes.isOneRow(size)
                val marks = listOf(plan.chipOnTop, statusLeadsWithMark, plan.footer?.showMark == true).count { it }
                assertEquals(1, marks, "$size ${state.readings.size} readings")
            }
            // With no node the brand header carries the mark, except at one row, where the status leads with it.
            val screen = telemetryScreen(TelemetryWidgetState.NodeNotFound, 0, WIDGET_ID, size)
            assertEquals(WidgetSizes.isOneRow(size), screen.header == null, "$size no node")
        }
    }

    @Test
    fun `a humidity tile with no temperature has no dew point line`() {
        val node = telemetryNode(environment = environment { relative_humidity = 50f })
        val plan = plan(WidgetSizes.TELEMETRY_GRID, stateOf(node))
        val tile = plan.tiles().single()
        assertEquals("50%".text(), tile.value)
        assertNull(tile.detail)
        assertEquals(
            WidgetText.Joined(
                listOf(WidgetText.Joined(listOf(WidgetText.Resource(Res.string.humidity), "50%".text()), " ")),
                ", ",
            ),
            tile.description(),
        )
    }

    @Test
    fun `a Fahrenheit and imperial locale converts temperature and wind`() {
        val node =
            telemetryNode(
                environment =
                environment {
                    temperature = 21.4f
                    relative_humidity = 50f
                    wind_speed = 4.2f
                },
            )
        val inputs =
            inputsOf(node).copy(units = MeasurementSystem.IMPERIAL, temperatureUnit = TemperatureUnit.FAHRENHEIT)
        val plan = plan(WidgetSizes.TELEMETRY_GRID, stateOf(node, inputs))
        assertEquals("71°F".text(), plan.tile(Res.string.temperature).value)
        // The humidity tile's dew point line follows the same unit.
        assertEquals(
            WidgetText.Resource(Res.string.widget_telemetry_dew, listOf("51°F")),
            plan.tile(Res.string.humidity).detail,
        )
        assertEquals("mph", splitUnit(plan.tile(Res.string.wind).text()).second)
    }

    @Test
    fun `a two-row cell shortened by a launcher search bar still shows the four-tile grid`() {
        val size = WidgetSizes.telemetrySizeMode.launcherPick(TABLET_SEARCH_BAR_2X2)
        assertTrue(assertIs<TelemetryBody.Grid>(plan(size).body).shortTiles)
    }

    @Test
    fun `a full two-row cell keeps the grid's roomier tile padding`() {
        val size = WidgetSizes.telemetrySizeMode.launcherPick(DpSize(179.dp, 202.dp))
        assertFalse(assertIs<TelemetryBody.Grid>(plan(size).body).shortTiles)
    }

    @Test
    fun `every size mode stays within the sizes a RemoteViews size map takes`() {
        // RemoteViews.MAX_INIT_VIEW_COUNT: the size-map constructor throws above it.
        for (mode in listOf(WidgetSizes.sizeMode, WidgetSizes.trackerSizeMode, WidgetSizes.telemetrySizeMode)) {
            assertTrue((mode as SizeMode.Responsive).sizes.size <= 16, "$mode")
        }
    }

    private companion object {
        const val WIDGET_ID = 11
    }
}
