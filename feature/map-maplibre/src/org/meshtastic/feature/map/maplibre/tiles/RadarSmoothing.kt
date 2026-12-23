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
package org.meshtastic.feature.map.maplibre.tiles

import io.ktor.client.HttpClient
import org.maplibre.compose.network.MapResourceProvider
import kotlin.coroutines.CoroutineContext

/**
 * Draws NOAA's weather radar smooth where its 1 km cells would otherwise show as squares. Null where the platform has
 * no renderer for it.
 */
internal expect fun radarResourceProvider(client: HttpClient, renderContext: CoroutineContext): MapResourceProvider?
