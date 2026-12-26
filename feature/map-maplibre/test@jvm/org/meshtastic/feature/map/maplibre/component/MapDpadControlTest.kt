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
package org.meshtastic.feature.map.maplibre.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.util.LocalTvMode
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MapDpadControlTest {
    private val moves = mutableListOf<Any>()

    @Test
    fun `Select enters pan mode, where the D-pad pans and Select zooms`() = runComposeUiTest {
        showMap()
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        press(Key.DirectionUp)
        press(Key.DirectionCenter)

        assertEquals(listOf<Any>(Offset(0.25f, 0f), Offset(0f, -0.25f), 1.0), moves)
        onNodeWithTag("map").assertIsFocused()
    }

    @Test
    fun `holding Select zooms out once and does not zoom in on release`() = runComposeUiTest {
        showMap()
        press(Key.DirectionCenter)
        onRoot().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(HOLD_MS)
            keyUp(Key.DirectionCenter)
        }

        assertEquals(listOf<Any>(-1.0), moves)
    }

    @Test
    fun `Up reaches the toolbar and Down returns to a map that is not in pan mode`() = runComposeUiTest {
        showMap()
        press(Key.DirectionUp)
        onNodeWithTag("button").assertIsFocused()

        press(Key.DirectionDown)
        onNodeWithTag("map").assertIsFocused()
        assertEquals(emptyList(), moves)
    }

    private fun ComposeUiTest.showMap() {
        setContent {
            CompositionLocalProvider(LocalTvMode provides true) {
                val dpad = rememberMapDpadControl(onPan = { moves += it }, onZoom = { moves += it })
                Box(Modifier.size(400.dp).testTag("map").then(dpad.map)) {
                    // Stands in for the library's map, which takes focus itself.
                    Box(Modifier.size(400.dp).then(dpad.surface).focusable())
                    Button(onClick = {}, modifier = dpad.toolbar.testTag("button")) { Text("Layers") }
                }
            }
        }
        onNodeWithTag("map").requestFocus()
    }

    private fun ComposeUiTest.press(key: Key) {
        onRoot().performKeyInput { pressKey(key) }
        waitForIdle()
    }
}

/** Past the key repeat delay, and long enough for several repeats. */
private const val HOLD_MS = 1_000L
