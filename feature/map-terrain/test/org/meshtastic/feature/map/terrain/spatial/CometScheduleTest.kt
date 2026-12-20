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
import kotlin.test.assertNull

class CometScheduleTest {
    @Test
    fun `a heard node's comet flies its duration once and a second hearing mid flight does not restart it`() {
        val schedule = CometSchedule(links = listOf(7L to 1.0), routeDurations = emptyList())

        schedule.heard(9)
        schedule.heard(7)
        schedule.step(0.5, demo = false)
        assertEquals(0.0, schedule.shownAt(0))
        schedule.heard(7)
        schedule.step(0.5, demo = false)
        assertEquals(0.5, schedule.shownAt(0))
        schedule.step(0.5, demo = false)
        assertNull(schedule.shownAt(0))
        assertEquals(false, schedule.isFlying)
    }

    @Test
    fun `a route rests before going out then comes straight back then rests again`() {
        val schedule = CometSchedule(links = emptyList(), routeDurations = listOf(1.0, 1.0))
        val out = mutableListOf<Double?>()
        val back = mutableListOf<Double?>()

        repeat(10) {
            schedule.step(0.5, demo = false)
            out += schedule.shownAt(0)
            back += schedule.shownAt(1)
        }

        // Out is sent once 1.5 s of rest builds up (step 3), drawn from step 4, and lands on step 6, which sends back.
        assertEquals(listOf(null, null, null, 0.0, 0.5, null, null, null, null, null), out)
        assertEquals(listOf(null, null, null, null, null, null, 0.0, 0.5, null, null), back)
    }

    @Test
    fun `demo sends each link in turn every gap and nothing without demo`() {
        val quiet = CometSchedule(links = listOf(1L to 5.0, 2L to 5.0), routeDurations = emptyList())
        quiet.step(CometSchedule.DEMO_GAP_SECONDS, demo = false)
        quiet.step(0.1, demo = false)
        assertEquals(false, quiet.isFlying)

        val schedule = CometSchedule(links = listOf(1L to 5.0, 2L to 5.0), routeDurations = emptyList())
        schedule.step(1.2, demo = true)
        schedule.step(0.1, demo = true)
        assertEquals(0.0, schedule.shownAt(0))
        assertNull(schedule.shownAt(1))
        schedule.step(1.1, demo = true)
        schedule.step(0.1, demo = true)
        assertEquals(0.0, schedule.shownAt(1))
    }
}
