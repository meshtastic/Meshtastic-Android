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
package org.meshtastic.app.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import org.junit.runner.RunWith
import org.meshtastic.app.map.MapViewModel
import org.meshtastic.core.common.ContextServices
import org.meshtastic.core.ui.viewmodel.ConnectionsViewModel
import org.meshtastic.core.ui.viewmodel.UIViewModel
import org.meshtastic.feature.connections.ScannerViewModel
import org.meshtastic.feature.discovery.DiscoverySummaryViewModel
import org.meshtastic.feature.firmware.FirmwareUpdateViewModel
import org.meshtastic.feature.intro.IntroViewModel
import org.meshtastic.feature.map.SharedMapViewModel
import org.meshtastic.feature.map.node.NodeMapViewModel
import org.meshtastic.feature.map.survey.SignalSurveyViewModel
import org.meshtastic.feature.messaging.MessageViewModel
import org.meshtastic.feature.messaging.ui.contact.ContactsViewModel
import org.meshtastic.feature.node.compass.CompassViewModel
import org.meshtastic.feature.node.detail.NodeDetailViewModel
import org.meshtastic.feature.node.list.NodeListViewModel
import org.meshtastic.feature.node.metrics.MetricsViewModel
import org.meshtastic.feature.settings.SettingsViewModel
import org.meshtastic.feature.settings.channel.ChannelViewModel
import org.meshtastic.feature.settings.debugging.DebugViewModel
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Metro checks every binding at compile time; this proves the graph builds at runtime and that each feature module's
 * ViewModel contributions reached it, which a missing `@ContributesIntoMap` hides until the screen opens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AndroidAppGraphTest {

    private val graph: AndroidAppGraph by lazy {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // MeshUtilApplication.onCreate sets this before building the graph; some providers read it at construction.
        ContextServices.app = app
        createGraphFactory<AndroidAppGraph.Factory>().create(app)
    }

    @Test
    fun `plain view models are contributed from every feature module`() {
        assertContainsAll(
            expected =
            listOf(
                UIViewModel::class,
                ConnectionsViewModel::class,
                // Looked up as the base type; the Android subclass is bound under it.
                ScannerViewModel::class,
                IntroViewModel::class,
                SharedMapViewModel::class,
                SignalSurveyViewModel::class,
                SettingsViewModel::class,
                ChannelViewModel::class,
                DebugViewModel::class,
                FirmwareUpdateViewModel::class,
                CompassViewModel::class,
            ),
            actual = graph.viewModelProviders.keys,
        )
    }

    @Test
    fun `view models that take a SavedStateHandle are contributed as assisted factories`() {
        assertContainsAll(
            expected =
            listOf(
                MessageViewModel::class,
                ContactsViewModel::class,
                NodeListViewModel::class,
                NodeDetailViewModel::class,
                NodeMapViewModel::class,
                MapViewModel::class,
            ),
            actual = graph.assistedFactoryProviders.keys,
        )
    }

    @Test
    fun `view models that take call-site arguments are contributed as manual factories`() {
        assertContainsAll(
            expected =
            listOf(
                MetricsViewModel.Factory::class,
                RadioConfigViewModel.Factory::class,
                DiscoverySummaryViewModel.Factory::class,
            ),
            actual = graph.manualAssistedFactoryProviders.keys,
        )
    }

    @Test
    fun `every plain view model provider constructs its view model`() {
        graph.viewModelProviders.forEach { (type, provider) ->
            val viewModel = provider()
            assertTrue(type.isInstance(viewModel), "${type.simpleName} provider built ${viewModel::class.simpleName}")
        }
    }

    private fun assertContainsAll(expected: List<KClass<*>>, actual: Set<KClass<*>>) {
        val missing = expected.filterNot { it in actual }
        assertTrue(missing.isEmpty(), "Not contributed to the graph: ${missing.map { it.simpleName }}")
    }
}
