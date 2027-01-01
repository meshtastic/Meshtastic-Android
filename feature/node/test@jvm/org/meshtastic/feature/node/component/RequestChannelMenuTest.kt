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
package org.meshtastic.feature.node.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.Node
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.exchange_position
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.request_on_channel
import org.meshtastic.core.resources.request_position
import org.meshtastic.core.resources.request_traceroute
import org.meshtastic.core.resources.userinfo
import org.meshtastic.core.ui.icon.Channel
import org.meshtastic.core.ui.icon.Counter1
import org.meshtastic.core.ui.icon.Counter2
import org.meshtastic.core.ui.icon.Counter3
import org.meshtastic.core.ui.icon.Counter4
import org.meshtastic.core.ui.icon.Counter5
import org.meshtastic.core.ui.icon.Counter6
import org.meshtastic.core.ui.icon.Counter7
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.node.compass.CompassUiState
import org.meshtastic.feature.node.metrics.RequestPositionButton
import org.meshtastic.feature.node.metrics.RequestTracerouteButton
import org.meshtastic.feature.node.model.LogsType
import org.meshtastic.feature.node.model.NodeDetailAction
import org.meshtastic.feature.node.model.SecondaryChannel
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RequestChannelMenuTest {

    private val testChannels =
        listOf(
            SecondaryChannel(index = 1, name = "Ops", positionEnabled = true),
            SecondaryChannel(index = 2, name = "Backup", positionEnabled = true),
        )

    private val remoteNode =
        Node(
            num = 42,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = "!0000002a"
                    wb.long_name = "Alice"
                }
                .build(),
        )

    @Test
    fun `position refresh button opens channel menu on long press and keeps default tap`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                RequestPositionButton(
                    onClick = { defaultClicks++ },
                    secondaryChannels = testChannels,
                    onSelectChannel = { selectedChannels += it },
                )
            }
        }

        val button = onNode(hasContentDescription(getString(Res.string.request_position)))
        button.performClick()
        assertEquals(1, defaultClicks)
        assertEquals(emptyList(), selectedChannels)

        button.performTouchInput { longClick() }
        onNode(hasText(getString(Res.string.request_on_channel))).assertIsDisplayed()
        onNode(hasText("Ops")).assertIsDisplayed()
        onNode(hasText("Backup")).assertIsDisplayed()
        onNode(hasContentDescription("1: Ops")).assertIsDisplayed()
        onNode(hasContentDescription("2: Backup")).assertIsDisplayed()
        onAllNodes(hasContentDescription("0:", substring = true)).assertCountEquals(0)

        onNode(hasText("Backup")).performClick()
        assertEquals(listOf(2), selectedChannels)
        assertEquals(1, defaultClicks)
    }

    @Test
    fun `position refresh button opens channel menu on right click`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                RequestPositionButton(
                    onClick = { defaultClicks++ },
                    secondaryChannels = testChannels,
                    onSelectChannel = { selectedChannels += it },
                )
            }
        }

        val button = onNode(hasContentDescription(getString(Res.string.request_position)))
        button.performMouseInput { rightClick() }
        onNode(hasText("Backup")).assertIsDisplayed().performClick()

        assertEquals(listOf(2), selectedChannels)
        assertEquals(0, defaultClicks)
    }

    @Test
    fun `traceroute refresh button opens channel menu when not cooling down`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                RequestTracerouteButton(
                    onClick = { defaultClicks++ },
                    cooldownTimestamp = null,
                    secondaryChannels = testChannels,
                    onSelectChannel = { selectedChannels += it },
                )
            }
        }

        onNode(hasContentDescription(getString(Res.string.request_traceroute))).performTouchInput { longClick() }
        onNode(hasText("Ops")).assertIsDisplayed().performClick()

        assertEquals(listOf(1), selectedChannels)
        assertEquals(0, defaultClicks)
    }

    @Test
    fun `traceroute refresh button suppresses menu and tap during cooldown`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                RequestTracerouteButton(
                    onClick = { defaultClicks++ },
                    cooldownTimestamp = nowMillis,
                    secondaryChannels = testChannels,
                    onSelectChannel = { selectedChannels += it },
                )
            }
        }

        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
        val button = onNode(hasContentDescription(getString(Res.string.request_traceroute), substring = true))
        button.performClick()
        button.performTouchInput { longClick() }
        onAllNodes(hasText("Ops")).assertCountEquals(0)
        assertEquals(0, defaultClicks)
        assertEquals(emptyList(), selectedChannels)
    }

    @Test
    fun `traceroute refresh button ignores right click during cooldown`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                RequestTracerouteButton(
                    onClick = { defaultClicks++ },
                    cooldownTimestamp = nowMillis,
                    secondaryChannels = testChannels,
                    onSelectChannel = { selectedChannels += it },
                )
            }
        }

        onNode(hasContentDescription(getString(Res.string.request_traceroute), substring = true)).performMouseInput {
            rightClick()
        }
        onAllNodes(hasText("Ops")).assertCountEquals(0)
        assertEquals(0, defaultClicks)
        assertEquals(emptyList(), selectedChannels)
    }

    @Test
    fun `telemetric actions only enable channel picker on user info traceroute and position`() = runComposeUiTest {
        val actions = mutableListOf<NodeDetailAction>()

        setContent {
            AppTheme {
                TelemetricActionsSection(
                    node = remoteNode,
                    ourNode = remoteNode.copy(num = 1),
                    availableLogs = emptySet(),
                    lastTracerouteTime = null,
                    lastRequestNeighborsTime = null,
                    displayUnits = MeasurementSystem.METRIC,
                    isFahrenheit = false,
                    onAction = { actions += it },
                    canRequestNeighborInfo = true,
                    secondaryChannels = testChannels,
                )
            }
        }

        // Only User Info, Traceroute, and Position buttons should expose OnLongClick (other rows keep only the
        // hidden-from-accessibility TooltipBox anchor with no click action).
        onAllNodes(hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .assertCountEquals(3)

        val userInfoLabel = getString(Res.string.userinfo)
        onNode(hasContentDescription(userInfoLabel, substring = true) and hasClickAction()).performTouchInput {
            longClick()
        }
        onNode(hasText("Ops")).performClick()

        assertEquals<List<NodeDetailAction>>(
            listOf(NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.RequestUserInfo(remoteNode, channelIndex = 1))),
            actions,
        )
    }

    @Test
    fun `compass exchange position button opens channel menu only when secondary channels exist`() = runComposeUiTest {
        var defaultClicks = 0
        val selectedChannels = mutableListOf<Int>()

        setContent {
            AppTheme {
                // Constrain to phone width so the compass dial leaves the exchange button inside the test viewport.
                Box(modifier = Modifier.width(400.dp)) {
                    CompassSheetContent(
                        uiState = CompassUiState(targetName = "Alice", lastUpdateAgeSeconds = 120L),
                        onRequestLocationPermission = {},
                        onOpenLocationSettings = {},
                        onRequestPosition = { defaultClicks++ },
                        secondaryChannels = testChannels,
                        onRequestPositionOnChannel = { selectedChannels += it },
                    )
                }
            }
        }

        val button = onNode(hasText(getString(Res.string.exchange_position)) and hasClickAction())
        button.performClick()
        assertEquals(1, defaultClicks)

        button.performTouchInput { longClick() }
        onNode(hasText("Ops")).performClick()
        assertEquals(listOf(1), selectedChannels)
    }

    @Test
    fun `compass exchange position button suppresses channel menu without secondary channels`() = runComposeUiTest {
        var defaultClicks = 0

        setContent {
            AppTheme {
                Box(modifier = Modifier.width(400.dp)) {
                    CompassSheetContent(
                        uiState = CompassUiState(targetName = "Alice", lastUpdateAgeSeconds = 120L),
                        onRequestLocationPermission = {},
                        onOpenLocationSettings = {},
                        onRequestPosition = { defaultClicks++ },
                        secondaryChannels = emptyList(),
                    )
                }
            }
        }

        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
        val button = onNode(hasText(getString(Res.string.exchange_position)) and hasClickAction())
        button.performClick()
        assertEquals(1, defaultClicks)
        button.performTouchInput { longClick() }
        onAllNodes(hasText("Ops")).assertCountEquals(0)
    }

    @Test
    fun `position requests exclude channels without position sharing while user info keeps them`() = runComposeUiTest {
        val mixedChannels =
            listOf(
                SecondaryChannel(index = 1, name = "NoPos", positionEnabled = false),
                SecondaryChannel(index = 2, name = "WithPos", positionEnabled = true),
            )
        val actions = mutableListOf<NodeDetailAction>()

        setContent {
            AppTheme {
                TelemetricActionsSection(
                    node = remoteNode,
                    ourNode = remoteNode.copy(num = 1),
                    availableLogs = emptySet(),
                    lastTracerouteTime = null,
                    lastRequestNeighborsTime = null,
                    displayUnits = MeasurementSystem.METRIC,
                    isFahrenheit = false,
                    onAction = { actions += it },
                    secondaryChannels = mixedChannels,
                )
            }
        }

        // User Info still offers both channels.
        val userInfoLabel = getString(Res.string.userinfo)
        onNode(hasContentDescription(userInfoLabel, substring = true) and hasClickAction()).performTouchInput {
            longClick()
        }
        onNode(hasText("NoPos")).assertIsDisplayed()
        onNode(hasText("WithPos")).assertIsDisplayed().performClick()

        // Position offers only the channel with position_precision > 0.
        val positionLabel = getString(LogsType.POSITIONS.titleRes)
        onNode(hasContentDescription(positionLabel, substring = true) and hasClickAction()).performTouchInput {
            longClick()
        }
        onAllNodes(hasText("NoPos")).assertCountEquals(0)
        onNode(hasText("WithPos")).assertIsDisplayed().performClick()

        assertEquals<List<NodeDetailAction>>(
            listOf(
                NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.RequestUserInfo(remoteNode, channelIndex = 2)),
                NodeDetailAction.HandleNodeMenuAction(NodeMenuAction.RequestPosition(remoteNode, channelIndex = 2)),
            ),
            actions,
        )
    }

    @Test
    fun `compass button suppresses picker when no secondary channel shares position`() = runComposeUiTest {
        val noPosChannels = listOf(SecondaryChannel(index = 1, name = "NoPos", positionEnabled = false))

        setContent {
            AppTheme {
                Box(modifier = Modifier.width(400.dp)) {
                    CompassSheetContent(
                        uiState = CompassUiState(targetName = "Alice", lastUpdateAgeSeconds = 120L),
                        onRequestLocationPermission = {},
                        onOpenLocationSettings = {},
                        onRequestPosition = {},
                        secondaryChannels = noPosChannels,
                    )
                }
            }
        }

        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
    }

    @Test
    fun `channelIndexIcon maps secondary indices to counter icons`() = runComposeUiTest {
        setContent {
            AppTheme {
                assertEquals(MeshtasticIcons.Counter1, channelIndexIcon(1))
                assertEquals(MeshtasticIcons.Counter2, channelIndexIcon(2))
                assertEquals(MeshtasticIcons.Counter3, channelIndexIcon(3))
                assertEquals(MeshtasticIcons.Counter4, channelIndexIcon(4))
                assertEquals(MeshtasticIcons.Counter5, channelIndexIcon(5))
                assertEquals(MeshtasticIcons.Counter6, channelIndexIcon(6))
                assertEquals(MeshtasticIcons.Counter7, channelIndexIcon(7))
                assertEquals(MeshtasticIcons.Channel, channelIndexIcon(99))
            }
        }
    }
}
