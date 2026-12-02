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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import org.meshtastic.feature.docs.translation.DocTranslationService
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.map.tiles.CustomTileProviderRepository
import org.meshtastic.feature.messaging.translation.MessageTranslationService

/** Bindings read by fdroid-flavor map composables, which the graph does not construct. */
@ContributesTo(AppScope::class)
interface AndroidAppFdroidAccessors {
    val customTileProviderRepository: CustomTileProviderRepository
    val mapLayersManager: MapLayersManager
    val messageTranslationService: MessageTranslationService
    val docTranslationService: DocTranslationService
}
