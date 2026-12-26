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

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.Telemetry
import kotlin.test.Test

/** The gas resistance rules in meshtastic/design#53: charted after IAQ, and off by default while IAQ shows. */
@OptIn(ExperimentalTestApi::class)
class EnvironmentGasResistanceChartTest {

    private fun ComposeUiTest.showChart(
        choices: Map<String, Boolean> = emptyMap(),
        reading: EnvironmentMetrics.Builder.() -> Unit,
    ) {
        val telemetries =
            listOf(1_700_000_000, 1_700_000_600).map { time ->
                Telemetry.Builder()
                    .also { wb ->
                        wb.time = time
                        wb.environment_metrics = EnvironmentMetrics.Builder().also(reading).build()
                    }
                    .build()
            }
        setContent {
            MaterialTheme {
                EnvironmentMetricsChart(
                    modifier = Modifier.size(400.dp, 600.dp),
                    telemetries = telemetries,
                    graphData = EnvironmentMetricsState(telemetries).environmentMetricsForGraphing(),
                    isFahrenheit = false,
                    isImperial = false,
                    vicoScrollState = rememberVicoScrollState(),
                    selectedX = null,
                    onPointSelected = {},
                    seriesChoices = choices,
                )
            }
        }
    }

    @Test
    fun `gas resistance is charted when it is the only gas reading`() = runComposeUiTest {
        showChart { gas_resistance = 120f }

        onNodeWithText("Gas Resistance").assertIsSelected()
    }

    @Test
    fun `gas resistance starts off while IAQ shows`() = runComposeUiTest {
        showChart {
            iaq = 60
            gas_resistance = 120f
        }

        onNodeWithText("IAQ").assertIsSelected()
        onNodeWithText("Gas Resistance").assertIsNotSelected()
    }

    @Test
    fun `gas resistance the user turned on shows beside IAQ`() = runComposeUiTest {
        showChart(choices = mapOf(Environment.GAS_RESISTANCE.name to true)) {
            iaq = 60
            gas_resistance = 120f
        }

        onNodeWithText("Gas Resistance").assertIsSelected()
    }
}
