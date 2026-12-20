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
import org.meshtastic.app.ai.appfunctions.AppFunctionStateSync
import org.meshtastic.app.ai.appfunctions.MeshtasticAppFunctions
import org.meshtastic.app.xr.CinemaBoardsHost
import org.meshtastic.app.xr.PalmStatusHost
import org.meshtastic.app.xr.RooftopHost
import org.meshtastic.app.xr.TableDownloadHost
import org.meshtastic.app.xr.TableWeatherHost
import org.meshtastic.app.xr.TerrainKeeperHost
import org.meshtastic.app.xr.TrafficHost
import org.meshtastic.feature.xr.PhotorealFeed

/** Bindings read by google-flavor Android services, which the graph does not construct. */
@ContributesTo(AppScope::class)
interface AndroidAppGoogleAccessors {
    val meshtasticAppFunctions: MeshtasticAppFunctions
    val appFunctionStateSync: AppFunctionStateSync
    val terrainKeeperHost: TerrainKeeperHost
    val trafficHost: TrafficHost
    val tableDownloadHost: TableDownloadHost
    val cinemaBoardsHost: CinemaBoardsHost
    val tableWeatherHost: TableWeatherHost
    val palmStatusHost: PalmStatusHost
    val rooftopHost: RooftopHost
    val photorealFeed: PhotorealFeed
}
