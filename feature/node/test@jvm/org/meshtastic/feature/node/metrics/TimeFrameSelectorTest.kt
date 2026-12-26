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
package org.meshtastic.feature.node.metrics

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.feature.node.model.TimeFrame
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TimeFrameSelectorTest {

    @Test
    fun `a time frame longer than the history reads as all`() = runComposeUiTest {
        setContent {
            MaterialTheme {
                TimeFrameSelector(
                    selectedTimeFrame = TimeFrame.TWENTY_FOUR_HOURS,
                    availableTimeFrames = listOf(TimeFrame.ONE_HOUR, TimeFrame.ALL_TIME),
                    onTimeFrameSelected = {},
                )
            }
        }

        onNodeWithText("All").assertIsSelected()
        onNodeWithText("1H").assertIsNotSelected()
    }
}
