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
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.battery
import org.meshtastic.core.resources.disconnected
import org.meshtastic.core.resources.free_memory
import org.meshtastic.core.resources.noise_floor
import org.meshtastic.core.resources.uptime
import org.meshtastic.core.resources.widget_packets_bad
import org.meshtastic.core.resources.widget_packets_dropped
import org.meshtastic.core.resources.widget_packets_received
import org.meshtastic.core.resources.widget_packets_sent
import org.meshtastic.core.resources.widget_relays
import org.meshtastic.core.resources.widget_relays_canceled
import org.meshtastic.sdk.ConnectionState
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

/**
 * What the Local Stats widget decides at each breakpoint, from its state and the cell: which header, which body, how
 * many readings, and what they say. Rendering the plan is Glance's job.
 */
class LocalStatsPlanTest {

    private val savedLocale = Locale.getDefault()

    @BeforeTest fun pinLocale() = Locale.setDefault(Locale.US)

    @AfterTest fun restoreLocale() = Locale.setDefault(savedLocale)

    private val disconnected = LocalStatsWidgetUiState(connectionState = ConnectionState.Disconnected)

    private fun plan(
        size: DpSize,
        state: LocalStatsWidgetUiState = createMockWidgetState(),
        fontScale: Float = 1f,
        reported: ReportedCells = ReportedCells(null, null),
    ) = localStatsPlan(state, size, WidgetSizes.Fit.cellFor(size, landscape = false, reported = reported), fontScale)

    private fun tall(
        size: DpSize,
        state: LocalStatsWidgetUiState = createMockWidgetState(),
        fontScale: Float = 1f,
        reported: ReportedCells = ReportedCells(null, null),
    ) = assertIs<StatsBody.Tall>(plan(size, state, fontScale, reported).body)

    private fun StatsBody.Tall.labels(): List<StringResource> = readings.map { it.label }

    private fun StatsBody.Tall.value(label: StringResource): WidgetText? =
        readings.firstOrNull { it.label == label }?.value

    /** What a launcher puts in the widget options: the cell in portrait (min width, max height) and in landscape. */
    private fun reportedCells(portrait: DpSize, landscape: DpSize) = reportedCellsOf(
        minWidth = portrait.width.value.toInt(),
        maxHeight = portrait.height.value.toInt(),
        maxWidth = landscape.width.value.toInt(),
        minHeight = landscape.height.value.toInt(),
    )

    private fun String.text() = WidgetText.Literal(this)

    @Test
    fun `wide two-row layout carries the brand header refresh identity and traffic`() {
        val plan = plan(WidgetSizes.BIG)
        assertEquals(HeaderSpec(compact = false, refresh = true), plan.header)
        val body = assertIs<StatsBody.Tall>(plan.body)
        assertEquals("ME", body.identity.chip?.shortName)
        assertEquals("85%".text(), body.identity.battery)
        assertEquals("2/3", body.identity.nodes)
        assertEquals("145".text(), body.value(Res.string.widget_packets_sent))
        assertNull(body.value(Res.string.widget_packets_received))
    }

    @Test
    fun `two-column two-row layout shows four readings at the tier floor`() {
        val body = tall(WidgetSizes.TWO_COLUMNS)
        assertEquals(
            listOf(
                Res.string.uptime,
                Res.string.widget_packets_sent,
                Res.string.widget_packets_received,
                Res.string.free_memory,
            ),
            body.labels(),
        )
        assertEquals("892".text(), body.value(Res.string.widget_packets_received))
    }

    @Test
    fun `a Pixel 6a 4x2 shows six readings in two columns`() {
        val body = tall(PIXEL_6A_4X2)
        assertEquals(2, body.columns)
        assertTrue(Res.string.widget_relays in body.labels())
        assertTrue(Res.string.widget_packets_bad in body.labels())
        assertFalse(Res.string.widget_packets_dropped in body.labels())
        assertNull(body.footnote)
    }

    @Test
    fun `a taller 4x2 cell shows every reading`() {
        val body = tall(EMULATOR_4X2)
        assertTrue(Res.string.widget_relays_canceled in body.labels())
        assertNull(body.footnote)
    }

