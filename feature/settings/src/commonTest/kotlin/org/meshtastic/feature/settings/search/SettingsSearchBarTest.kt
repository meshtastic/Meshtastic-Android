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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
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

    private lateinit var viewModel: SettingsSearchViewModel

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel = SettingsSearchViewModel(SettingsFieldFocus())
    }

    @AfterTest
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun choosingAResultClosesTheOverlayAndNavigates() = runComposeUiTest {
        val about = getString(Res.string.about)
        val expandedTag = SETTINGS_SEARCH_BAR_INPUT_FIELD_TAG + SEARCH_BAR_EXPANDED_TAG_SUFFIX
        var navigated: Route? = null
        setContent { AppTheme { SettingsSearchBar(viewModel = viewModel, onNavigate = { navigated = it }) } }

        val result = hasText(about) and hasClickAction() and !hasSetTextAction()
        onNodeWithTag(SETTINGS_SEARCH_BAR_INPUT_FIELD_TAG).performTextInput(about)
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithTag(expandedTag).fetchSemanticsNodes().isNotEmpty() &&
                onAllNodes(result).fetchSemanticsNodes().isNotEmpty()
        }

        onAllNodes(result).onFirst().performClick()
        waitForIdle()

        assertEquals(SettingsRoute.About, navigated)
        onNodeWithTag(expandedTag).assertDoesNotExist()
    }
}
