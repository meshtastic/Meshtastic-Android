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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.NodeSortOption
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.node_filter_exclude_infrastructure
import org.meshtastic.core.resources.node_filter_exclude_mqtt
import org.meshtastic.core.resources.node_filter_exclude_unheard
import org.meshtastic.core.resources.node_filter_ignored
import org.meshtastic.core.resources.node_filter_include_unknown
import org.meshtastic.core.resources.node_filter_only_direct
import org.meshtastic.core.resources.node_filter_only_encrypted
import org.meshtastic.core.resources.node_filter_only_online
import org.meshtastic.core.resources.node_filter_only_signed
import org.meshtastic.core.resources.node_filter_placeholder
import org.meshtastic.core.resources.node_filter_show_ignored
import org.meshtastic.core.resources.node_filter_title
import org.meshtastic.core.resources.node_sort_button
import org.meshtastic.core.resources.node_sort_title
import org.meshtastic.core.ui.component.MeshtasticSearchBar
import org.meshtastic.core.ui.component.SignedNodeIcon
import org.meshtastic.core.ui.component.rememberMeshtasticSearchBarState
import org.meshtastic.core.ui.icon.Lock
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Sort
import org.meshtastic.core.ui.theme.StatusColors.StatusGreen
import org.meshtastic.core.ui.theme.primaryText

/**
 * The node list's search field: a Material 3 [MeshtasticSearchBar] whose expanded surface shows the matching nodes,
 * with the sort and filter menu as its trailing action.
 *
 * The "showing ignored nodes" banner sits under the collapsed bar rather than inside it: it reports a filter that is
 * already applied to the list below, not a search result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeFilterSearchBar(
    filterText: String,
    onTextChange: (String) -> Unit,
    currentSortOption: NodeSortOption,
    onSortSelect: (NodeSortOption) -> Unit,
    toggles: NodeFilterToggles,
    modifier: Modifier = Modifier,
    searchBarState: SearchBarState = rememberMeshtasticSearchBarState(),
    searchResults: @Composable ColumnScope.() -> Unit = {},
) {
    Column(modifier = modifier) {
        MeshtasticSearchBar(
            query = filterText,
            onQueryChange = onTextChange,
            placeholder = stringResource(Res.string.node_filter_placeholder),
            searchBarState = searchBarState,
            inputFieldTag = NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG,
            trailingActions = {
                NodeSortButton(currentSortOption = currentSortOption, onSortSelect = onSortSelect, toggles = toggles)
            },
            expandedContent = searchResults,
        )
        if (toggles.showIgnored) {
            Box(
                modifier =
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceDim)
                    .clickable { toggles.onToggleShowIgnored() }
                    .padding(vertical = 16.dp, horizontal = 24.dp),
            ) {
                Text(
                    text = stringResource(Res.string.node_filter_ignored),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Tag for the collapsed node search field, so a test can target it rather than the expanded overlay's copy. */
const val NODE_FILTER_SEARCH_BAR_INPUT_FIELD_TAG = "NodeFilterSearchBarInputField"

data class NodeFilterToggles(
    val includeUnknown: Boolean,
    val onToggleIncludeUnknown: () -> Unit,
    val excludeInfrastructure: Boolean,
    val onToggleExcludeInfrastructure: () -> Unit,
    val onlyOnline: Boolean,
    val onToggleOnlyOnline: () -> Unit,
    val onlyDirect: Boolean,
    val onToggleOnlyDirect: () -> Unit,
    val showIgnored: Boolean,
    val onToggleShowIgnored: () -> Unit,
    val ignoredNodeCount: Int,
    val excludeUnheard: Boolean,
    val onToggleExcludeUnheard: () -> Unit,
    val excludeMqtt: Boolean,
    val onToggleExcludeMqtt: () -> Unit,
    val onlySigned: Boolean,
    val onToggleOnlySigned: () -> Unit,
    val onlyEncrypted: Boolean,
    val onToggleOnlyEncrypted: () -> Unit,
)

