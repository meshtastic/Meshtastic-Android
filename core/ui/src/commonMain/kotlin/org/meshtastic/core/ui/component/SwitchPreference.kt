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
@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.meshtastic.core.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.theme.AppTheme

@Composable
fun SwitchPreference(
    modifier: Modifier = Modifier,
    title: String,
    summary: String = "",
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    padding: PaddingValues? = null,
    containerColor: Color? = null,
    loading: Boolean = false,
) {
    val currentColors = ListItemDefaults.colors(containerColor = containerColor ?: Color.Unspecified)

    ListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        // Outermost, so it replaces the Checkbox role that the checked ListItem sets.
        modifier = modifier.semantics { role = Role.Switch }.then(padding?.let { Modifier.padding(it) } ?: Modifier),
        enabled = enabled,
        shapes = ListItemDefaults.shapes(shape = RectangleShape),
        colors = currentColors,
        trailingContent = {
            AnimatedContent(targetState = loading) { loading ->
                if (loading) {
                    CircularWavyProgressIndicator(modifier = Modifier.size(24.dp))
                } else {
                    Switch(enabled = enabled, checked = checked, onCheckedChange = null)
                }
            }
        },
        // A present slot counts as a second line for the item's minimum height, even when it draws nothing.
        supportingContent = summary.takeIf { it.isNotEmpty() }?.let { { Text(text = it) } },
        content = { Text(text = title) },
    )
}

@Preview(showBackground = true)
@Composable
fun SwitchPreferencePreview() {
    AppTheme { SwitchPreference(title = "Setting", checked = true, enabled = true, onCheckedChange = {}) }
}
