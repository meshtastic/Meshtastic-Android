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

import org.meshtastic.app.di.AndroidAppMainAccessors
import org.meshtastic.app.di.createGraphOnJvm
import kotlin.test.Test
import kotlin.test.assertSame

class CoilImageLoaderLifecycleTest {

    @Test
    fun `the application hands Coil the graph's one image loader`() {
        val application = object : MeshUtilApplication() {}
        val graph = createGraphOnJvm()
        application.graph = graph

        val configured = (graph as AndroidAppMainAccessors).imageLoader

        assertSame(configured, application.newImageLoader(application))
        assertSame(configured, application.newImageLoader(application))
    }
}
