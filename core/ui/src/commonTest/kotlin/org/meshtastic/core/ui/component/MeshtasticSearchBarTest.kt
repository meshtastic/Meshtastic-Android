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
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
    fun expandedOverlayDefersWhileTransitionUnsettledAndRestoresWhenSettled() = runComposeUiTest {
        var settled by mutableStateOf(true)
        val expandedTag = SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX

        setContent {
            AppTheme {
                CompositionLocalProvider(LocalNavEntryTransitionSettled provides settled) {
                    MeshtasticSearchBar(
                        query = "",
                        onQueryChange = {},
                        placeholder = "Search nodes",
                        clearDescription = "Clear",
                        expandedContent = { Text("Result item") },
                    )
                }
            }
        }

        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess
        }
        onNodeWithText("Result item").assertIsDisplayed()

        // While the enclosing NavDisplay entry is mid-transition, the Dialog/Popup overlay must not be mounted.
        runOnIdle { settled = false }
        waitForIdle()
        onNodeWithTag(expandedTag).assertDoesNotExist()
        onNodeWithText("Result item").assertDoesNotExist()

        // Once settled again (e.g. after rotation/restoration), the saveable SearchBarState keeps it expanded.
        runOnIdle { settled = true }
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess
        }
        onNodeWithText("Result item").assertIsDisplayed()
    }

    @Test
    fun navDisplayHidesExpandedOverlayMidTransitionUsingDefaultState() = runComposeUiTest {
        lateinit var backStack: NavBackStack<NavKey>
        val expandedTag = SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX

        setContent {
            backStack = rememberNavBackStack(MeshtasticNavSavedStateConfig, NodesRoute.Nodes)
            AppTheme {
                MeshtasticNavDisplay(
                    backStack = backStack,
                    entryProvider = entryProvider<NavKey> { defaultSearchNavGraph() },
                )
            }
        }

        // Expand using MeshtasticSearchBar's default saveable state without passing a custom SearchBarState.
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess
        }
        onNodeWithText("Overlay item").assertIsDisplayed()

        // Mid-exit transition: NavDisplay starts SeekableTransitionState.animateTo in a LaunchedEffect, so two frames
        // put Nodes in PostExit where the overlay unmounts.
        mainClock.autoAdvance = false
        runOnUiThread { backStack.add(NodesRoute.NodeDetail(destNum = 1)) }
        repeat(2) { mainClock.advanceTimeByFrame() }
        onNodeWithTag(expandedTag).assertDoesNotExist()
        onNodeWithText("Overlay item").assertDoesNotExist()

        mainClock.advanceTimeBy(1_000)
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Detail").assertIsDisplayed()

        // Mid-enter transition on back (same PreEnter transition state as predictive back): Nodes is composed, while
        // the overlay stays unmounted until the transition settles so it cannot steal window focus.
        mainClock.autoAdvance = false
        runOnUiThread { backStack.removeLastOrNull() }
        repeat(2) { mainClock.advanceTimeByFrame() }
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).assertExists()
        onNodeWithTag(expandedTag).assertDoesNotExist()
        onNodeWithText("Overlay item").assertDoesNotExist()

        mainClock.advanceTimeBy(1_000)
        mainClock.autoAdvance = true
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess
        }
    }

    @Test
    fun collapseImmediatelyDismissesExpandedOverlayWithoutAnimationFrames() = runComposeUiTest {
        lateinit var searchBarState: SearchBarState
        lateinit var scope: CoroutineScope
        val expandedTag = SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX

        setContent {
            scope = rememberCoroutineScope()
            searchBarState = rememberSearchBarState()
            AppTheme {
                MeshtasticSearchBar(
                    query = "satan",
                    onQueryChange = {},
                    placeholder = "Search nodes",
                    clearDescription = "Clear",
                    searchBarState = searchBarState,
                    expandedContent = {
                        Button(onClick = { searchBarState.collapseImmediately(scope) }) { Text("Pick node") }
                    },
                )
            }
        }

        runOnIdle { scope.launch { searchBarState.animateToExpanded() } }
        waitUntil(timeoutMillis = 5_000) { searchBarState.currentValue == SearchBarValue.Expanded }
        onNodeWithTag(expandedTag).assertIsDisplayed()
        onNodeWithText("Pick node").assertIsDisplayed()

        // Pause the clock before clicking: UNDISPATCHED snapTo(0f) must collapse synchronously with zero animation.
        mainClock.autoAdvance = false
        onNodeWithText("Pick node").performClick()
        assertEquals(SearchBarValue.Collapsed, searchBarState.currentValue)

        mainClock.advanceTimeByFrame()
        onNodeWithTag(expandedTag).assertDoesNotExist()
        onNodeWithText("Pick node").assertDoesNotExist()
    }

    @Test
    fun collapseBeforeNavigatingKeepsOverlayClosedAfterBack() = runComposeUiTest {
        lateinit var backStack: NavBackStack<NavKey>
        lateinit var capturedSearchBarState: SearchBarState
        lateinit var scope: CoroutineScope
        var latestQuery = ""
        val expandedTag = SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX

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
                            onPickResult = { searchBarState ->
                                searchBarState.collapseImmediately(scope)
                                backStack.add(NodesRoute.NodeDetail(destNum = 1))
                            },
                        )
                    },
                )
            }
        }

        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).performTextInput("satan")
        waitUntil(timeoutMillis = 5_000) { latestQuery == "satan" }
        waitUntil(timeoutMillis = 5_000) { capturedSearchBarState.currentValue == SearchBarValue.Expanded }
        onNodeWithText("Pick node").assertIsDisplayed()

        // Pause clock to verify collapse runs before disposal even without animation frames.
        mainClock.autoAdvance = false
        onNodeWithText("Pick node").performClick()
        assertEquals(SearchBarValue.Collapsed, capturedSearchBarState.currentValue)

        mainClock.advanceTimeBy(1_000)
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithText("Detail").assertIsDisplayed()

        runOnIdle { backStack.removeLastOrNull() }
        waitForIdle()

        assertEquals(SearchBarValue.Collapsed, capturedSearchBarState.currentValue)
        onNodeWithTag(expandedTag).assertDoesNotExist()
        onNodeWithText("Pick node").assertDoesNotExist()
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).assertIsDisplayed()
        onNodeWithTag(SEARCH_BAR_INPUT_FIELD_TAG).assertTextContains("satan")
    }

    private fun EntryProviderScope<NavKey>.defaultSearchNavGraph() {
        entry<NodesRoute.Nodes> {
            MeshtasticSearchBar(
                query = "",
                onQueryChange = {},
                placeholder = "Search nodes",
                clearDescription = "Clear",
                expandedContent = { Text("Overlay item") },
            )
        }
        entry<NodesRoute.NodeDetail> { Text("Detail") }
    }

    private fun EntryProviderScope<NavKey>.searchNavGraph(
        onSearchBarState: (SearchBarState) -> Unit,
        onQueryChanged: (String) -> Unit,
        onPickResult: (SearchBarState) -> Unit,
    ) {
        entry<NodesRoute.Nodes> { SearchListScreen(onSearchBarState, onQueryChanged, onPickResult) }
        entry<NodesRoute.NodeDetail> { Text("Detail") }
    }

    @Composable
    private fun SearchListScreen(
        onSearchBarState: (SearchBarState) -> Unit,
        onQueryChanged: (String) -> Unit,
        onPickResult: (SearchBarState) -> Unit,
    ) {
        var query by rememberSaveable { mutableStateOf("") }
        val searchBarState = rememberSearchBarState()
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
            expandedContent = { Button(onClick = { onPickResult(searchBarState) }) { Text("Pick node") } },
        )
    }
}
