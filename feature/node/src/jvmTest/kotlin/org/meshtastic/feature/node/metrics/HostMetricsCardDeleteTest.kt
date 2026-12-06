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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.proto.HostMetrics
import org.meshtastic.proto.Telemetry
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class HostMetricsCardDeleteTest {

    @Test
    fun `delete in the long press menu asks to delete the entry`() = runComposeUiTest {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = 1
                    wb.host_metrics = HostMetrics.Builder().also { it.uptime_seconds = 60 }.build()
                }
                .build()
        var deletes = 0
        setContent {
            MaterialTheme {
                HostMetricsCard(telemetry = telemetry, isSelected = false, onClick = {}, onDelete = { deletes++ })
            }
        }

        onNode(hasClickAction()).performTouchInput { longClick() }
        onNodeWithText("Delete").performClick()

        assertEquals(1, deletes)
        onNodeWithText("Delete").assertDoesNotExist()
    }
}
