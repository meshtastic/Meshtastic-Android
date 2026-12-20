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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class NodeLayerRefresherTest {
    private class Run(initial: Int?) {
        val wanted = MutableStateFlow(initial ?: 1)
        val builds = mutableListOf<Pair<Int, Long>>()
        val refresher = NodeLayerRefresher<Int, Int>(initial, settleMillis = 1_000) { w, d -> w != d }

        suspend fun follow(now: () -> Long) =
            refresher.follow(wanted, { wanted.value }, { w, _ -> w.also { builds += w to now() } }) {}
    }

    @Test
    fun `the first layer is built at once`() = runTest(timeout = 10.seconds) {
        val run = Run(initial = null)
        backgroundScope.launch {
            run.follow { currentTime }
        }
        runCurrent()

        assertEquals(listOf(1 to 0L), run.builds)
    }

    @Test
    fun `a burst of changes is one build of the newest after the settle`() = runTest(timeout = 10.seconds) {
        val run = Run(initial = 1)
        backgroundScope.launch {
            run.follow { currentTime }
        }
        runCurrent()
        run.wanted.value = 2
        advanceTimeBy(500)
        run.wanted.value = 3
        advanceTimeBy(2_000)

        assertEquals(listOf(3 to 1_000L), run.builds)
        assertEquals(3, run.refresher.drawn)
    }

    @Test
    fun `a change undone within the settle builds nothing`() = runTest(timeout = 10.seconds) {
        val run = Run(initial = 1)
        backgroundScope.launch {
            run.follow { currentTime }
        }
        runCurrent()
        run.wanted.value = 2
        advanceTimeBy(500)
        run.wanted.value = 1
        advanceTimeBy(2_000)

        assertEquals(emptyList(), run.builds)
    }
}
