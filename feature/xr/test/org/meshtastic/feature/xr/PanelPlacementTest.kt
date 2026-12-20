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
package org.meshtastic.feature.xr

import org.meshtastic.core.navigation.PanelTarget
import kotlin.test.Test
import kotlin.test.assertEquals

/** Item 16: Full Space docks every screen; Home Space gives chat the bubble's window and the rest the app's. */
class PanelPlacementTest {

    @Test
    fun `full space docks chat as well as the map`() {
        assertEquals(PanelPlacement.DOCKED_PANEL, placementFor(PanelTarget.Chat("abc"), fullSpace = true))
        assertEquals(PanelPlacement.DOCKED_PANEL, placementFor(PanelTarget.Map, fullSpace = true))
    }

    @Test
    fun `home space opens chat in the bubble and other screens in the window activity`() {
        assertEquals(PanelPlacement.BUBBLE_WINDOW, placementFor(PanelTarget.Chat("abc"), fullSpace = false))
        assertEquals(PanelPlacement.APP_WINDOW, placementFor(PanelTarget.Node(7), fullSpace = false))
        assertEquals(PanelPlacement.APP_WINDOW, placementFor(PanelTarget.Map, fullSpace = false))
    }
}
