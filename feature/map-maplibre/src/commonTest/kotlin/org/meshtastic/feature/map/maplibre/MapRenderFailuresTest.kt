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
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

// The messages are the ones maplibre-compose threw on a Windows 11 VM: forced off Direct3D, on Mesa Dozen, and with
// Compose on the console adapter while Vulkan had only the GPU.
class MapRenderFailuresTest {
    private val logger = KermitMapLogger(Logger(loggerConfigInit(), tag = "Test"))

    @AfterTest
    fun reset() = MapRenderFailures.clear()

    @Test
    fun eachDesktopHostErrorPicksItsCause() {
        assertEquals(
            MapRenderFailureCause.NotDirect3D,
            mapRenderFailureCause(
                IllegalStateException(
                    "Skiko redrawer was org.jetbrains.skiko.redrawer.WindowsSoftwareRedrawer, expected " +
                        "org.jetbrains.skiko.redrawer.Direct3DRedrawer. Compose is probably rendering with a " +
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
    fun theSurfaceFailureRecordReportsItsError() {
        val error = IllegalStateException("No Vulkan device supports [VK_KHR_external_memory_win32]")
        logger.log(MapLogLevel.Error, category = null, message = "Map surface failed", throwable = error)
        assertSame(error, MapRenderFailures.latest.value)
    }

    @Test
    fun otherMapRecordsReportNothing() {
        val error = IllegalStateException("close")
        logger.log(MapLogLevel.Error, category = null, message = "Map surface failed to close", throwable = error)
        logger.log(MapLogLevel.Warning, category = null, message = "Map surface failed", throwable = error)
        logger.log(MapLogLevel.Error, category = null, message = "Android map presentation failed", throwable = error)
        assertNull(MapRenderFailures.latest.value)
    }
}
