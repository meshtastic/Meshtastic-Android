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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NodeCardGlowTest {

    /** A read of the animated alpha in composition recomposes the whole node card on every frame of the glow. */
    @Test
    fun glowDoesNotRecomposeTheCardPerFrame() = runComposeUiTest {
        var lastHeard by mutableIntStateOf(1)
        var compositions = 0
        setContent {
            MaterialTheme {
                Box(Modifier.nodeCardGlow(lastHeard = lastHeard, nodeColor = Color.Red).size(40.dp))
                SideEffect { compositions++ }
            }
        }
        waitForIdle()
        val beforePacket = compositions

        lastHeard = 2
        waitForIdle()

        assertEquals(1, compositions - beforePacket)
    }
}
