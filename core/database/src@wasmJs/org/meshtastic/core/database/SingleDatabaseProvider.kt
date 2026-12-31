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
package org.meshtastic.core.database

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * wasmJs [DatabaseProvider]: one persistent, OPFS-backed database for every device, with no per-device switching,
 * legacy-database migration or cross-transport merge. `DatabaseManager`, which does those on the other platforms, is
 * built on `DataStore<Preferences>`, which has no wasmJs variant.
 *
 * The database opens on first access, not when the graph constructs this singleton. A staged restore is applied on the
 * next page load, which starts a new provider lifetime, so no storage incarnation retires within one provider lifetime;
 * this provider deliberately does not implement [StorageRetirementSource].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SingleDatabaseProvider : DatabaseProvider {

    private val database: MeshtasticDatabase by lazy { getDatabaseBuilder(DatabaseConstants.DEFAULT_DB_NAME).build() }

    override val currentDb: StateFlow<MeshtasticDatabase> by lazy { MutableStateFlow(database) }

    override val currentDbRevision: StateFlow<Long> = MutableStateFlow(0L)

    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> = query(database)

    override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = block(database)

    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? = block(database)
}
