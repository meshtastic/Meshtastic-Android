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

import coil3.ImageLoader
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import org.meshtastic.core.common.state.LaunchOptions
import org.meshtastic.core.database.DatabaseManager
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.repository.UsbRepository
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.ui.theme.EventFontResolver
import org.meshtastic.feature.discovery.DiscoveryScanEngine
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.widget.LocalStatsWidgetStateProvider

/** Bindings read by the Application and Activities, which the graph does not construct. */
@ContributesTo(AppScope::class)
interface AndroidAppMainAccessors {
    val imageLoader: ImageLoader
    val databaseManager: DatabaseManager
    val meshPrefs: MeshPrefs
    val platformAnalytics: PlatformAnalytics
    val serviceRepository: ServiceRepository
    val nodeRepository: NodeRepository
    val packetRepository: PacketRepository
    val discoveryScanEngine: DiscoveryScanEngine
    val localStatsWidgetStateProvider: LocalStatsWidgetStateProvider
    val usbRepository: UsbRepository
    val mapLayersManager: MapLayersManager
    val launchOptions: LaunchOptions
    val coroutineDispatchers: CoroutineDispatchers
    val eventFontResolver: EventFontResolver
}
