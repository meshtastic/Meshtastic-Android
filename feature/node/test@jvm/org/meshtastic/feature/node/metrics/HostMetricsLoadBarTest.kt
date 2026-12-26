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
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.proto.HostMetrics
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HostMetricsLoadBarTest {

    /** The proto carries load in 1/100ths, and a load of 1.00 is one fully busy core. */
    @Test
    fun `the load bar fills at a load of one`() = runComposeUiTest {
        val hostMetrics =
            HostMetrics.Builder()
                .also { wb ->
                    wb.load1 = 50
                    wb.load5 = 100
                    wb.load15 = 250
                }
                .build()
        setContent { MaterialTheme { HostMetricsCardContent(time = "", hostMetrics = hostMetrics) } }

        onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))).assertExists()
        onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(1f, 0f..1f))).assertCountEquals(2)
    }
}
