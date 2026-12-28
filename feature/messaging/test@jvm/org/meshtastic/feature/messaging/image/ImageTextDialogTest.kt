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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ImageTextDialogTest {
    @Test
    fun aCaptionPlacedByTheBottomEdgeStaysInsideTheImage() = runComposeUiTest {
        var added: SketchItem.Label? = null
        setContent {
            AppTheme {
                ImageTextDialog(Offset(16f, 315f), argb = -1, Size(320f, 320f), onAdd = { added = it }, onDismiss = {})
            }
        }
        onNode(hasSetTextAction()).performTextInput("On my way")

        onNodeWithText("Add").performClick()
        waitForIdle()

        val label = assertNotNull(added)
        // One line of text is at least its font size tall.
        assertTrue(label.at.y + label.size <= 320f, "The caption starts at ${label.at.y}, too low to fit")
    }
}
