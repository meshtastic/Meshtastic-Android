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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TouchBlockingBoxTest {

    private var closed = 0
    private var behind = 0

    @Test
    fun aTapThatMovesSlightlyStillReachesTheContent() = runComposeUiTest {
        showOverlay()

        onNodeWithTag(CLOSE).performTouchInput {
            down(center)
            moveBy(Offset(1f, 1f))
            up()
        }
        waitForIdle()

        assertEquals(1, closed)
        assertEquals(0, behind)
    }

    @Test
    fun aTapBesideTheContentDoesNotReachWhatIsBehind() = runComposeUiTest {
        showOverlay()

        onNodeWithTag(OVERLAY).performTouchInput { click(center) }
        waitForIdle()

        assertEquals(0, closed)
        assertEquals(0, behind)
    }

    private fun ComposeUiTest.showOverlay() = setContent {
        Box(Modifier.size(200.dp)) {
            Box(Modifier.fillMaxSize().clickable { behind++ })
            TouchBlockingBox(Modifier.fillMaxSize().testTag(OVERLAY)) {
                Box(Modifier.align(Alignment.TopStart).size(48.dp).testTag(CLOSE).clickable { closed++ })
            }
        }
    }

    private companion object {
        const val OVERLAY = "overlay"
        const val CLOSE = "close"
    }
}
