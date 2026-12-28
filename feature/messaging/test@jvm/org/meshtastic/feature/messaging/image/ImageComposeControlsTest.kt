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

package org.meshtastic.feature.messaging.image

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ImageComposeControlsTest {
    @Test
    fun theSelectedToolIsScrolledIntoARowTooNarrowForAllOfThem() = runComposeUiTest {
        val state = ImageComposeUiState(maxBytes = 163, tool = ImageTool.Text)
        setContent { AppTheme { DrawPanel(state, onAction = {}, onAddText = {}, Modifier.width(300.dp)) } }
        waitForIdle()

        // Bounds are clipped to what shows, so a tool that is cut off measures less than its 48 dp.
        val shown = onNodeWithContentDescription("Text").fetchSemanticsNode().boundsInRoot.width
        assertEquals(with(density) { 48.dp.toPx() }, shown)
    }
}