@Suppress("LongMethod")
@Composable
private fun NodeSortButton(
    currentSortOption: NodeSortOption,
    onSortSelect: (NodeSortOption) -> Unit,
    toggles: NodeFilterToggles,
    modifier: Modifier = Modifier,
) = Box(modifier) {
    var expanded by remember { mutableStateOf(false) }

    IconButton(onClick = { expanded = true }) {
        Icon(
            imageVector = MeshtasticIcons.Sort,
            contentDescription = stringResource(Res.string.node_sort_button),
            tint = MaterialTheme.colorScheme.onSurface,
        )
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = { expanded = false },
        modifier = Modifier.background(MaterialTheme.colorScheme.background),
    ) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
            DropdownMenuTitle(text = stringResource(Res.string.node_sort_title))

            NodeSortOption.entries.forEach { sort ->
                DropdownMenuRadio(
                    text = stringResource(sort.stringRes),
                    selected = sort == currentSortOption,
                    onClick = { onSortSelect(sort) },
                )
            }
        }

        DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
            DropdownMenuTitle(text = stringResource(Res.string.node_filter_title))

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_exclude_infrastructure),
                checked = toggles.excludeInfrastructure,
                onClick = toggles.onToggleExcludeInfrastructure,
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_include_unknown),
                checked = toggles.includeUnknown,
                onClick = toggles.onToggleIncludeUnknown,
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_only_online),
                checked = toggles.onlyOnline,
                onClick = toggles.onToggleOnlyOnline,
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_only_direct),
                checked = toggles.onlyDirect,
                onClick = toggles.onToggleOnlyDirect,
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_show_ignored),
                checked = toggles.showIgnored,
                onClick = toggles.onToggleShowIgnored,
                trailing =
                if (toggles.ignoredNodeCount > 0) {
                    {
                        Text(
                            text = " (${toggles.ignoredNodeCount})",
                            color = MaterialTheme.colorScheme.primaryText,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                } else {
                    null
                },
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_only_signed),
                checked = toggles.onlySigned,
                onClick = toggles.onToggleOnlySigned,
                trailing = { SignedNodeIcon(Modifier.size(20.dp)) },
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_only_encrypted),
                checked = toggles.onlyEncrypted,
                onClick = toggles.onToggleOnlyEncrypted,
                trailing = {
                    Icon(
                        imageVector = MeshtasticIcons.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.StatusGreen,
                        modifier = Modifier.size(20.dp),
                    )
                },
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_exclude_mqtt),
                checked = toggles.excludeMqtt,
                onClick = toggles.onToggleExcludeMqtt,
            )

            DropdownMenuCheck(
                text = stringResource(Res.string.node_filter_exclude_unheard),
                checked = toggles.excludeUnheard,
                onClick = toggles.onToggleExcludeUnheard,
            )
        }
    }
}

@Composable
private fun DropdownMenuTitle(text: String) {
    Text(
        text = text,
        modifier =
        Modifier.height(48.dp)
            .padding(MenuDefaults.DropdownMenuItemContentPadding)
            .wrapContentHeight(align = Alignment.CenterVertically),
        style = MaterialTheme.typography.bodyLargeEmphasized,
    )
}

@Composable
private fun DropdownMenuRadio(text: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        onClick = onClick,
        modifier =
        Modifier.semantics {
            role = Role.RadioButton
            this.selected = selected
        },
        leadingIcon = { RadioButton(selected = selected, onClick = null) },
        text = { Text(text = text) },
    )
}

@Composable
private fun DropdownMenuCheck(
    text: String,
    checked: Boolean,
    onClick: () -> Unit,
    trailing: @Composable (() -> Unit)? = null,
) {
    DropdownMenuItem(
        onClick = onClick,
        modifier =
        Modifier.semantics {
            role = Role.Checkbox
            toggleableState = ToggleableState(checked)
        },
        leadingIcon = { Checkbox(checked = checked, onCheckedChange = null) },
        trailingIcon = trailing,
        text = { Text(text = text) },
    )
}
