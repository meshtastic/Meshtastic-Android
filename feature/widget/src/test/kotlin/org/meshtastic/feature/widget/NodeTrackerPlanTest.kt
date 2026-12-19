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
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.battery
import org.meshtastic.core.resources.distance
import org.meshtastic.core.resources.hops_away
import org.meshtastic.core.resources.node_sort_last_heard
import org.meshtastic.core.resources.rssi
import org.meshtastic.core.resources.snr
import org.meshtastic.core.resources.traceroute_direct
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

/** What the Node Tracker widget decides at each breakpoint: header, readings, battery and what a tap does. */
class NodeTrackerPlanTest {

    private val savedLocale = Locale.getDefault()

    @BeforeTest fun pinLocale() = Locale.setDefault(Locale.US)

    @AfterTest fun restoreLocale() = Locale.setDefault(savedLocale)

    private fun plan(size: DpSize, state: NodeTrackerWidgetState = createMockTrackerState(), fontScale: Float = 1f) =
        trackerPlan(
            state,
            WIDGET_ID,
            size,
            WidgetSizes.Fit.cellFor(size, landscape = false, ReportedCells(null, null)),
            fontScale,
        )

    private fun tracking(plan: TrackerPlan) = assertIs<TrackerBody.Tracking>(plan.body)

    private fun tall(size: DpSize, state: NodeTrackerWidgetState = createMockTrackerState()) =
        assertIs<TrackerLayout.Tall>(tracking(plan(size, state)).layout)

    private val TrackerLayout.Tall.labels
        get() = readings.map { it.label }

    private fun String.text() = WidgetText.Literal(this)

    @Test
    fun `tall layout carries the brand header identity and the first three readings`() {
        val plan = plan(WidgetSizes.TALL)
        assertEquals(HeaderSpec(compact = false, refresh = false), plan.header)
        val body = tracking(plan)
        assertEquals("BCS1", body.chip.shortName)
        assertEquals("76%".text(), body.battery)
        assertEquals("Basecamp Solar", body.longName)
        assertFalse(body.stale)
        val layout = assertIs<TrackerLayout.Tall>(body.layout)
        assertEquals(listOf(Res.string.node_sort_last_heard, Res.string.hops_away, Res.string.distance), layout.labels)
        assertEquals(WidgetText.Resource(Res.string.traceroute_direct), layout.readings[1].value)
        assertEquals("1.2 km".text(), layout.readings[2].value)
    }

    @Test
    fun `a Pixel 6a 2x2 holds four readings`() {
        val layout = tall(PIXEL_6A_2X2)
        assertEquals("9.5 dB".text(), layout.readings.single { it.label == Res.string.snr }.value)
        assertFalse(Res.string.rssi in layout.labels)
    }

    @Test
    fun `three-row layout adds the fifth reading`() {
        val layout = tall(WidgetSizes.EXTRA_TALL)
        assertEquals("-85 dBm".text(), layout.readings.single { it.label == Res.string.rssi }.value)
    }

    @Test
    fun `two-column two-row layout holds every reading`() {
        val plan = plan(WidgetSizes.TWO_COLUMNS)
        assertNotNull(plan.header)
        val layout = assertIs<TrackerLayout.Tall>(tracking(plan).layout)
        assertEquals(2, layout.columns)
        assertEquals(
            listOf("1.2 km".text(), "9.5 dB".text(), "-85 dBm".text()),
            layout.readings.drop(2).map { it.value },
        )
    }

    @Test
    fun `an empty battery shows as 0 percent`() {
        assertEquals(
            "0%".text(),
            tracking(plan(WidgetSizes.TALL, createMockTrackerState().copy(batteryLevel = 0))).battery,
        )
    }

    @Test
    fun `the unlabeled battery value is announced with its label`() {
        assertEquals(
            WidgetText.Joined(listOf(WidgetText.Resource(Res.string.battery), "76%".text()), " "),
            tracking(plan(WidgetSizes.ROW)).batteryDescription,
        )
    }

    @Test
    fun `square layout keeps the compact header identity and last heard only`() {
        val plan = plan(WidgetSizes.SQUARE)
        assertEquals(HeaderSpec(compact = true, refresh = false), plan.header)
        val body = tracking(plan)
        assertEquals("76%".text(), body.battery)
        assertEquals("Basecamp Solar", body.longName)
        val layout = assertIs<TrackerLayout.Square>(body.layout)
        assertNull(layout.hops)
    }

