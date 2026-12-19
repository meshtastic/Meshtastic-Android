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

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.xr_show_in_3d
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.core.ui.util.LocalShowNodeIn3d
import org.meshtastic.proto.Position
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Show in 3D" is offered only where a 3D map can open on a placed node, and opens it on that node. */
@OptIn(ExperimentalTestApi::class)
class PositionShowIn3dTest {

    private val placed =
        Node(
            num = NODE_NUM,
            position =
            Position.Builder()
                .also { wb ->
                    wb.latitude_i = 476_062_000
                    wb.longitude_i = -1_223_321_000
                }
                .build(),
        )

    private fun ComposeUiTest.showPosition(node: Node, showIn3d: ((Int) -> Unit)?) = setContent {
        AppTheme {
            CompositionLocalProvider(LocalShowNodeIn3d provides showIn3d) {
                Column { PositionInlineContent(node, ourNode = null, MeasurementSystem.METRIC, onAction = {}) }
            }
        }
    }

    @Test
    fun `show in 3D is absent where no 3D map is available`() = runComposeUiTest {
        showPosition(placed, showIn3d = null)

        onNodeWithText(getString(Res.string.xr_show_in_3d)).assertDoesNotExist()
    }

    @Test
    fun `show in 3D is absent for a node with no position`() = runComposeUiTest {
        showPosition(Node(num = NODE_NUM), showIn3d = {})

        onNodeWithText(getString(Res.string.xr_show_in_3d)).assertDoesNotExist()
    }

    @Test
    fun `show in 3D opens the map on this node`() = runComposeUiTest {
        val shown = mutableListOf<Int>()
        showPosition(placed, showIn3d = { shown += it })

        onNodeWithText(getString(Res.string.xr_show_in_3d)).performClick()

        assertEquals(listOf(NODE_NUM), shown)
    }

    private companion object {
        const val NODE_NUM = 0x4D2
    }
}
