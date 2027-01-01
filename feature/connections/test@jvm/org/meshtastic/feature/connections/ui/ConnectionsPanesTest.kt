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
package org.meshtastic.feature.connections.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test

/** A window that crosses the two-pane breakpoint, as a rotation, fold or resize does. */
@OptIn(ExperimentalTestApi::class)
class ConnectionsPanesTest {

    @Test
    fun resizingAcrossTheBreakpointShowsTheHeaderAndKeepsTheListState() = runComposeUiTest {
        val window = ResizableWindow()
        setContent {
            CompositionLocalProvider(LocalWindowInfo provides window) { AppTheme { Panes() } }
        }
        onNodeWithText("list taps 0").performClick()
        onNodeWithText("list taps 1").assertIsDisplayed()

        repeat(3) {
            window.wide = !window.wide
            waitForIdle()
            onNodeWithText("header").assertIsDisplayed()
            onNodeWithText("list taps 1").assertIsDisplayed()
        }
    }

    @Composable
    private fun Panes() {
        Scaffold { padding ->
            ConnectionsPanes(
                paddingValues = padding,
                fabClearance = 0.dp,
                header = { Text("header") },
                deviceList = { modifier, contentPadding: PaddingValues, header ->
                    var taps by remember { mutableIntStateOf(0) }
                    LazyColumn(modifier = modifier, contentPadding = contentPadding) {
                        header?.let { item(key = "header") { it() } }
                        item(key = "device") { TextButton(onClick = { taps++ }) { Text("list taps $taps") } }
                    }
                },
            )
        }
    }

    private class ResizableWindow : WindowInfo {
        var wide by mutableStateOf(true)
        override val isWindowFocused = true
        override val containerDpSize: DpSize
            get() = if (wide) DpSize(1000.dp, 700.dp) else DpSize(400.dp, 700.dp)

        override val containerSize: IntSize
            get() = if (wide) IntSize(1000, 700) else IntSize(400, 700)
    }
}
