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
package org.meshtastic.core.data.datasource

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.EventFirmwareEditionEntity
import org.meshtastic.core.database.retryOnDbPoolFailure
import org.meshtastic.core.di.CoroutineDispatchers

@SingleIn(AppScope::class)
@Inject
class EventFirmwareEditionLocalDataSource(
    private val dbManager: DatabaseProvider,
    private val dispatchers: CoroutineDispatchers,
) {
    // Reads may use the direct accessor; writes go through withDb so they register with the cross-transport merge
    // drain barrier (see DatabaseProvider).
    private val dao
        get() = dbManager.currentDb.value.eventFirmwareEditionDao()

    suspend fun getByEdition(edition: String): EventFirmwareEditionEntity? =
        withContext(dispatchers.io) { dao.getByEdition(edition) }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeByEdition(edition: String): Flow<EventFirmwareEditionEntity?> = dbManager
        .observeCurrentDb("EventFirmwareEditionDataSource.observeByEdition") { db ->
            db.eventFirmwareEditionDao().observeByEdition(edition)
        }
        .retryOnDbPoolFailure("eventFirmwareEdition")

    suspend fun upsertAll(editions: List<EventFirmwareEditionEntity>) {
        withContext(dispatchers.io) { dbManager.withDb { it.eventFirmwareEditionDao().upsertAll(editions) } }
    }

    // No-op on empty: `NOT IN ()` is always true in SQLite, so forwarding an empty list would wipe the whole table.
    // Callers only prune against a non-empty upstream payload; an empty list means "keep everything".
    suspend fun deleteNotIn(keep: List<String>) {
        if (keep.isEmpty()) return
        withContext(dispatchers.io) { dbManager.withDb { it.eventFirmwareEditionDao().deleteNotIn(keep) } }
    }

    suspend fun count(): Int = withContext(dispatchers.io) { dao.count() }
}
