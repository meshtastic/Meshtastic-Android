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

import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.meshtastic.core.navigation.MeshtasticNavSavedStateConfig
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class MeshtasticSearchBarTest {

    @Test
    fun expandedStateDoesNotRestoreAcrossNavigationWhileQueryIsPreserved() = runComposeUiTest {
        lateinit var backStack: NavBackStack<NavKey>
        lateinit var capturedSearchBarState: SearchBarState
        lateinit var scope: CoroutineScope
        var latestQuery = ""

        setContent {
            scope = rememberCoroutineScope()
            backStack = rememberNavBackStack(MeshtasticNavSavedStateConfig, NodesRoute.Nodes)
            AppTheme {
                MeshtasticNavDisplay(
                    backStack = backStack,
                    entryProvider =
                    entryProvider<NavKey> {
                        searchNavGraph(
                            onSearchBarState = { capturedSearchBarState = it },
                            onQueryChanged = { latestQuery = it },
                        )
                    },
                )
            }
        }

        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performTextInput("satan")
        waitUntil(timeoutMillis = 5_000) { latestQuery == "satan" }

        runOnIdle { scope.launch { capturedSearchBarState.animateToExpanded() } }
        waitUntil(timeoutMillis = 5_000) { capturedSearchBarState.currentValue == SearchBarValue.Expanded }

        // Navigate forward without collapsing first to simulate uncollapsed forward navigation.
        runOnIdle { backStack.add(NodesRoute.NodeDetail(destNum = 1)) }
        waitForIdle()
        onNodeWithText("Detail").assertIsDisplayed()

        // Pop back to the list: the query stays, but the modal search overlay must not reopen.
        runOnIdle { backStack.removeLastOrNull() }
        waitForIdle()

        assertEquals(SearchBarValue.Collapsed, capturedSearchBarState.currentValue)
        assertEquals("satan", latestQuery)
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).assertIsDisplayed()
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).assertTextContains("satan")
    }

    @Test
    fun collapseImmediatelyDismissesExpandedOverlay() = runComposeUiTest {
        lateinit var searchBarState: SearchBarState
        lateinit var scope: CoroutineScope

        setContent {
            scope = rememberCoroutineScope()
            searchBarState = rememberMeshtasticSearchBarState()
            AppTheme {
                MeshtasticSearchBar(
                    query = "satan",
                    onQueryChange = {},
                    placeholder = "Search nodes",
                    clearDescription = "Clear",
                    searchBarState = searchBarState,
                    expandedContent = {
                        Button(onClick = { scope.launch { searchBarState.collapseImmediately() } }) {
                            Text("Pick node")
                        }
                    },
                )
            }
        }

        runOnIdle { scope.launch { searchBarState.animateToExpanded() } }
        waitUntil(timeoutMillis = 5_000) { searchBarState.currentValue == SearchBarValue.Expanded }
        onNodeWithText("Pick node").assertIsDisplayed()

        onNodeWithText("Pick node").performClick()
        waitUntil(timeoutMillis = 5_000) { searchBarState.currentValue == SearchBarValue.Collapsed }
        assertEquals(SearchBarValue.Collapsed, searchBarState.currentValue)
    }

    private fun EntryProviderScope<NavKey>.searchNavGraph(
        onSearchBarState: (SearchBarState) -> Unit,
        onQueryChanged: (String) -> Unit,
    ) {
        entry<NodesRoute.Nodes> { SearchListScreen(onSearchBarState, onQueryChanged) }
        entry<NodesRoute.NodeDetail> { Text("Detail") }
    }

    @Composable
    private fun SearchListScreen(onSearchBarState: (SearchBarState) -> Unit, onQueryChanged: (String) -> Unit) {
        var query by rememberSaveable { mutableStateOf("") }
        val searchBarState = rememberMeshtasticSearchBarState()
        onSearchBarState(searchBarState)
        MeshtasticSearchBar(
            query = query,
            onQueryChange = {
                query = it
                onQueryChanged(it)
            },
            placeholder = "Search nodes",
            clearDescription = "Clear",
            searchBarState = searchBarState,
        )
    }
}
