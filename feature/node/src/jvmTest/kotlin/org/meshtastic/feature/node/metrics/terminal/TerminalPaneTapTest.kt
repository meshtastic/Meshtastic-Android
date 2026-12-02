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
package org.meshtastic.feature.node.metrics.terminal

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** In character mode a tap on the output brings the keyboard back; in line mode the output takes no clicks. */
@OptIn(ExperimentalTestApi::class)
class TerminalPaneTapTest {

    private val screen = TerminalScreenState(lines = listOf(TerminalLine("$ ls", emptyList())))

    private val showKeyboardAction =
        SemanticsMatcher("click labeled Show keyboard") {
            it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label == "Show keyboard"
        }

    private fun ComposeUiTest.setPane(onTap: (() -> Unit)?) = setContent {
        TerminalPane(screen = screen, fontSizeSp = 14, showCursor = onTap != null, onTap = onTap)
    }

    @Test
    fun `in character mode the screen reader click brings the keyboard back`() = runComposeUiTest {
        var taps = 0
        setPane(onTap = { taps++ })

        val action = onNode(showKeyboardAction).fetchSemanticsNode().config[SemanticsActions.OnClick].action
        val handled = runOnUiThread { action?.invoke() }

        assertEquals(true, handled)
        assertEquals(1, taps)
    }

    @Test
    fun `in character mode a tap on the output brings the keyboard back`() = runComposeUiTest {
        var taps = 0
        setPane(onTap = { taps++ })

        onNode(showKeyboardAction).performTouchInput { click() }

        runOnIdle { assertEquals(1, taps) }
    }

    @Test
    fun `in line mode the output offers no click action`() = runComposeUiTest {
        setPane(onTap = null)

        onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
