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
package org.meshtastic.feature.map.maplibre

import co.touchlab.kermit.Logger
import co.touchlab.kermit.loggerConfigInit
import org.maplibre.compose.logging.MapLogLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

// The Vulkan messages are the ones maplibre-compose threw on a Windows 11 VM (Mesa Dozen, and Compose on the console
// adapter while Vulkan had only the GPU); the renderer one is SkikoReflection.requireRenderer's text at v0.21.0.
class MapRenderFailuresTest {
    private val logger = KermitMapLogger(Logger(loggerConfigInit(), tag = "Test"))

    @Test
    fun eachDesktopHostErrorPicksItsCause() {
        assertEquals(
            MapRenderFailureCause.UnexpectedRenderer,
            mapRenderFailureCause(
                IllegalStateException(
                    "Skiko renderer was org.jetbrains.skiko.renderer.WindowsOpenGLRenderer, expected " +
                        "org.jetbrains.skiko.renderer.Direct3DRenderer. Compose is probably rendering with a " +
                        "different backend than the map host assumed.",
                ),
            ),
        )
        assertEquals(
            MapRenderFailureCause.NoMatchingVulkanDevice,
            mapRenderFailureCause(
                IllegalStateException(
                    "No Vulkan device supports [VK_KHR_external_memory_win32] and matches the Compose graphics device",
                ),
            ),
        )
        assertEquals(
            MapRenderFailureCause.VulkanImportUnsupported,
            mapRenderFailureCause(
                IllegalStateException("No compatible Vulkan memory type found for imported D3D12 resource"),
            ),
        )
        assertEquals(
            MapRenderFailureCause.Other,
            mapRenderFailureCause(IllegalStateException("Vulkan instance creation failed")),
        )
    }

    @Test
    fun aWrappedHostErrorIsClassifiedByItsCause() {
        val wrapped =
            RuntimeException(
                "render session failed",
                IllegalStateException("No compatible Vulkan memory type found for imported D3D12 resource"),
            )
        assertEquals(MapRenderFailureCause.VulkanImportUnsupported, mapRenderFailureCause(wrapped))
    }

    @Test
    fun theSurfaceFailureRecordIsReported() {
        val error = IllegalStateException("No Vulkan device supports [VK_KHR_external_memory_win32]")
        logger.log(MapLogLevel.Error, category = null, message = "Map surface failed", throwable = error)
        assertSame(error, MapRenderFailures.latest.value?.error)
    }

    @Test
    fun eachReportIsNewerThanTheOneBefore() {
        MapRenderFailures.report(IllegalStateException("first"))
        val first = checkNotNull(MapRenderFailures.latest.value).serial
        MapRenderFailures.report(IllegalStateException("second"))
        assertEquals(first + 1, MapRenderFailures.latest.value?.serial)
    }

    @Test
    fun otherMapRecordsReportNothing() {
        val before = MapRenderFailures.latest.value
        val error = IllegalStateException("close")
        logger.log(MapLogLevel.Error, category = null, message = "Map surface failed to close", throwable = error)
        logger.log(MapLogLevel.Warning, category = null, message = "Map surface failed", throwable = error)
        logger.log(MapLogLevel.Error, category = null, message = "Android map presentation failed", throwable = error)
        assertSame(before, MapRenderFailures.latest.value)
    }
}
