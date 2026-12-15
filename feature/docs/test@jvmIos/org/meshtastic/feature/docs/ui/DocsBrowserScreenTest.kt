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
package org.meshtastic.feature.docs.ui

import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.navigate_back
import org.meshtastic.feature.docs.model.DocPage
import org.meshtastic.feature.docs.model.DocSection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class)
class DocsBrowserScreenTest {
    /** `runComposeUiTest` ends a test at 60s by default; a cold first run on a loaded CI runner needs more. */
    private val testConfig = ComposeUiTestConfig(testTimeout = 110.seconds)

    private fun samplePage(id: String = "connections", title: String = "Connections") = DocPage(
        id = id,
        title = title,
        section = DocSection.UserGuide,
        navOrder = 1,
        resourcePath = "user/$id.md",
        keywords = listOf("connect"),
        charCount = 1000,
    )

    @Test
    fun loadingState_showsSpinner() = runComposeUiTest(testConfig) {
        setContent {
            DocsBrowserScreen(
                pages = emptyList(),
                isLoading = true,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = {},
            )
        }
        onNodeWithText("Loading documentation…").assertIsDisplayed()
    }

    @Test
    fun emptyPages_noSearchQuery_showsNoDocsMessage() = runComposeUiTest(testConfig) {
        setContent {
            DocsBrowserScreen(
                pages = emptyList(),
                isLoading = false,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = {},
            )
        }
        onNodeWithText("No documentation available").assertIsDisplayed()
    }

    @Test
    fun emptyPages_withSearchQuery_showsNoResultsMessage() = runComposeUiTest(testConfig) {
        setContent {
            DocsBrowserScreen(
                pages = emptyList(),
                isLoading = false,
                searchQuery = "xyzzy",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = {},
            )
        }
        onNodeWithText("No results found").assertIsDisplayed()
    }

    @Test
    fun pagesLoaded_showsTitles() = runComposeUiTest(testConfig) {
        setContent {
            DocsBrowserScreen(
                pages = listOf(samplePage(), samplePage(id = "mqtt", title = "MQTT")),
                isLoading = false,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = {},
            )
        }
        onNodeWithText("Connections").assertIsDisplayed()
        onNodeWithText("MQTT").assertIsDisplayed()
    }

    @Test
    fun pageItemClick_callsOnSelectPage() = runComposeUiTest(testConfig) {
        var selectedId: String? = null
        setContent {
            DocsBrowserScreen(
                pages = listOf(samplePage()),
                isLoading = false,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = { selectedId = it },
                onBack = {},
            )
        }
        onNodeWithContentDescription("Open Connections").performClick()
        runOnIdle { assertEquals("connections", selectedId) }
    }

    @Test
    fun backButton_callsOnBack() = runComposeUiTest(testConfig) {
        var backCalled = false
        setContent {
            DocsBrowserScreen(
                pages = listOf(samplePage()),
                isLoading = false,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = { backCalled = true },
            )
        }
        onNodeWithContentDescription(getString(Res.string.navigate_back)).performClick()
        runOnIdle { assertTrue(backCalled) }
    }

    @Test
    fun userGuideSection_showsSectionHeader() = runComposeUiTest(testConfig) {
        setContent {
            DocsBrowserScreen(
                pages = listOf(samplePage()),
                isLoading = false,
                searchQuery = "",
                onSearchQueryChange = {},
                onSelectPage = {},
                onBack = {},
            )
        }
        onNodeWithText("User Guide").assertIsDisplayed()
    }

    @Test
    fun choosingASearchResultClosesTheOverlayAndOpensThePage() = runComposeUiTest(testConfig) {
        var selected: String? = null
        setContent {
            DocsBrowserScreen(
                pages = listOf(samplePage()),
                isLoading = false,
                searchQuery = "Connections",
                onSearchQueryChange = {},
                onSelectPage = { selected = it },
                onBack = {},
            )
        }
        onNodeWithTag(DOCS_SEARCH_BAR_INPUT_FIELD_TAG).performClick()
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag(DOCS_SEARCH_BAR_EXPANDED_INPUT_FIELD_TAG).fetchSemanticsNodes().isNotEmpty()
        }

        // The screen's own list renders the page too; the overlay's copy is the last one, as its window is added
        // last.
        onAllNodes(hasText("Connections") and hasClickAction() and !hasSetTextAction()).onLast().performClick()
        waitForIdle()

        assertEquals("connections", selected)
        onNodeWithTag(DOCS_SEARCH_BAR_EXPANDED_INPUT_FIELD_TAG).assertDoesNotExist()
    }
}
