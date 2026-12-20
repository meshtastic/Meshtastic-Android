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
package org.meshtastic.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The docked panels XR item 15 asks for: one per screen, each with its own back stack, at most three. */
class DockedPanelsTest {

    private data class Key(val name: String) : NavKey

    private val routes =
        mapOf(
            "map" to listOf(Key("map")),
            "messages/abc" to listOf(Key("contacts"), Key("chat abc")),
            "nodes/7" to listOf(Key("nodes"), Key("node 7")),
            "nodes/8" to listOf(Key("nodes"), Key("node 8")),
        )

    private fun panels() = DockedPanels(maxPanels = 3, route = routes::get)

    @Test
    fun `opening a docked screen again moves its panel to the newest place instead of adding one`() {
        val panels = panels()
        panels.open(PanelTarget.Map)
        panels.open(PanelTarget.Node(7))
        panels.open(PanelTarget.Map)

        assertEquals(listOf(PanelTarget.Node(7), PanelTarget.Map), panels.panels.map { it.target })
    }

    @Test
    fun `a fourth panel closes the oldest`() {
        val panels = panels()
        listOf(PanelTarget.Map, PanelTarget.Chat("abc"), PanelTarget.Node(7), PanelTarget.Node(8)).forEach {
            panels.open(it)
        }

        assertEquals(
            listOf(PanelTarget.Chat("abc"), PanelTarget.Node(7), PanelTarget.Node(8)),
            panels.panels.map { it.target },
        )
    }

    @Test
    fun `a lifted cap keeps every panel open`() {
        val panels = panels()
        panels.maxPanels = Int.MAX_VALUE
        listOf(PanelTarget.Map, PanelTarget.Chat("abc"), PanelTarget.Node(7), PanelTarget.Node(8)).forEach {
            panels.open(it)
        }

        assertEquals(4, panels.panels.size)
    }

    @Test
    fun `back pops only its own panel and closes it from the first screen`() {
        val panels = panels()
        panels.open(PanelTarget.Chat("abc"))
        panels.open(PanelTarget.Node(7))
        val chat = panels.panels.first()

        panels.back(chat)
        assertEquals(listOf<NavKey>(Key("contacts")), chat.backStack.toList())
        assertEquals(listOf<NavKey>(Key("nodes"), Key("node 7")), panels.panels.last().backStack.toList())

        panels.back(chat)
        assertEquals(listOf(PanelTarget.Node(7)), panels.panels.map { it.target })
    }

    @Test
    fun `a screen with no route opens no panel`() {
        val panels = panels()

        assertFalse(panels.open(PanelTarget.Node(99)))
        assertTrue(panels.panels.isEmpty())
    }
}
