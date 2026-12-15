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
package org.meshtastic.core.database.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.dao.DiscoveryDao
import org.meshtastic.core.database.dao.SwitchingDiscoveryDao

@ContributesTo(AppScope::class)
@BindingContainer
object CoreDatabaseBindings {
    /**
     * Long-lived consumers (the discovery repository, the scan engine) hold this DAO across device/DB switches, so hand
     * them the switch-aware delegate — never a DAO pinned to the injection-time `currentDb.value`, which would keep
     * reading a stale DB and crash once a cross-transport merge retires it. See [SwitchingDiscoveryDao].
     */
    @Provides
    fun provideDiscoveryDao(databaseProvider: DatabaseProvider): DiscoveryDao = SwitchingDiscoveryDao(databaseProvider)
}
