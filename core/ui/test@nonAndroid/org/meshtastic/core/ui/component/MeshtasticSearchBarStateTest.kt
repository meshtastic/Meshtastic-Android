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

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import kotlinx.coroutines.CoroutineScope
import org.meshtastic.core.navigation.ConnectionsRoute
import org.meshtastic.core.navigation.ContactsRoute
import org.meshtastic.core.navigation.MapRoute
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.navigation.rememberMultiBackstack
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class MeshtasticSearchBarStateTest {

    @Test
    fun anExpandedBarComesBackCollapsedWhenItsScreenReturns() = runComposeUiTest {
        val states = mutableListOf<SearchBarState>()
        lateinit var push: () -> Unit
        lateinit var pop: () -> Unit
        setContent {
            val multiBackstack = rememberMultiBackstack(NodesRoute.Nodes)
            push = { multiBackstack.activeBackStack.add(NodesRoute.NodeDetail(destNum = 1)) }
            pop = { multiBackstack.goBack() }
            AppTheme {
                MeshtasticNavDisplay(
                    multiBackstack = multiBackstack,
                    entryProvider =
                    entryProvider<NavKey> {
                        entry<NodesRoute.Nodes> {
                            val state = rememberMeshtasticSearchBarState()
                            SideEffect { if (states.lastOrNull() !== state) states += state }
                            MeshtasticSearchBar(
                                query = "",
                                onQueryChange = {},
                                placeholder = "Search",
                                searchBarState = state,
                            )
                        }
                        entry<NodesRoute.NodeDetail> { Text("detail") }
                        // The display composes every tab's root.
                        entry<MapRoute.Map> { Text("map tab") }
                        entry<ContactsRoute.Contacts> { Text("messages tab") }
                        entry<SettingsRoute.Settings> { Text("settings tab") }
                        entry<SettingsRoute.ConfigFiles> { Text("config files tab") }
                        entry<ConnectionsRoute.Connections> { Text("connections tab") }
                    },
                )
            }
        }

        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) { states.last().currentValue == SearchBarValue.Expanded }

        runOnIdle { push() }
        waitForIdle()
        runOnIdle { pop() }
        waitForIdle()

        assertNotSame(states.first(), states.last(), "the list screen was never recomposed from saved state")
        assertEquals(SearchBarValue.Collapsed, states.last().currentValue)
    }

    @Test
    fun collapseThenRunsItsActionOnlyOnceAnExpandInFlightHasCollapsed() = runComposeUiTest {
        lateinit var state: SearchBarState
        lateinit var scope: CoroutineScope
        setContent {
            state = rememberMeshtasticSearchBarState()
            scope = rememberCoroutineScope()
            AppTheme {
                MeshtasticSearchBar(query = "", onQueryChange = {}, placeholder = "Search", searchBarState = state)
            }
        }
        mainClock.autoAdvance = false
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        repeat(EXPAND_FRAMES) { mainClock.advanceTimeByFrame() }
        assertTrue(state.isAnimating && state.progress > 0f, "the expand was not caught in flight")

        var progressSeenByAction: Float? = null
        runOnUiThread { state.collapseThen(scope) { progressSeenByAction = state.progress } }
        mainClock.autoAdvance = true
        waitForIdle()

        assertEquals(0f, progressSeenByAction)
    }

    private companion object {
        const val EXPAND_FRAMES = 3
    }
}
