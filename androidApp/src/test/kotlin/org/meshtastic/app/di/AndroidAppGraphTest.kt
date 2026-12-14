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
import org.meshtastic.core.common.ContextServices
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

/** Needs a real Context: building a ViewModel reads `PackageManager` features through `AndroidBluetoothRepository`. */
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
    fun `every plain view model provider constructs its view model`() {
        graph.viewModelProviders.forEach { (type, provider) ->
            val viewModel = provider()
            assertTrue(type.isInstance(viewModel), "${type.simpleName} provider built ${viewModel::class.simpleName}")
        }
    }
}
