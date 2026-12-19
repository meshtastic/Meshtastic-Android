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
package org.meshtastic.feature.map.terrain.spatial

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpatialTerrainCheckScheduleTest {
    private class Tick(val afterMillis: Long, val radio: Int?, val canCheck: Boolean = true)

    private fun run(vararg ticks: Tick): List<Boolean> {
        val schedule = SpatialTerrainCheckSchedule()
        return ticks.map { schedule.shouldCheck(it.afterMillis, it.radio, it.canCheck) }
    }

    @Test
    fun `first tick checks then waits for the interval`() {
        assertEquals(listOf(true, false, true), run(Tick(0, 1), Tick(60_000, 1), Tick(300_000, 1)))
    }

    @Test
    fun `without a radio only the launch check runs`() {
        assertEquals(listOf(true, false), run(Tick(0, null), Tick(3_600_000, null)))
    }

    @Test
    fun `a new connection checks soon even to the same radio`() {
        assertEquals(
            listOf(true, true, false, false, true),
            run(Tick(0, null), Tick(30_000, 1), Tick(60_000, 1), Tick(90_000, null), Tick(120_000, 1)),
        )
    }

    @Test
    fun `a blocked tick keeps the check pending`() {
        assertEquals(
            listOf(true, false, true),
            run(Tick(0, null), Tick(30_000, 1, canCheck = false), Tick(60_000, 1)),
        )
    }

    @Test
    fun `an undone check runs again on the next tick`() {
        val schedule = SpatialTerrainCheckSchedule()
        assertTrue(schedule.shouldCheck(0, 1, canCheck = true))
        schedule.undoLastCheck()
        assertNull(schedule.lastCheckMillis)
        assertTrue(schedule.shouldCheck(30_000, 1, canCheck = true))
        // A check that read the mesh isn't undone, so the interval holds.
        assertFalse(schedule.shouldCheck(60_000, 1, canCheck = true))
    }

    @Test
    fun `undoing a later check keeps the earlier one`() {
        val schedule = SpatialTerrainCheckSchedule()
        assertTrue(schedule.shouldCheck(0, 1, canCheck = true))
        assertTrue(schedule.shouldCheck(300_000, 1, canCheck = true))
        schedule.undoLastCheck()
        assertEquals(0L, schedule.lastCheckMillis)
        assertTrue(schedule.shouldCheck(330_000, 1, canCheck = true))
        // Undo only takes back one check.
        schedule.undoLastCheck()
        schedule.undoLastCheck()
        assertEquals(0L, schedule.lastCheckMillis)
    }
}
