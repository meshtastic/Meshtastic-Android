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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class SpatialWeatherRadarFetchTest {
    private val cellPlan =
        SpatialWeatherRadar.plan(SpatialFrame(GeoBounds(47.55, -122.40, 47.65, -122.30)), refreshPeriod = 42)
    private val widePlan =
        SpatialWeatherRadar.plan(SpatialFrame(GeoBounds(40.0, -125.0, 49.0, -110.0)), refreshPeriod = 1)
    private val smoothed = RadarRaster(1, 1, IntArray(1))

    /** A stand-in for the platform's PNG decoder: the body is `width,height`, anything else is not an image. */
    private fun decode(bytes: ByteArray): RadarRaster? {
        val size = bytes.decodeToString().split(',').mapNotNull { it.toIntOrNull() }
        return if (size.size == 2) RadarRaster(size[0], size[1], IntArray(size[0] * size[1])) else null
    }

    /** The engine runs on the test scheduler, so the fetch's timeout and a stalled answer both run on virtual time. */
    private suspend fun TestScope.fetch(
        plan: RadarPlan,
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        stall: Duration = Duration.ZERO,
    ): RadarRaster {
        var asked: String? = null
        val engine =
            MockEngine.create {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler {
                    asked = it.url.toString()
                    delay(stall)
                    respond(content = body, status = status)
                }
            }
        return HttpClient(engine)
            .use { client ->
                SpatialWeatherRadar.fetch(plan, client, ::decode) { cells, grid, width, height ->
                    assertEquals(plan.cells, grid)
                    assertEquals(plan.width to plan.height, width to height)
                    assertEquals(grid.requestWidth to grid.requestHeight, cells.width to cells.height)
                    smoothed
                }
            }
            .also { assertEquals(plan.url, asked) }
    }

    private suspend fun failure(fetch: suspend () -> RadarRaster): String? =
        assertFailsWith<RadarUnavailableException> { fetch() }.message

    @Test
    fun `the cells of the box come back drawn smooth at the drape size`() = runTest(timeout = 10.seconds) {
        assertSame(smoothed, fetch(cellPlan, body = "18,18"))
    }

    @Test
    fun `the image of a wide table is the drape as it comes`() = runTest(timeout = 10.seconds) {
        val image = fetch(widePlan, body = "1024,864")
        assertEquals(1024 to 864, image.width to image.height)
    }

    @Test
    fun `a server error is an error even with an image in its body`() = runTest(timeout = 10.seconds) {
        val message = failure { fetch(cellPlan, "18,18", HttpStatusCode.ServiceUnavailable) }
        assertEquals("Radar status 503 Service Unavailable", message)
    }

    @Test
    fun `a service exception in place of the image is an error`() = runTest(timeout = 10.seconds) {
        assertEquals("Radar answer is not an image", failure { fetch(cellPlan, body = "<ServiceException>") })
    }

    @Test
    fun `an image of another size is an error and never stretched over the table`() = runTest(timeout = 10.seconds) {
        assertEquals("Radar image is 256 by 256", failure { fetch(cellPlan, body = "256,256") })
        assertEquals("Radar image is 18 by 18", failure { fetch(widePlan, body = "18,18") })
    }

    @Test
    fun `an answer slower than fifteen seconds is an error and a faster one is not`() = runTest(timeout = 10.seconds) {
        assertEquals("Radar timed out", failure { fetch(cellPlan, body = "18,18", stall = 16.seconds) })
        assertSame(smoothed, fetch(cellPlan, body = "18,18", stall = 14.seconds))
    }
}
