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
package org.meshtastic.app

import android.content.ComponentName
import android.content.pm.PackageManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class UnsupportedDeviceStartupTest {

    private class FakeComponentEnabler(entryPoints: List<ComponentName>) : ComponentEnabler {
        val states = entryPoints.associateWith { PackageManager.COMPONENT_ENABLED_STATE_DEFAULT }.toMutableMap()

        override fun enabledSetting(component: ComponentName) = states.getValue(component)

        override fun setEnabledSetting(component: ComponentName, state: Int) {
            states[component] = state
        }
    }

    private val entryPoints =
        listOf(
            ComponentName("org.meshtastic.app", "org.meshtastic.core.service.MeshService"),
            ComponentName("org.meshtastic.app", "org.meshtastic.core.service.BootCompleteReceiver"),
        )

    @Test
    fun `a device that cannot load SQLite creates no graph and stops every entry point`() {
        val components = FakeComponentEnabler(entryPoints)
        var graphsCreated = 0
        val published = mutableListOf<Int>()

        val graph =
            startGraph(
                sqliteLoads = {
                    bundledSqliteLoads(supportedAbis = { listOf("x86") }) { throw UnsatisfiedLinkError() }
                },
                disableEntryPoints = { disableAppEntryPoints(entryPoints, components) },
                createGraph = { graphsCreated++ },
                publish = { published += it },
            )

        assertNull(graph)
        assertEquals(0, graphsCreated)
        assertEquals(emptyList(), published)
        entryPoints.forEach {
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, components.states.getValue(it), it.className)
        }
    }

    @Test
    fun `a supported device creates the graph and disables nothing`() {
        val components = FakeComponentEnabler(entryPoints)
        val created = Any()
        val published = mutableListOf<Any>()

        val graph =
            startGraph(
                sqliteLoads = { bundledSqliteLoads {} },
                disableEntryPoints = { disableAppEntryPoints(entryPoints, components) },
                createGraph = { created },
                publish = { published += it },
            )

        assertSame(created, graph)
        assertEquals(listOf(created), published)
        entryPoints.forEach {
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, components.states.getValue(it), it.className)
        }
    }
}
