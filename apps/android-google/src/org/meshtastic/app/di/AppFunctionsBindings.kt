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

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.app.ai.appfunctions.AppFunctionManagerClient
import org.meshtastic.app.ai.appfunctions.AppFunctionStateSync
import org.meshtastic.app.ai.appfunctions.MeshtasticAppFunctions
import org.meshtastic.app.ai.appfunctions.PlatformAppFunctionManagerClient
import org.meshtastic.core.common.di.GOOGLE_SERVICES_AVAILABLE
import org.meshtastic.core.data.ai.AiFunctionProvider
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.AppFunctionsPrefs

/** Provides AppFunctions integration for the Google flavor. */
@ContributesTo(AppScope::class)
@BindingContainer
object AppFunctionsBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun meshtasticAppFunctions(provider: AiFunctionProvider): MeshtasticAppFunctions = MeshtasticAppFunctions(provider)

    @Provides
    @SingleIn(AppScope::class)
    fun appFunctionManagerClient(context: Context): AppFunctionManagerClient = PlatformAppFunctionManagerClient(context)

    // Constructed lazily on first access: GoogleMeshUtilApplication starts it explicitly at app startup, since
    // construction spawns the sync coroutine.
    @Provides
    @SingleIn(AppScope::class)
    fun appFunctionStateSync(
        manager: AppFunctionManagerClient,
        prefs: AppFunctionsPrefs,
        dispatchers: CoroutineDispatchers,
    ): AppFunctionStateSync = AppFunctionStateSync(manager, prefs, dispatchers)

    @Provides
    @Named(GOOGLE_SERVICES_AVAILABLE)
    // Flavor-dispatched: the fdroid flavor returns a different value.
    @Suppress("FunctionOnlyReturningConstant")
    fun googleServicesAvailable(): Boolean = true
}
