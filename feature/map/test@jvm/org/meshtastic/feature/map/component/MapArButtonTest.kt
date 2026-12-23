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

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MapArButtonTest {

    @Test
    fun withBothViewsEachMenuItemOpensItsOwnView() = runComposeUiTest {
        val opened = mutableListOf<String>()
        setContent { MapArButton(onOpenMeshHud = { opened += "hud" }, onOpenTerrainTable = { opened += "table" }) }

        onNodeWithContentDescription("AR views").performClick()
        runOnIdle { assertEquals(emptyList(), opened) }
        onNodeWithText("Look around").performClick()
        onNodeWithContentDescription("AR views").performClick()
        onNodeWithText("View on a table").performClick()

        runOnIdle { assertEquals(listOf("hud", "table"), opened) }
    }

    @Test
    fun withOnlyTheMeshViewTheButtonOpensItDirectly() = runComposeUiTest {
        var opened = 0
        setContent { MapArButton(onOpenMeshHud = { opened++ }, onOpenTerrainTable = null) }

        onNodeWithContentDescription("Look around").performClick()

        runOnIdle { assertEquals(1, opened) }
    }

    @Test
    fun withNoViewThereIsNoButton() = runComposeUiTest {
        setContent { MapArButton(onOpenMeshHud = null, onOpenTerrainTable = null) }

        onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
