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
package org.meshtastic.core.testing.database

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.StorageRetirementSource
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import kotlin.concurrent.Volatile

/** A real [DatabaseProvider] that uses an in-memory database for testing. */
@OptIn(ExperimentalCoroutinesApi::class)
class FakeDatabaseProvider :
    DatabaseProvider,
    StorageRetirementSource {
    @Volatile private var db: MeshtasticDatabase = getInMemoryDatabaseBuilder().build()
    private val _currentDb = MutableStateFlow(db)
    override val currentDb: StateFlow<MeshtasticDatabase> = _currentDb
    private val _currentDbRevision = MutableStateFlow(0L)
    override val currentDbRevision: StateFlow<Long> = _currentDbRevision

    private val retirementLock = SynchronizedObject()
    private val liveStorageIdentities = mutableSetOf(db.storageIdentity)
    private val _storageRetirementRevision = MutableStateFlow(0L)
    override val storageRetirementRevision: StateFlow<Long> = _storageRetirementRevision

    /** Optional barrier/fault hook used to prove overlapping repository writes before they enter Room. */
    var beforeWithDb: suspend () -> Unit = {}

    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
        currentDb.flatMapLatest(query)

    override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = block(db)

    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
        beforeWithDb()
        return block(db)
    }

    private fun trackStorage(database: MeshtasticDatabase) {
        synchronized(retirementLock) { liveStorageIdentities += database.storageIdentity }
    }

    private fun publishCurrentDb(database: MeshtasticDatabase) {
        if (_currentDb.value !== database) {
            _currentDb.value = database
            _currentDbRevision.update { it + 1 }
        }
    }

    override fun isStorageIdentityLive(storageIdentity: String): Boolean =
        synchronized(retirementLock) { storageIdentity in liveStorageIdentities }

    /** Simulates [identity]'s backing storage incarnation being retired (deleted, replaced, or moved aside). */
    fun retireStorage(identity: String) {
        val retired = synchronized(retirementLock) { liveStorageIdentities.remove(identity) }
        if (retired) _storageRetirementRevision.update { it + 1 }
    }

    /** Points the provider at an open database without closing the previous one; tests own closing each database. */
    fun switchTo(database: MeshtasticDatabase) {
        trackStorage(database)
        db = database
        publishCurrentDb(database)
    }

    /**
     * Moves the active read target (withDb/withReadDb) to an open database without emitting [currentDb], so long-lived
     * collectors keep running their current pager generation on the previously notified database. Holds the in-flight
     * window of a switch open: the active database has moved, the pager restart has not.
     */
    fun switchReadTargetTo(database: MeshtasticDatabase) {
        trackStorage(database)
        db = database
    }

    /**
     * Simulates the active-DB switch that happens when the app selects a different device — the new DB has no rows, so
     * any cache that lived only in the previous DB is gone. Closes the prior DB to free its resources and retires its
     * storage identity once that close succeeds.
     */
    fun switchToNewDatabase() {
        val previous = db
        val next = getInMemoryDatabaseBuilder().build()
        trackStorage(next)
        db = next
        publishCurrentDb(next)
        previous.close()
        retireStorage(previous.storageIdentity)
    }

    fun close() {
        db.close()
    }
}