    @Test
    fun `wide square layout adds hops beside last heard`() {
        val layout = assertIs<TrackerLayout.Square>(tracking(plan(WidgetSizes.WIDE)).layout)
        assertEquals(WidgetText.Resource(Res.string.traceroute_direct), layout.hops)
    }

    @Test
    fun `one-row layout has no header text but keeps chip battery and name`() {
        val plan = plan(WidgetSizes.ROW)
        assertNull(plan.header)
        val body = tracking(plan)
        assertEquals("BCS1", body.chip.shortName)
        assertEquals("76%".text(), body.battery)
        assertEquals("Basecamp Solar", body.longName)
        val layout = assertIs<TrackerLayout.Row>(body.layout)
        assertNull(layout.hops)
        assertFalse(layout.lastHeardLabel)
    }

    @Test
    fun `wide one-row layout adds hops`() {
        val layout = assertIs<TrackerLayout.Row>(tracking(plan(WidgetSizes.WIDE_ROW)).layout)
        assertEquals(WidgetText.Resource(Res.string.traceroute_direct), layout.hops)
        assertTrue(layout.lastHeardLabel)
    }

    @Test
    fun `one-row unknown node still asks to choose one`() {
        val plan = plan(WidgetSizes.ROW, NodeTrackerWidgetState.NodeNotFound)
        assertNull(plan.header)
        assertEquals(TrackerBody.NotFound, plan.body)
    }

    @Test
    fun `unknown node keeps the header and opens the picker for this widget`() {
        val plan = plan(WidgetSizes.WIDE, NodeTrackerWidgetState.NodeNotFound)
        assertNotNull(plan.header)
        assertEquals(TrackerBody.NotFound, plan.body)
        assertEquals(WidgetClick.ChooseTrackedNode(WIDGET_ID), plan.click)
    }

    @Test
    fun `a tracked node opens its detail screen`() {
        assertEquals(WidgetClick.OpenDeepLink("nodes/${0x43B2A1}"), plan(WidgetSizes.TALL).click)
    }

    @Test
    fun `stale node still shows its readings and is marked`() {
        val body = tracking(plan(WidgetSizes.TALL, createMockTrackerState().copy(isStale = true)))
        assertTrue(body.stale)
        assertEquals("BCS1", body.chip.shortName)
        assertEquals("76%".text(), body.battery)
    }

    @Test
    fun `a two-row cell shortened by a launcher search bar keeps the tall layout`() {
        val size = WidgetSizes.trackerSizeMode.launcherPick(TABLET_SEARCH_BAR_2X2)
        assertIs<TrackerLayout.Tall>(tracking(plan(size)).layout)
    }

    @Test
    fun `a wide two-row cell shortened by a tablet launcher keeps the tall layout`() {
        val size = WidgetSizes.trackerSizeMode.launcherPick(WIDE_TABLET_SHORT_2X2)
        assertIs<TrackerLayout.Tall>(tracking(plan(size)).layout)
    }

    @Test
    fun `a cell resized under two portrait cells wide keeps the tall layout`() {
        val size = WidgetSizes.trackerSizeMode.launcherPick(DpSize(120.dp, 200.dp))
        assertIs<TrackerLayout.Tall>(tracking(plan(size)).layout)
    }

    @Test
    fun `a four-cell row keeps the wide row with hops`() {
        val size = WidgetSizes.trackerSizeMode.launcherPick(FOUR_CELL_ROW)
        val row = assertIs<TrackerLayout.Row>(tracking(plan(size)).layout)
        assertTrue(row.lastHeardLabel)
        assertTrue(row.hops != null)
    }

    @Test
    fun `a font too large for any reading line keeps the square layout and its last heard`() {
        val size = WidgetSizes.trackerSizeMode.launcherPick(TABLET_SEARCH_BAR_2X2)
        assertIs<TrackerLayout.Square>(tracking(plan(size, fontScale = 1.8f)).layout)
    }

    private companion object {
        const val WIDGET_ID = 7
        val PIXEL_6A_2X2 = DpSize(179.dp, 202.dp)

        /** A landscape 2x2 on the API 35 tablet emulator's Pixel launcher at density 420. */
        val WIDE_TABLET_SHORT_2X2 = DpSize(242.dp, 175.dp)

        /** Four cells on a 4-column launcher by one landscape row. */
        val FOUR_CELL_ROW = DpSize(340.dp, 51.dp)
    }
}
