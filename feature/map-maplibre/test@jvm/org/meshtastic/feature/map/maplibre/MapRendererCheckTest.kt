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

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.skiko.GraphicsApi
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// Expected from DesktopMapPresentationHostImpl at maplibre-compose v0.22.0: supportsReadbackFallback is false for Metal
// and true for the Linux and Windows hosts.
@OptIn(ExperimentalTestApi::class)
class MapRendererCheckTest {
    @Test
    fun onlyAnOsWithoutTheFrameCopyFallbackNeedsItsRenderer() {
        assertNull(rendererMismatch("Windows 11", GraphicsApi.DIRECT3D))
        assertNull(rendererMismatch("Windows 11", GraphicsApi.OPENGL))
        assertNull(rendererMismatch("Linux", GraphicsApi.OPENGL))
        assertNull(rendererMismatch("Linux", GraphicsApi.SOFTWARE_FAST))
        assertNull(rendererMismatch("Mac OS X", GraphicsApi.METAL))
        assertNotNull(rendererMismatch("Mac OS X", GraphicsApi.SOFTWARE_COMPAT))
    }

    @Test
    fun anOsWithNoMapHostIsLeftToTheMap() {
        assertNull(rendererMismatch("FreeBSD", GraphicsApi.SOFTWARE_FAST))
    }

    // Past the guard the screen needs this module's DI graph, which isn't here, so a guard that ignores the mismatch
    // fails with a graph error instead of showing the cause.
    @Test
    fun aRendererMismatchStopsTheMapScreenAndShowsWhy() = runComposeUiTest {
        val mismatch = checkNotNull(rendererMismatch("Mac OS X", GraphicsApi.SOFTWARE_FAST))
        setContent {
            CompositionLocalProvider(LocalMapRendererMismatch provides { mismatch }) {
                MapLibreMapViewProvider()
                    .MapView(
                        modifier = Modifier,
                        navigateToNodeDetails = {},
                        waypointId = null,
                        sitePlannerNodeNum = null,
                    )
            }
        }
        onNodeWithText(mismatch).assertIsDisplayed()
    }
}
