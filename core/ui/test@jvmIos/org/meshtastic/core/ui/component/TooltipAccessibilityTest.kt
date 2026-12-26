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

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.flow.emptyFlow
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.navigation.TopLevelDestination
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_node_muted
import org.meshtastic.core.resources.connect
import org.meshtastic.core.resources.disconnected
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.live_update_unread
import org.meshtastic.core.resources.messages
import org.meshtastic.core.resources.unmessageable
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test

/** A tooltip's anchor is a control to accessibility services unless hidden, so it adds a small, unnamed stop. */
@OptIn(ExperimentalTestApi::class)
class TooltipAccessibilityTest {

    private val exposedTooltipAnchor =
        SemanticsMatcher("long-clickable, not clickable, not hidden") {
            SemanticsActions.OnLongClick in it.config &&
                SemanticsActions.OnClick !in it.config &&
                SemanticsProperties.HideFromAccessibility !in it.config
        }

    private fun ComposeUiTest.assertNoTooltipAnchorIsExposed() =
        onAllNodes(exposedTooltipAnchor, useUnmergedTree = true).assertCountEquals(0)

    @Test
    fun navigationTabsCarryTheirOwnNameAndState() = runComposeUiTest {
        setContent {
            MaterialTheme {
                NavigationBar {
                    listOf(TopLevelDestination.Messages, TopLevelDestination.Connect).forEach { destination ->
                        NavigationBarItem(
                            selected = false,
                            onClick = {},
                            modifier =
                            Modifier.navigationTabSemantics(
                                name = destination.label,
                                state =
                                navigationTabState(
                                    destination = destination,
                                    connectionState = ConnectionState.Disconnected,
                                    nodeRestartExpected = false,
                                    unreadMessageCount = 3,
                                ),
                            ),
                            icon = {
                                NavigationIconContent(
                                    destination = destination,
                                    connectionState = ConnectionState.Disconnected,
                                    unreadMessageCount = 3,
                                    selectedDevice = null,
                                    meshActivityFlow = emptyFlow(),
                                )
                            },
                        )
                    }
                }
            }
        }

        onNode(
            hasContentDescription(getString(Res.string.messages)) and
                hasStateDescription(getString(Res.string.live_update_unread, 3)),
        )
            .assertExists()
        onNode(
            hasContentDescription(getString(Res.string.connect)) and
                hasStateDescription(getString(Res.string.disconnected)),
        )
            .assertExists()
        assertNoTooltipAnchorIsExposed()
    }

    @Test
    fun nodeRowSpeaksForItsStatusBadges() = runComposeUiTest {
        val node =
            Node(
                num = 1928,
                user =
                User.Builder()
                    .also { wb ->
                        wb.long_name = "Minnie Mouse"
                        wb.is_unmessagable = true
                    }
                    .build(),
                isMuted = true,
                isFavorite = true,
            )
        setContent {
            MaterialTheme {
                NodeItem(
                    thisNode = null,
                    thatNode = node,
                    distanceUnits = MeasurementSystem.METRIC,
                    tempInFahrenheit = false,
                    connectionState = ConnectionState.Connected,
                )
            }
        }

        onNode(
            hasContentDescription(getString(Res.string.unmessageable), substring = true) and
                hasContentDescription(getString(Res.string.a11y_node_muted), substring = true),
        )
            .assertExists()
        assertNoTooltipAnchorIsExposed()
    }

    @Test
    fun menuButtonIsNamedAndNotInsideAHiddenAnchor() = runComposeUiTest {
        setContent {
            MaterialTheme {
                MenuFAB(expanded = false, onExpandedChange = {}, items = emptyList(), contentDescription = "Import")
            }
        }

        onNode(hasClickAction() and hasContentDescription("Import")).assertExists()
        // Android hides everything inside a hidden anchor, the button included.
        val hidden = SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)
        onAllNodes(hasClickAction() and hasAnyAncestor(hidden), useUnmergedTree = true).assertCountEquals(0)
        assertNoTooltipAnchorIsExposed()
    }
}