    @Test
    fun `the line budget comes from the reported cell the breakpoint fits in`() {
        val body = tall(WidgetSizes.TWO_COLUMNS, reported = reportedCells(EMULATOR_4X2, DpSize(700.dp, 120.dp)))
        assertTrue(Res.string.widget_relays_canceled in body.labels())
    }

    @Test
    fun `in portrait the portrait cell wins over a landscape cell the breakpoint also fits`() {
        // The portrait cell holds every reading in one column; the landscape one, which fits too, holds five.
        val body = tall(WidgetSizes.EXTRA_BIG, reported = reportedCells(DpSize(266.dp, 470.dp), DpSize(300.dp, 265.dp)))
        assertTrue(Res.string.widget_relays_canceled in body.labels())
        assertNotNull(body.footnote)
    }

    @Test
    fun `a preferred cell the breakpoint does not fit in falls back to the other orientation`() {
        // 234dp holds five lines of two columns; the breakpoint alone would hold two.
        val body =
            tall(WidgetSizes.TWO_COLUMNS, reported = reportedCells(DpSize(200.dp, 100.dp), DpSize(400.dp, 234.dp)))
        assertTrue(Res.string.widget_relays_canceled in body.labels())
    }

    @Test
    fun `a reported cell is capped under the next breakpoint`() {
        // The two-row tier is shown under 260dp, which holds six lines, not the nine a 470dp cell would count.
        val body = tall(WidgetSizes.BIG, reported = reportedCells(DpSize(266.dp, 470.dp), DpSize(420.dp, 300.dp)))
        assertTrue(Res.string.widget_relays in body.labels())
        assertFalse(Res.string.widget_packets_dropped in body.labels())
    }

    @Test
    fun `reported cells the breakpoint fits in neither of are ignored`() {
        val body =
            tall(WidgetSizes.TWO_COLUMNS, reported = reportedCells(DpSize(200.dp, 100.dp), DpSize(400.dp, 60.dp)))
        assertTrue(Res.string.free_memory in body.labels())
        assertFalse(Res.string.widget_relays in body.labels())
    }

    @Test
    fun `an exact reported size counts the lines when the min and max bounds fit no orientation`() {
        val bounds = reportedCells(DpSize(200.dp, 100.dp), DpSize(400.dp, 60.dp))
        val body = tall(WidgetSizes.TWO_COLUMNS, reported = bounds.copy(sizes = listOf(EMULATOR_4X2)))
        assertTrue(Res.string.widget_relays_canceled in body.labels())
    }

    @Test
    fun `several exact sizes count for the smallest width and height the breakpoint fits`() {
        val sizes = listOf(DpSize(205.dp, 265.dp), DpSize(310.dp, 250.dp))
        val cell = WidgetSizes.Fit.cellFor(WidgetSizes.BIG, landscape = false, ReportedCells(null, null, sizes))
        assertEquals(DpSize(205.dp, 250.dp), cell)
    }

    @Test
    fun `a larger font scale counts fewer lines and columns instead of clipping`() {
        val body = tall(PIXEL_6A_4X2, fontScale = 1.5f)
        assertEquals(listOf(Res.string.uptime), body.labels())
        assertEquals(1, body.columns)
    }

    @Test
    fun `two-column three-row layout shows every reading and the update time`() {
        val body = tall(WidgetSizes.EXTRA_TWO_COLUMNS)
        assertTrue(Res.string.widget_packets_dropped in body.labels())
        assertTrue(Res.string.widget_relays_canceled in body.labels())
        assertNotNull(body.footnote)
    }

    @Test
    fun `narrow two-row layout keeps the brand header but not refresh or traffic`() {
        val plan = plan(WidgetSizes.TALL)
        assertEquals(HeaderSpec(compact = false, refresh = false), plan.header)
        val body = assertIs<StatsBody.Tall>(plan.body)
        assertEquals(listOf("18.5%", "3.2%"), body.bars.map { it.value })
        assertEquals("2/3".text(), body.readings.first().value)
        assertFalse(Res.string.widget_packets_sent in body.labels())
    }

    @Test
    fun `square layout shows the compact header identity and channel utilization`() {
        val plan = plan(WidgetSizes.SQUARE)
        assertEquals(HeaderSpec(compact = true, refresh = false), plan.header)
        val body = assertIs<StatsBody.Square>(plan.body)
        assertEquals("85%".text(), body.identity.battery)
        assertEquals(listOf("18.5%"), body.bars.map { it.value })
        assertNull(body.identity.nodes)
    }

