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
package org.meshtastic.feature.settings.debugging

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.mirror_key_left
import org.meshtastic.core.ui.input.INPUT_LEFT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DpadRingTest {

    /** Presses are hit-tested by physical angle, so a ring that mirrors shows Left where a press sends Right. */
    @Test
    fun leftIsDrawnWhereAPressSendsLeftInRtl() = runComposeUiTest {
        var leftLabel = ""
        val events = mutableListOf<Int>()
        setContent {
            leftLabel = stringResource(Res.string.mirror_key_left)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme {
                    DpadRing(
                        enabled = true,
                        onEvent = { events += it },
                        onSelect = {},
                        onSelectLong = {},
                        modifier = Modifier.testTag(RING),
                    )
                }
            }
        }
        waitUntil { leftLabel.isNotEmpty() }

        val ring = onNodeWithTag(RING).getBoundsInRoot()
        val left = onNodeWithContentDescription(leftLabel).getBoundsInRoot()
        assertTrue(left.right < (ring.left + ring.right) / 2)

        onNodeWithTag(RING).performTouchInput {
            down(centerLeft.copy(x = width * 0.1f))
            up()
        }
        waitForIdle()
        assertEquals(listOf(INPUT_LEFT), events)
    }

    private companion object {
        const val RING = "ring"
    }
}
