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
package org.meshtastic.feature.map.component

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class BasemapMenuSemanticsTest {

    private val streets = BasemapChoice(id = "streets", label = "Streets")
    private val satellite = BasemapChoice(id = "satellite", label = "Satellite")

    @Test
    fun `basemap choices are radio options with only the current one selected`() = runComposeUiTest {
        setContent {
            BasemapMenu(
                expanded = true,
                onDismissRequest = {},
                groups = listOf(listOf(streets, satellite)),
                selectedId = satellite.id,
                onSelect = {},
            )
        }

        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        onNodeWithText(satellite.label).assert(radio).assertIsSelected()
        onNodeWithText(streets.label).assert(radio).assertIsNotSelected()
    }
}
