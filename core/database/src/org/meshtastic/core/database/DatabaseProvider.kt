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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Provides multiplatform access to the current [MeshtasticDatabase] and a safe transactional helper. Platform
 * implementations manage the concrete lifecycle (Room on Android, etc.).
 *
 * **Write policy:** every one-shot DAO *write* (insert/upsert/update/delete/clear) must go through [withDb], never
 * `currentDb.value` directly. [withDb] registers the write with the cross-transport merge drain barrier (see
 * [DatabaseManager.associateDevice]) so a merge can't snapshot a database while the write is still in flight and lose
 * it when that database is retired. The callback is never replayed automatically after it starts: callers that need
 * retries must make that policy explicit at a higher layer where idempotency is known.
 *
 * One-shot DAO *reads* use [withReadDb]. They stay out of writer admission and the serialized containment lane; the
 * logical-retirement guarantee in [DatabaseManager] keeps a captured published pool alive for the process lifetime.
 * Long-lived DAO Flows use [observeCurrentDb] so each implementation must make its database-switch/recovery policy
 * explicit. [currentDb] remains the synchronous ownership source and the backing latch for existing Paging factories.
 */
interface DatabaseProvider {
    /** Reactive stream of the currently active database instance. */
    val currentDb: StateFlow<MeshtasticDatabase>

    /**
     * Monotonic revision incremented after every new [currentDb] value is published. A waiter that observes this signal
     * detects a publication even when a later publication replaces the value before it resumes. Providers whose active
     * database never changes keep the fixed default.
     */
    val currentDbRevision: StateFlow<Long>
        get() = fixedCurrentDbRevision

    /**
     * Re-latches [query] whenever the active database changes. Production also recovers a wedged Room pool. [name]
     * labels the query in Room's pool-timeout dump; a query lambda's own class name is synthetic on Android.
     */
    fun <T> observeCurrentDb(name: String? = null, query: (MeshtasticDatabase) -> Flow<T>): Flow<T>

    /**
     * Bounds the first emission of an additional per-visit query latch on [database] with the provider's stall
     * watchdog. Collect it inside an [observeCurrentDb] query: a timeout throws [DbFlowStalledException] into that
     * enclosing observation, which performs the provider's pool recovery and charges the collection's existing
     * consecutive-recovery budget without resetting it. It never opens a separate recovery scope or budget. Providers
     * without active-pool recovery run [query] directly.
     */
    fun <T> observeFirstEmissionOn(
        database: MeshtasticDatabase,
        name: String? = null,
        query: (MeshtasticDatabase) -> Flow<T>,
    ): Flow<T> = query(database)

    /**
     * Execute one bounded read against the synchronously published current database without writer admission. The read
     * is tracked through orderly shutdown and fails with [IllegalStateException] if admission starts after shutdown.
     */
    suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T

    /** Execute [block] against the current database, returning `null` if no database is available. */
    suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T?

    /**
     * Runs [block] on every stored database except the current one, one at a time, without selecting it or changing
     * when it was last used. One that fails is logged and skipped. A database waiting for a staged restore gets it
     * first, as on any first open. Does nothing where all radios share one database.
     *
     * @return whether [block] finished on every one of them
     */
    suspend fun withEachOtherDb(block: suspend (MeshtasticDatabase) -> Unit): Boolean = true
}

private val fixedCurrentDbRevision = MutableStateFlow(0L)

/**
 * Capability of a [DatabaseProvider] whose backing storage incarnations can be retired in-process: deleted, moved aside
 * as corrupt, or replaced by a staged restore. Providers that keep one storage for their whole lifetime do not
 * implement this contract.
 */
interface StorageRetirementSource {
    /** Monotonic revision incrementing whenever a tracked backing storage identity stops being live. */
    val storageRetirementRevision: StateFlow<Long>

    /** Whether [storageIdentity] still names a live backing storage incarnation. */
    fun isStorageIdentityLive(storageIdentity: String): Boolean
}
