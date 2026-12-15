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
package org.meshtastic.desktop.di

import dev.zacsweers.metro.createGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.ui.viewmodel.ConnectionsViewModel
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.connections.ScannerViewModel
import org.meshtastic.feature.discovery.DiscoveryViewModel
import org.meshtastic.feature.docs.translation.NoOpDocTranslator
import org.meshtastic.feature.firmware.FirmwareUpdateViewModel
import org.meshtastic.feature.intro.IntroViewModel
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.node.NodeMapViewModel
import org.meshtastic.feature.messaging.MessageViewModel
import org.meshtastic.feature.messaging.QuickChatViewModel
import org.meshtastic.feature.messaging.translation.NoOpMessageTranslator
import org.meshtastic.feature.messaging.ui.contact.ContactsViewModel
import org.meshtastic.feature.node.detail.NodeDetailViewModel
import org.meshtastic.feature.node.list.NodeListViewModel
import org.meshtastic.feature.node.metrics.MetricsViewModel
import org.meshtastic.feature.settings.SettingsViewModel
import org.meshtastic.feature.settings.debugging.DebugViewModel
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.wifiprovision.WifiProvisionViewModel
import java.io.File
import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopAppGraphTest {

    private companion object {
        // One graph per test JVM: each graph opens its own DataStores, and a second store on the same file throws
        // from a background coroutine into whichever test is running then. This holds while only this class builds
        // the graph.
        // Main is set once and never reset: the graph's network refreshes outlive their test and resume onto Main from
        // an IO thread, and swapping Main's delegate between tests lets that resume dispatch on a test dispatcher.
        val graph by lazy {
            System.getenv("MESHTASTIC_DATA_DIR")?.let { File(it).deleteRecursively() }
            Dispatchers.setMain(UnconfinedTestDispatcher())
            createGraph<DesktopAppGraph>()
        }
    }

    @Test
    fun `the graph exposes every ViewModel the desktop shell resolves`() {
        val plain =
            setOf(
                UIViewModel::class,
                SharedMapViewModel::class,
                SettingsViewModel::class,
                DebugViewModel::class,
                IntroViewModel::class,
                ConnectionsViewModel::class,
                ScannerViewModel::class,
                DiscoveryViewModel::class,
                FirmwareUpdateViewModel::class,
                QuickChatViewModel::class,
                WifiProvisionViewModel::class,
            )
        val assisted =
            setOf(
                MessageViewModel::class,
                ContactsViewModel::class,
                NodeListViewModel::class,
                NodeDetailViewModel::class,
                NodeMapViewModel::class,
            )
        val manual = setOf(MetricsViewModel.Factory::class, RadioConfigViewModel.Factory::class)

        assertTrue(
            graph.viewModelProviders.keys.containsAll(plain),
            "missing: ${plain - graph.viewModelProviders.keys}",
        )
        assertTrue(
            graph.assistedFactoryProviders.keys.containsAll(assisted),
            "missing: ${assisted - graph.assistedFactoryProviders.keys}",
        )
        assertTrue(
            graph.manualAssistedFactoryProviders.keys.containsAll(manual),
            "missing: ${manual - graph.manualAssistedFactoryProviders.keys}",
        )
    }

    @Test
    fun `every plain ViewModel provider constructs its ViewModel`() {
        val failures =
            graph.viewModelProviders.mapNotNull { (type, provider) ->
                runCatching { provider() }.exceptionOrNull()?.let { "${type.simpleName}: $it" }
            }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun `desktop bindings win over shared defaults`() {
        val accessors = graph as DesktopAppAccessors
        assertIs<NoOpMessageTranslator>(accessors.messageTranslationService)
        assertIs<NoOpDocTranslator>(accessors.docTranslationService)
    }

    @Test
    fun `every accessor resolves`() {
        val failures =
            DesktopAppAccessors::class
                .java
                .methods
                .filter { it.parameterCount == 0 }
                .mapNotNull { getter ->
                    try {
                        checkNotNull(getter.invoke(graph)) { "null" }
                        null
                    } catch (e: InvocationTargetException) {
                        "${getter.name}: ${e.targetException}"
                    }
                }
        assertEquals(emptyList(), failures)
    }
}
