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

import kotlinx.coroutines.launch
import org.meshtastic.app.di.AndroidAppGoogleAccessors
import org.meshtastic.app.xr.PhotorealKeyHost
import org.meshtastic.core.common.di.graphAccessor

/** Google flavor Application subclass that starts the App Functions enabled-state sync and the terrain keeper. */
class GoogleMeshUtilApplication : MeshUtilApplication() {

    override fun onCreate() {
        super.onCreate()
        if (!isSupportedDevice) return
        // Start the AppFunctions enabled-state sync. Resolved here once the graph exists, not at graph creation,
        // so graphs built outside a running app stay lazily constructible.
        // Off-main: construction forces the AppFunctionsPrefs subgraph and fires AppSearch binder calls.
        applicationScope.launch { graphAccessor<AndroidAppGoogleAccessors>().appFunctionStateSync }
        applicationScope.launch { graphAccessor<AndroidAppGoogleAccessors>().terrainKeeperHost.start() }
        graphAccessor<AndroidAppGoogleAccessors>().trafficHost.start()
        graphAccessor<AndroidAppGoogleAccessors>().tableDownloadHost.start()
        graphAccessor<AndroidAppGoogleAccessors>().cinemaBoardsHost.start()
        graphAccessor<AndroidAppGoogleAccessors>().tableWeatherHost.start()
        graphAccessor<AndroidAppGoogleAccessors>().palmStatusHost.start()
        applicationScope.launch { graphAccessor<AndroidAppGoogleAccessors>().rooftopHost.start() }
        PhotorealKeyHost.start(this, graphAccessor<AndroidAppGoogleAccessors>().photorealFeed)
    }
}
