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
package org.meshtastic.core.ui.util

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class KeepScreenOnWhileTest {
    @Test
    fun `a screen keeping awake holds the platform wake lock until it stops`() = runComposeUiTest {
        var held = 0
        val lock = ScreenWakeLock {
            held++
            AutoCloseable { held-- }
        }
        var keepAwake by mutableStateOf(true)
        setContent {
            CompositionLocalProvider(LocalScreenWakeLock provides lock) { Box(Modifier.keepScreenOnWhile(keepAwake)) }
        }

        waitForIdle()
        assertEquals(1, held)

        keepAwake = false
        waitForIdle()
        assertEquals(0, held)
    }
}
