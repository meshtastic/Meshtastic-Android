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
package org.meshtastic.feature.map.maplibre.component

import androidx.compose.runtime.Composable
import org.maplibre.spatialk.geojson.BoundingBox

/** Offline downloads, as a section of the layers sheet. Offline packs are native-only, so web draws nothing. */
@Composable internal expect fun OfflineMapsSection(target: OfflineMapTarget, onShowRegion: (BoundingBox) -> Unit)

/** Whether this platform can store downloaded terrain. Web has no file system to keep it in. */
internal expect val offlineTerrainAvailable: Boolean

/** What the map must tell the offline sheet: which style to pack, and which region is on screen. */
internal class OfflineMapTarget(
    val styleUrl: String?,
    val bounds: () -> BoundingBox?,
    val zoom: () -> Double,
    /** Moves the map onto a downloaded region, so a pack in the list can actually be gone to. */
    val showRegion: (BoundingBox) -> Unit,
)
