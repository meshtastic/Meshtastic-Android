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
package org.meshtastic.core.data.repository

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LocationSourceSelectorTest {

    private class Harness(private val serves: Boolean) {
        var fusedCloses = 0
        var fusedServing = 0
        var platformActive = 0
        var platformFailure: RuntimeException? = null
        var fusedFailure: RuntimeException? = null
        val errors = mutableListOf<Exception>()
        var onFusedFailure: ((Exception) -> Unit)? = null

        val selector =
            LocationSourceSelector(
                startFused = { onFailure ->
                    fusedFailure?.let { throw it }
                    onFusedFailure = onFailure
                    if (serves) AutoCloseable { fusedCloses++ } else null
                },
                onFusedServing = { fusedServing++ },
                startPlatform = {
                    platformFailure?.let { throw it }
                    platformActive++
                },
                stopPlatform = { platformActive = 0 },
                onError = { errors += it },
            )
    }

    @Test
    fun `Play services serve and the platform providers are left alone`() {
        val h = Harness(serves = true)

        h.selector.start()

        assertEquals(1, h.fusedServing)
        assertEquals(0, h.platformActive, "no platform request while Play services serve")

        h.selector.stop()
        assertEquals(1, h.fusedCloses, "the fused request ends with the flow")
        assertEquals(0, h.platformActive)
    }

    @Test
    fun `Play services refusing the request after it returned hands over to the platform providers`() {
        val h = Harness(serves = true)
        h.selector.start()
        assertEquals(0, h.platformActive, "no platform request while the fused registration is pending")

        h.onFusedFailure?.invoke(IllegalStateException("registration failed"))
        assertTrue(h.platformActive > 0, "the platform is asked once Play services refuse")

        h.selector.stop()
        assertEquals(0, h.platformActive, "the platform request ends with the flow")
    }

    @Test
    fun `a Play services refusal after the flow ended starts nothing`() {
        val h = Harness(serves = true)
        h.selector.start()
        h.selector.stop()

        h.onFusedFailure?.invoke(IllegalStateException("registration failed"))

        assertEquals(0, h.platformActive, "no platform request outlives the flow")
    }

    @Test
    fun `without Play services the platform providers serve`() {
        val h = Harness(serves = false)

        h.selector.start()

        assertTrue(h.platformActive > 0, "the platform is asked when Play services cannot serve")
        assertEquals(0, h.fusedServing)
    }

    @Test
    fun `a platform request that throws ends the flow with its error`() {
        val h = Harness(serves = false)
        val failure = SecurityException("no location grant")
        h.platformFailure = failure

        h.selector.start()

        assertSame(failure, h.errors.single())
    }

    @Test
    fun `a fused request that throws ends the flow without starting the platform`() {
        val h = Harness(serves = true)
        val failure = SecurityException("no location grant")
        h.fusedFailure = failure

        h.selector.start()

        assertSame(failure, h.errors.single())
        assertEquals(0, h.platformActive)
    }
}
