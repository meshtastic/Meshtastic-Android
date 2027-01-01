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

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.request_neighbor_info
import org.meshtastic.core.resources.request_position
import org.meshtastic.core.resources.request_telemetry
import org.meshtastic.core.resources.request_traceroute
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.node.model.SecondaryChannel
import kotlin.test.Test

/** Each refresh button is an icon alone, so its content description is all a screen reader can announce. */
@OptIn(ExperimentalTestApi::class)
class MetricRefreshButtonsTest {

    private fun ComposeUiTest.assertButtonNamed(label: StringResource, button: @Composable () -> Unit) {
        setContent { AppTheme { button() } }
        onNode(hasClickAction()).assertContentDescriptionEquals(getString(label))
    }

    @Test
    fun `telemetry refresh button is named for the telemetry request`() = runComposeUiTest {
        assertButtonNamed(Res.string.request_telemetry) { RequestTelemetryButton(onClick = {}) }
    }

    @Test
    fun `position refresh button is named for the position request`() = runComposeUiTest {
        assertButtonNamed(Res.string.request_position) { RequestPositionButton(onClick = {}) }
    }

    @Test
    fun `neighbor info refresh button is named for the neighbor info request`() = runComposeUiTest {
        assertButtonNamed(Res.string.request_neighbor_info) {
            RequestNeighborInfoButton(onClick = {}, cooldownTimestamp = null)
        }
    }

    @Test
    fun `traceroute refresh button is named for the traceroute request`() = runComposeUiTest {
        assertButtonNamed(Res.string.request_traceroute) {
            RequestTracerouteButton(onClick = {}, cooldownTimestamp = null)
        }
    }

    @Test
    fun `position and traceroute buttons keep their names and suppress long press without secondary channels`() =
        runComposeUiTest {
            setContent { AppTheme { RequestPositionButton(onClick = {}, secondaryChannels = emptyList()) } }
            onNode(hasClickAction()).assertContentDescriptionEquals(getString(Res.string.request_position))
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
        }

    @Test
    fun `position button keeps its name with secondary channels`() = runComposeUiTest {
        val channels = listOf(SecondaryChannel(index = 1, name = "Ops", positionEnabled = true))
        setContent { AppTheme { RequestPositionButton(onClick = {}, secondaryChannels = channels) } }
        val button = onNode(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        button.assertContentDescriptionEquals(getString(Res.string.request_position))
        button.performTouchInput { longClick() }
        onNode(hasText("Ops")).assertIsDisplayed()
    }

    @Test
    fun `position button suppresses long press when no secondary channel shares position`() = runComposeUiTest {
        val channels = listOf(SecondaryChannel(index = 1, name = "Ops", positionEnabled = false))
        setContent { AppTheme { RequestPositionButton(onClick = {}, secondaryChannels = channels) } }
        onNode(hasClickAction()).assertContentDescriptionEquals(getString(Res.string.request_position))
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
    }

    @Test
    fun `traceroute button keeps its name with secondary channels`() = runComposeUiTest {
        val channels = listOf(SecondaryChannel(index = 1, name = "Ops"))
        setContent {
            AppTheme {
                RequestTracerouteButton(onClick = {}, cooldownTimestamp = null, secondaryChannels = channels)
            }
        }
        val button = onNode(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        button.assertContentDescriptionEquals(getString(Res.string.request_traceroute))
        button.performTouchInput { longClick() }
        onNode(hasText("Ops")).assertIsDisplayed()
    }
}
