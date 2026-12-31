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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ImageComposeControlsTest {
    @Test
    fun theSelectedToolIsScrolledIntoARowTooNarrowForAllOfThem() = runComposeUiTest {
        setContent {
            AppTheme { ToolBar(ImageTool.Photo, onAction = {}, Modifier.width(150.dp)) }
        }
        waitForIdle()

        // Bounds are clipped to what shows, so a tool that is cut off measures less than it takes.
        val tool = onNodeWithContentDescription("Photo").fetchSemanticsNode()
        assertEquals(tool.size.width.toFloat(), tool.boundsInRoot.width)
    }

    @Test
    fun aShapeCanBePlacedWithoutADrag() = runComposeUiTest {
        val actions = mutableListOf<ImageAction>()
        setContent { AppTheme { ShapeRow(ImageTool.Arrow, onAction = { actions += it }) } }

        onNodeWithText("Add to center").performClick()

        assertEquals(listOf<ImageAction>(ImageAction.PlaceShape), actions)
    }
}
