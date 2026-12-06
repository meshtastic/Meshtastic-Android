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
package org.meshtastic.core.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.database.entity.asExternalModel
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.QuickChatAction
import org.meshtastic.core.repository.QuickChatActionRepository

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class QuickChatActionRepositoryImpl(
    private val dbManager: DatabaseProvider,
    private val dispatchers: CoroutineDispatchers,
) : QuickChatActionRepository {
    override fun getAllActions(): Flow<List<QuickChatAction>> = dbManager
        .observeCurrentDb("QuickChatActionRepository.getAllActions") { it.quickChatActionDao().getAll() }
        .map { actions -> actions.map { it.asExternalModel() } }
        .flowOn(dispatchers.io)

    // Writes go through withDb so they register with the cross-transport merge drain barrier (see DatabaseProvider).
    override suspend fun upsert(action: QuickChatAction) {
        withContext(dispatchers.io) { dbManager.withDb { it.quickChatActionDao().upsert(action.asEntity()) } }
    }

    override suspend fun deleteAll() {
        withContext(dispatchers.io) { dbManager.withDb { it.quickChatActionDao().deleteAll() } }
    }

    override suspend fun delete(action: QuickChatAction) {
        withContext(dispatchers.io) { dbManager.withDb { it.quickChatActionDao().delete(action.asEntity()) } }
    }

    override suspend fun setItemPosition(uuid: Long, newPos: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.quickChatActionDao().updateActionPosition(uuid, newPos) } }
    }
}
