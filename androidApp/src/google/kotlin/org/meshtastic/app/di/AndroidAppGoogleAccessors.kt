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
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.ServiceRepository

/** Bindings read by google-flavor composables and Android services, which the graph does not construct. */
@ContributesTo(AppScope::class)
interface AndroidAppGoogleAccessors {
    val nodeRepository: NodeRepository
    val radioConfigRepository: RadioConfigRepository
    val localeUnitsProvider: LocaleUnitsProvider
    val coroutineDispatchers: CoroutineDispatchers
    val serviceRepository: ServiceRepository
    val meshtasticAppFunctions: MeshtasticAppFunctions
    val appFunctionStateSync: AppFunctionStateSync
}
