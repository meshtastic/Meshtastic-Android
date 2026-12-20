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
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.seconds

class SpatialRadarSourceTest {
    private val seattle = SpatialFrame(GeoBounds(47.55, -122.40, 47.65, -122.30))
    private val image = RadarRaster(1, 1, IntArray(1))

    private class Server {
        var status = HttpStatusCode.OK
        var failures = 0
        val asked = mutableListOf<String>()
    }

    /** Period 1000 starts at 300 000 s; the clock follows the test scheduler from there. */
    private fun TestScope.source(server: Server, startSeconds: Long = 300_000): SpatialRadarSource {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                server.asked += it.url.toString()
                val failed = server.failures > 0
                if (failed) server.failures--
                respond(content = "", status = if (failed) HttpStatusCode.ServiceUnavailable else server.status)
            }
        }
        return SpatialRadarSource(
            client = HttpClient(engine),
            decode = { RadarRaster(18, 18, IntArray(18 * 18)) },
            smooth = { _, _, _, _ -> image },
            epochSeconds = { startSeconds + testScheduler.currentTime / 1000 },
        )
    }

    @Test
    fun `a table outside the lower 48 asks for nothing`() = runTest(timeout = 10.seconds) {
        val server = Server()
        val london = SpatialFrame(GeoBounds(51.45, -0.2, 51.55, 0.0))
        assertNull(source(server).radar(london))
        assertEquals(emptyList(), server.asked)
    }

    @Test
    fun `a second look in the same period reuses the image and a new period fetches again`() =
        runTest(timeout = 10.seconds) {
            val server = Server()
            val source = source(server)
            assertSame(image, source.radar(seattle))
            testScheduler.advanceTimeBy(299.seconds)
            assertSame(image, source.radar(seattle))
            assertEquals(1, server.asked.size)
            testScheduler.advanceTimeBy(1.seconds)
            source.radar(seattle)
            assertEquals(listOf("period=1000", "period=1001"), server.asked.map { it.substringAfterLast('&') })
        }

    @Test
    fun `a failed fetch with an image from the last period keeps that image`() = runTest(timeout = 10.seconds) {
        val server = Server()
        val source = source(server)
        source.radar(seattle)
        testScheduler.advanceTimeBy(300.seconds)
        server.status = HttpStatusCode.ServiceUnavailable
        assertSame(image, source.radar(seattle))
        assertSame(image, source.radar(seattle))
        assertEquals(2, server.asked.size)
    }

    @Test
    fun `a failed fetch with nothing to keep retries once after thirty seconds then clears for the period`() =
        runTest(timeout = 10.seconds) {
            val server = Server()
            server.status = HttpStatusCode.ServiceUnavailable
            val source = source(server)
            val before = testScheduler.currentTime
            assertNull(source.radar(seattle))
            assertEquals(2, server.asked.size)
            assertEquals(30_000, testScheduler.currentTime - before)
            server.status = HttpStatusCode.OK
            assertNull(source.radar(seattle))
            assertEquals(2, server.asked.size)
            testScheduler.advanceTimeBy(270.seconds)
            assertSame(image, source.radar(seattle))
            assertEquals(3, server.asked.size)
        }

    @Test
    fun `a retry that lands in the next period asks for that period`() = runTest(timeout = 10.seconds) {
        val server = Server()
        server.failures = 1
        assertSame(image, source(server, startSeconds = 300_299).radar(seattle))
        assertEquals(listOf("period=1000", "period=1001"), server.asked.map { it.substringAfterLast('&') })
    }

    @Test
    fun `updates come again at the start of the next period`() = runTest(timeout = 10.seconds) {
        val server = Server()
        val updates = source(server, startSeconds = 300_200).radarUpdates(seattle).take(2).toList()
        assertEquals(listOf(image, image), updates)
        assertEquals(100_000, testScheduler.currentTime)
        assertEquals(2, server.asked.size)
    }
}
