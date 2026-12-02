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

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.node_filter_only_direct
import org.meshtastic.core.resources.node_filter_only_online
import org.meshtastic.core.resources.node_sort_button
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test

/** The menu rows draw handler-less RadioButtons and Checkboxes, so each row has to carry its own role and state. */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class NodeSortMenuSemanticsTest {

    private val toggles =
        NodeFilterToggles(
            includeUnknown = false,
            onToggleIncludeUnknown = {},
            excludeInfrastructure = false,
            onToggleExcludeInfrastructure = {},
            onlyOnline = true,
            onToggleOnlyOnline = {},
            onlyDirect = false,
            onToggleOnlyDirect = {},
            showIgnored = false,
            onToggleShowIgnored = {},
            ignoredNodeCount = 0,
            excludeUnheard = false,
            onToggleExcludeUnheard = {},
            excludeMqtt = false,
            onToggleExcludeMqtt = {},
            onlySigned = false,
            onToggleOnlySigned = {},
            onlyEncrypted = false,
            onToggleOnlyEncrypted = {},
        )

    private fun ComposeUiTest.openMenu(sort: NodeSortOption) {
        setContent {
            AppTheme {
                NodeFilterSearchBar(
                    filterText = "",
                    onTextChange = {},
                    currentSortOption = sort,
                    onSortSelect = {},
                    toggles = toggles,
                )
            }
        }
        onNodeWithContentDescription(getString(Res.string.node_sort_button)).performClick()
    }

    @Test
    fun `sort options are radio options with only the current sort selected`() = runComposeUiTest {
        openMenu(sort = NodeSortOption.ALPHABETICAL)

        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        onNodeWithText(getString(NodeSortOption.ALPHABETICAL.stringRes)).assert(radio).assertIsSelected()
        onNodeWithText(getString(NodeSortOption.LAST_HEARD.stringRes)).assert(radio).assertIsNotSelected()
    }

    @Test
    fun `filter options are checkboxes that report whether each filter is on`() = runComposeUiTest {
        openMenu(sort = NodeSortOption.LAST_HEARD)

        val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        onNodeWithText(getString(Res.string.node_filter_only_online)).assert(checkbox).assertIsOn()
        onNodeWithText(getString(Res.string.node_filter_only_direct)).assert(checkbox).assertIsOff()
    }
}
