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
package org.meshtastic.feature.settings.search

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.navigation.SettingsRoute
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.about
import org.meshtastic.core.resources.getString
import org.meshtastic.core.ui.component.SEARCH_BAR_EXPANDED_TAG_SUFFIX
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SettingsSearchBarTest {

    private val viewModelJobs = mutableListOf<Job>()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        viewModelJobs.forEach { it.cancel() }
        Dispatchers.resetMain()
    }

    @Test
    fun selectingExpandedSearchResultCollapsesOverlayAndNavigates() = runComposeUiTest {
        val viewModel = SettingsSearchViewModel(SettingsFieldFocus())
        viewModelJobs += viewModel.viewModelScope.coroutineContext.job
        val aboutLabel = getString(Res.string.about)
        val expandedTag = SETTINGS_SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX
        var navigatedRoute: Route? = null

        setContent {
            AppTheme {
                SettingsSearchBar(
                    viewModel = viewModel,
                    onNavigate = { navigatedRoute = it },
                )
            }
        }

        onNodeWithTag(SETTINGS_SEARCH_BAR_INPUT_FIELD_TAG).performTextInput(aboutLabel)
        waitUntil(timeoutMillis = 5_000) {
            runCatching { onNodeWithTag(expandedTag).assertIsDisplayed() }.isSuccess &&
                onAllNodesWithText(aboutLabel).fetchSemanticsNodes().isNotEmpty()
        }

        onAllNodesWithText(aboutLabel).onLast().performClick()
        waitForIdle()

        assertEquals(SettingsRoute.About, navigatedRoute)
        onNodeWithTag(expandedTag).assertDoesNotExist()
    }
}