    @Test
    fun `wide square layout adds air utilization and nodes online`() {
        val body = assertIs<StatsBody.Square>(plan(WidgetSizes.WIDE).body)
        assertEquals(listOf("18.5%", "3.2%"), body.bars.map { it.value })
        assertEquals("2/3", body.identity.nodes)
    }

    @Test
    fun `one-row layout has no header text but keeps node battery and channel utilization`() {
        val plan = plan(WidgetSizes.ROW)
        assertNull(plan.header)
        val body = assertIs<StatsBody.Row>(plan.body)
        assertEquals("ME", body.identity.chip?.shortName)
        assertEquals("85%".text(), body.identity.battery)
        assertEquals("18.5%", body.channelUtilization.value)
        assertNull(body.identity.nodes)
    }

    @Test
    fun `wide one-row layout adds nodes online`() {
        val body = assertIs<StatsBody.Row>(plan(WidgetSizes.WIDE_ROW).body)
        assertEquals("2/3", body.identity.nodes)
    }

    @Test
    fun `three-row wide layout adds relays and the update time but not bad packets`() {
        val body = tall(WidgetSizes.EXTRA_BIG)
        assertTrue(Res.string.widget_relays in body.labels())
        assertNotNull(body.footnote)
        assertFalse(Res.string.widget_packets_bad in body.labels())
    }

    @Test
    fun `three-row narrow layout adds the packet counts but not free memory`() {
        val body = tall(WidgetSizes.EXTRA_TALL)
        assertEquals("892".text(), body.value(Res.string.widget_packets_received))
        assertFalse(Res.string.free_memory in body.labels())
    }

    @Test
    fun `free memory is shown in bytes units`() {
        val body = tall(WidgetSizes.EXTRA_BIG, createMockWidgetState().copy(heapFreeBytes = 130_172))
        assertEquals("130 kB".text(), body.value(Res.string.free_memory))
    }

    @Test
    fun `a reported noise floor renders in dBm`() {
        val body = tall(WidgetSizes.EXTRA_BIG, createMockWidgetState().copy(noiseFloor = -107))
        assertEquals("-107 dBm".text(), body.value(Res.string.noise_floor))
    }

    @Test
    fun `no local stats yet leaves out traffic but keeps uptime`() {
        val body = tall(WidgetSizes.BIG, createMockWidgetState().copy(hasStats = false))
        assertFalse(Res.string.widget_packets_sent in body.labels())
        assertTrue(Res.string.uptime in body.labels())
    }

    @Test
    fun `the unlabeled battery value is announced with its label`() {
        val body = tall(WidgetSizes.TALL)
        assertEquals(
            WidgetText.Joined(listOf(WidgetText.Resource(Res.string.battery), "85%".text()), " "),
            body.identity.batteryDescription,
        )
    }

    @Test
    fun `disconnected content keeps the header and shows the translated status`() {
        val plan = plan(WidgetSizes.BIG, disconnected)
        assertNotNull(plan.header)
        assertEquals(StatsBody.Status(Res.string.disconnected, connecting = false, oneRow = false), plan.body)
    }

    @Test
    fun `one-row disconnected layout still shows the status`() {
        val plan = plan(WidgetSizes.ROW, disconnected)
        assertNull(plan.header)
        assertEquals(StatsBody.Status(Res.string.disconnected, connecting = false, oneRow = true), plan.body)
    }

    @Test
    fun `a wide cell under two full rows keeps the wide square with both bars`() {
        val size = WidgetSizes.sizeMode.launcherPick(DpSize(230.dp, 160.dp))
        val square = assertIs<StatsBody.Square>(plan(size).body)
        assertTrue(square.wide)
        assertEquals(2, square.bars.size)
    }

    private companion object {
        /** A 4x2 cell on a Pixel 6a, and the taller one the API 36 emulator's Pixel launcher gives. */
        val PIXEL_6A_4X2 = DpSize(358.dp, 202.dp)
        val EMULATOR_4X2 = DpSize(360.dp, 234.dp)
    }
}
