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

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.room3.executeSQL
import androidx.room3.immediateTransaction
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteException
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.IOException
import okio.Path
import org.meshtastic.core.common.util.Exceptions
import org.meshtastic.core.common.util.normalizeAddress
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.database.di.DatabaseDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlin.uuid.Uuid
import org.meshtastic.core.common.database.DatabaseManager as SharedDatabaseManager

internal const val MAX_CONSECUTIVE_FLOW_POOL_RECOVERIES = 3

/**
 * Sliding rate window shared by every automatic pool replacement, whichever failure triggered it.
 *
 * Rate-limiting rather than capping per manager lifetime is the point: the Room 3.0.1 permit leak behind #6608 recurs
 * "multiple times within minutes" in the field, so any lifetime budget is spent early and every later wedge becomes
 * permanent. A window still bounds how fast detached pools accumulate, because each recovery retains one Room instance
 * until orderly shutdown, but it always reopens.
 */
internal const val POOL_RECOVERY_WINDOW_MS = 10 * 60 * 1_000L

/** Bounds Flow-triggered replacements per [POOL_RECOVERY_WINDOW_MS]. */
internal const val MAX_FLOW_POOL_RECOVERIES_PER_WINDOW = MAX_CONSECUTIVE_FLOW_POOL_RECOVERIES * 2

/**
 * Deadline for the first emission of a re-latched DAO Flow. Comfortably above any legitimate cold-open, migration, or
 * backfill-contended first query, so a healthy database never trips it.
 */
internal const val FLOW_FIRST_EMISSION_TIMEOUT_MS = 45_000L

/**
 * Bounds wedge-triggered replacements (a `withDb` block that never returned) per [POOL_RECOVERY_WINDOW_MS]. Lower than
 * the Flow budget because each wedge recovery also strands the abandoned block's pool, and a wedge costs a caller a
 * full [DatabaseManager.withDbTimeoutMillis] to detect.
 */
internal const val MAX_WEDGE_POOL_RECOVERIES_PER_WINDOW = 3

/** Returns database names that form either side of an unfinished, crash-recoverable association route. */
internal fun pendingRouteDbNames(preferences: Preferences): Set<String> = preferences
    .asMap()
    .asSequence()
    .filter { (key, _) ->
        key.name.startsWith(DatabaseConstants.PENDING_SOURCE_DB_FOR_PREFIX) ||
            key.name.startsWith(DatabaseConstants.PENDING_DESTINATION_DB_FOR_PREFIX)
    }
    .mapNotNull { (_, value) -> value as? String }
    .toSet()

/** Manages per-device Room database instances for node data, with LRU eviction. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<DatabaseProvider>())
@ContributesBinding(AppScope::class, binding = binding<SharedDatabaseManager>())
@Suppress("TooManyFunctions", "LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
open class DatabaseManager(private val datastore: DatabaseDataStore, private val dispatchers: CoroutineDispatchers) :
    DatabaseProvider,
    StorageRetirementSource,
    SharedDatabaseManager {

    private val managerScope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val managerJobLock = SynchronizedObject()
    private val activeManagerJobs = mutableSetOf<Job>()
    private var managerJobDrain: CompletableDeferred<Unit>? = null
    private val mutex = Mutex()
    private val closeMutex = Mutex()

    private enum class LifecycleState {
        OPEN,
        CLOSING,
        CLOSED,
    }

    private enum class ReopenOrigin {
        WEDGED_OPERATION,
        FLOW_OBSERVER,
    }

    private sealed interface ReopenResult {
        data class Replaced(val database: MeshtasticDatabase) : ReopenResult

        /** Another connection holds the database file's write lock, so the pool is busy rather than wedged. */
        data object WriteLockHeld : ReopenResult

        data object NotReplaced : ReopenResult
    }

    @Volatile private var lifecycleState = LifecycleState.OPEN

    // Per-database bounded-access tracking and per-source write barrier for merges. `withDb` deliberately does NOT
    // take [mutex] (hot path), so a merge under [mutex] must still drain any in-flight writer that captured the source
    // DB before folding it away — otherwise a late-committing write is lost when the source is retired. This
    // dedicated lock (never held across a drain await, so it can't deadlock the merge) tracks live bounded reads and
    // `withDb` blocks per captured DB instance, plus the writer-admission gate. The gate is armed at the start of an
    // association attempt: while it is pending, [beginWrite] blocks new writers instead of letting them capture a
    // DB, so a new `withDb` can never write to `source` once it is being retired, nor land on `dest` before the merge
    // commits. The gate completes with `source` if the attempt aborts
    // (drain timeout, cancellation, or pre-commit merge failure) and with `dest` once the merge commits — source is
    // never restored after the merge commits. The lock is released before any suspend (drain await, gate await, Room
    // work, merge work, or DataStore work), so it can't deadlock any of them.
    private val writerTrackerMutex = Mutex()
    private val activeWriters = mutableMapOf<MeshtasticDatabase, Int>()
    private val activeReaders = mutableMapOf<MeshtasticDatabase, Int>()
    private val drainWaiters = mutableMapOf<MeshtasticDatabase, MutableList<CompletableDeferred<Unit>>>()

    /**
     * Per-pool containment lanes for one-shot [withDb] blocks, keyed by Room instance and guarded by
     * [writerTrackerMutex]. [beginWrite] hands the lane out in the same critical section that admits the writer, so a
     * block always runs on the lane of the pool it was admitted against.
     *
     * Each lane is a single-parallelism view, which narrows the Room/SQLite churn window without serializing blocks
     * across suspension — a suspended callback releases the lane, exactly as the previous process-wide lane behaved.
     * Keying by pool is what keeps a callback that blocks its lane thread from stalling every later write: a
     * replacement pool published by recovery has its own lane. Entries are dropped once a pool can no longer be
     * admitted (reopen detaches it, cached close removes it, [close] clears the map).
     */
    private val poolLanes = mutableMapOf<MeshtasticDatabase, CoroutineDispatcher>()

    /**
     * Pools proven wedged that recovery has refused to replace, mapped to when they were quarantined. Guarded by
     * [writerTrackerMutex].
     *
     * While the replacement budget is spent, a wedged pool stays published, so without this every later write would be
     * admitted against it, wait the full deadline, and abandon another block that can never finish — an unbounded pile
     * of parked coroutines and writer registrations under steady ingest. Admission fails fast instead.
     *
     * The quarantine is not terminal: it expires after [POOL_RECOVERY_WINDOW_MS], which is exactly when the wedge
     * budget has room again. That expiry is what makes windowing the budget observable at all — recovery is refused
     * until a write is admitted, and writes are refused until recovery happens, so without expiry the two block each
     * other and the pool stays write-dead for the process.
     *
     * Expiry re-admits against the *still-wedged* pool: recovery was refused, so nothing replaced it. The next write
     * therefore pays one [withDbTimeoutMillis] deadline, and its abandonment is what drives the replacement. That
     * sacrificial write is the guaranteed floor; when DAO Flows are collecting, a stall recovery usually replaces the
     * pool sooner and clears the quarantine through the reopen path.
     *
     * Entries are also pruned wherever [poolLanes] entries are: a pool that is replaced or closed is not admissible.
     */
    private val unrecoverablePools = mutableMapOf<MeshtasticDatabase, Long>()

    /**
     * Builds the containment lane for one pool. Tests override this because `limitedParallelism` on a test dispatcher
     * would replace virtual-time scheduling with a real worker view.
     */
    protected open fun createPoolLane(): CoroutineDispatcher = dispatchers.io.limitedParallelism(1)

    private val deferredEvictions = mutableSetOf<MeshtasticDatabase>()
    private var shutdownWriterDrain: CompletableDeferred<Unit>? = null

    // Admitted manager-operation tokens. Serialized associateDevice/switch/recovery/eviction/cleanup work and
    // bounded [withReadDb] callbacks register here before touching a manager-owned pool. Guarded by
    // [writerTrackerMutex]. [close] arms [managerOperationDrain] and bound-waits for this set to empty BEFORE acquiring
    // [mutex] for its ownership snapshot, so no admitted operation can resume against a closed pool. New operations are
    // rejected at admission once lifecycleState != OPEN.
    private val activeManagerOperations = mutableSetOf<Any>()
    private var managerOperationDrain: CompletableDeferred<Unit>? = null

    // Armed at the start of an association attempt; null otherwise. A non-null gate blocks [beginWrite] until the
    // attempt resolves. It completes with the canonical DB (source on abort, dest on commit) so blocked writers resume
    // against the right instance. Never read or written outside [writerTrackerMutex].
    private var writerGate: CompletableDeferred<MeshtasticDatabase>? = null

    private val cacheLimitKey = intPreferencesKey(DatabaseConstants.CACHE_LIMIT_KEY)
    private val legacyCleanedKey = booleanPreferencesKey(DatabaseConstants.LEGACY_DB_CLEANED_KEY)
    private val retiredDbNamesKey = stringSetPreferencesKey(DatabaseConstants.RETIRED_DB_NAMES_KEY)

    private fun lastUsedKey(dbName: String) = longPreferencesKey("db_last_used:$dbName")

    private fun addrDbKey(address: String?) =
        stringPreferencesKey("${DatabaseConstants.ADDR_DB_FOR_PREFIX}${normalizeAddress(address)}")

    private fun pendingSourceDbKey(address: String) =
        stringPreferencesKey("${DatabaseConstants.PENDING_SOURCE_DB_FOR_PREFIX}${normalizeAddress(address)}")

    private fun pendingDestinationDbKey(address: String) =
        stringPreferencesKey("${DatabaseConstants.PENDING_DESTINATION_DB_FOR_PREFIX}${normalizeAddress(address)}")

    private var backfillJob: Job? = null

    /** Launches and tracks manager-owned work so shutdown waits only for jobs that can still touch owned resources. */
    protected fun launchManagerWork(
        dispatcher: CoroutineDispatcher = dispatchers.default,
        block: suspend CoroutineScope.() -> Unit,
    ): Job {
        lateinit var job: Job
        job = managerScope.launch(dispatcher, start = CoroutineStart.LAZY, block = block)
        val accepted =
            synchronized(managerJobLock) {
                if (lifecycleState == LifecycleState.OPEN) {
                    activeManagerJobs.add(job)
                    // A LAZY coroutine can be cancelled after registration but before its body starts. Completion
                    // handlers run in both that case and the normal completion path, so every accepted job releases
                    // its shutdown-drain registration exactly once.
                    job.invokeOnCompletion {
                        synchronized(managerJobLock) {
                            if (activeManagerJobs.remove(job) && activeManagerJobs.isEmpty()) {
                                managerJobDrain?.complete(Unit)
                            }
                        }
                    }
                    true
                } else {
                    false
                }
            }
        if (accepted) job.start() else job.cancel()
        return job
    }

    @Volatile private var hasDelayedFirstDeviceBackfill = false

    override val cacheLimit: StateFlow<Int> =
        datastore.data
            .map { it[cacheLimitKey] ?: DatabaseConstants.DEFAULT_CACHE_LIMIT }
            .stateIn(managerScope, SharingStarted.Eagerly, DatabaseConstants.DEFAULT_CACHE_LIMIT)

    override fun getCurrentCacheLimit(): Int = cacheLimit.value

    override fun setCacheLimit(limit: Int) {
        val clamped = limit.coerceIn(DatabaseConstants.MIN_CACHE_LIMIT, DatabaseConstants.MAX_CACHE_LIMIT)
        launchManagerWork {
            datastore.edit { it[cacheLimitKey] = clamped }
            // Resolve the protected DB only once this deferred work owns the manager mutex. A switch may complete
            // between scheduling and execution, so capturing currentDbName here could evict the newly active pool.
            enforceCacheLimit()
        }
    }

    private val dbCache = mutableMapOf<String, MeshtasticDatabase>()

    /** Guards [reportedCorruptDbs] and [markedCorruptDbs]; file deletion at shutdown runs outside [mutex]. */
    private val corruptionLock = SynchronizedObject()

    /** Databases whose corrupt page this process already reported. Guarded by [corruptionLock]. */
    private val reportedCorruptDbs = mutableSetOf<String>()

    /** Databases whose corruption marker this process has written. Guarded by [corruptionLock]. */
    private val markedCorruptDbs = mutableSetOf<String>()

    /** Replaced pools that remain live for consumers of an earlier [currentDb] emission until orderly shutdown. */
    private val detachedDatabases = mutableListOf<NamedDatabase>()

    /**
     * Guarded by [mutex]; timestamps of successful replacements inside the sliding window, one deque per trigger.
     *
     * Per-origin rather than shared so the two failure modes cannot starve each other: a Flow-recovery storm must not
     * consume the budget that lets a wedged write path reopen, and vice versa.
     */
    private val recoveryTimestamps = ReopenOrigin.entries.associateWith { ArrayDeque<Long>() }

    /** Databases merged and logically retired but kept open — app-wide consumers may still hold references. */
    private val logicallyRetired = mutableSetOf<String>()

    /** Guarded by [mutex]; cleanup is safe only once, before this manager opens a device database. */
    private var attemptedStartupRetirementCleanup = false

    /** Guarded by [mutex]; keeps crash-route recovery from deleting a source after device DBs have been published. */
    private var hasOpenedDeviceDatabase = false

    private data class NamedDatabase(val dbName: String, val database: MeshtasticDatabase)

    private data class ShutdownDatabase(val database: MeshtasticDatabase, val dbNames: MutableSet<String>)

    private data class ShutdownSnapshot(val databases: List<ShutdownDatabase>, val retiredNames: List<String>)

    /**
     * Covers default-pool creation, current-flow publication, and shutdown ownership transfer as one state machine.
     * Unlike two independent Kotlin lazy delegates, this lock leaves no gap where shutdown can close a newly built
     * default pool before the flow that owns it becomes visible.
     */
    private val initializationLock = SynchronizedObject()

    /** Guarded by [initializationLock]. The pool may exist before it is inserted into [dbCache] or published. */
    private var initializedDefaultDb: MeshtasticDatabase? = null

    /** Guarded by [initializationLock]. Cleared only after shutdown has acquired its contained pool. */
    private var currentDbState: MutableStateFlow<MeshtasticDatabase>? = null

    /** Caller must hold [initializationLock]. */
    private fun getOrCreateDefaultDatabaseLocked(): MeshtasticDatabase {
        initializedDefaultDb?.let {
            return it
        }
        checkOpen()
        val database = newDatabase(DatabaseConstants.DEFAULT_DB_NAME)
        if (lifecycleState != LifecycleState.OPEN) {
            runCatching { closeDatabase(database) }
                .onFailure {
                    // Retain ownership so the shutdown snapshot can retry instead of losing an open pool.
                    initializedDefaultDb = database
                    Logger.w(it) { "Failed to close default database initialized during shutdown" }
                }
            checkOpen()
        }
        initializedDefaultDb = database
        return database
    }

    /** Builds the default pool once without touching [dbCache]; cache insertion remains manager-mutex-only. */
    private fun getOrCreateDefaultDatabase(): MeshtasticDatabase =
        synchronized(initializationLock) { getOrCreateDefaultDatabaseLocked() }

    /** Lazily builds and publishes the default pool as one [initializationLock]-guarded ownership transfer. */
    private fun getOrCreateCurrentDbState(): MutableStateFlow<MeshtasticDatabase> = synchronized(initializationLock) {
        currentDbState?.let {
            return@synchronized it
        }
        checkOpen()
        MutableStateFlow(getOrCreateDefaultDatabaseLocked()).also { currentDbState = it }
    }

    /**
     * The currently active database. The default DB is opened lazily on first access and every internal publication
     * ([switchActiveDatabase], association rollback/release, active-DB reopen recovery) writes [_currentDb] directly,
     * so [currentDb].value reflects the new instance on the same program step — no `stateIn`/`filterNotNull` derivation
     * that would delay visibility to a coroutine dispatch.
     *
     * Initialization is deferred until first use so the overridable [buildDatabase] runs only after subclass properties
     * are set. It is construction-safe and does not mutate [dbCache]; switch and association paths insert the default
     * instance while holding [mutex]. Default creation, flow publication, and shutdown acquisition share
     * [initializationLock], so shutdown cannot miss or prematurely close an in-progress publication. Room's `onOpen`
     * callback remains lazy until the first query.
     */
    private val _currentDb: MutableStateFlow<MeshtasticDatabase>
        get() = getOrCreateCurrentDbState()

    override val currentDb: StateFlow<MeshtasticDatabase>
        get() = _currentDb

    private val _currentDbRevision = MutableStateFlow(0L)
    override val currentDbRevision: StateFlow<Long> = _currentDbRevision

    /** Publishes [database] and advances the publication revision only when the active value actually changes. */
    private fun publishCurrentDb(database: MeshtasticDatabase) {
        if (_currentDb.value !== database) {
            _currentDb.value = database
            _currentDbRevision.update { it + 1 }
        }
    }

    /**
     * Re-latches long-lived DAO flows on database switches and recovers the active Room pool when a latch stalls
     * ([DbFlowStalledException]). A failed query is never replayed on the same pool; publishing the replacement causes
     * [flatMapLatest] to start a fresh DAO flow. Concurrent failing collectors converge on the same replacement.
     *
     * Each collector stops after [MAX_CONSECUTIVE_FLOW_POOL_RECOVERIES] replacements without a successful emission,
     * while the manager permits at most [MAX_FLOW_POOL_RECOVERIES_PER_WINDOW] successful Flow-triggered replacements
     * per sliding [POOL_RECOVERY_WINDOW_MS]. The rate limit bounds how fast wedge/recover/emission cycles can create
     * detached Room instances without ever becoming a permanent refusal; a collector that fails while the window is
     * full can retry after backoff (see `retryOnDbPoolFailure`) and recover once the window clears.
     *
     * A leaked pool permit does not surface as an exception: Room's pool logs the acquire timeout and retries forever
     * (see [requireFirstEmissionWithin]), so the DAO flow simply never emits. Every latch is therefore bounded by
     * [FLOW_FIRST_EMISSION_TIMEOUT_MS], and the resulting [DbFlowStalledException] is the only failure that triggers
     * recovery; every other failure propagates.
     */
    override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> = flow {
        val consecutivePoolRecoveries = atomic(0)
        val coroutineName = CoroutineName(name ?: callerOf(query))
        emitAll(
            currentDb.flatMapLatest { database ->
                flow {
                    emitAll(
                        query(database).requireFirstEmissionWithin(FLOW_FIRST_EMISSION_TIMEOUT_MS, coroutineName) {
                            consecutivePoolRecoveries.value = 0
                        },
                    )
                }
                    .catch { failure ->
                        if (failure is CancellationException) throw failure
                        val exception = failure as? Exception ?: throw failure
                        if (isDbCorruptException(exception)) {
                            markCorruptForNextOpen(database, failure)
                            throw failure
                        }
                        if (exception !is DbFlowStalledException) throw failure
                        if (
                            consecutivePoolRecoveries.value >= MAX_CONSECUTIVE_FLOW_POOL_RECOVERIES &&
                            shouldRethrowFlowFailure(database)
                        ) {
                            throw exception
                        }
                        consecutivePoolRecoveries.incrementAndGet()

                        val reopened =
                            try {
                                // Once a stall is classified, finish or reject the manager-level ownership transfer
                                // atomically even if this collector is cancelled. A cancellable reopen could otherwise
                                // build a replacement and abandon the cache/publication handoff halfway through.
                                withContext(NonCancellable) { reopenFlowDatabaseIfStillCurrent(database) }
                            } catch (@Suppress("TooGenericExceptionCaught") recoveryFailure: Exception) {
                                if (recoveryFailure is CancellationException) currentCoroutineContext().ensureActive()
                                exception.addSuppressed(recoveryFailure)
                                Logger.w(recoveryFailure) { "Failed to recover active DB after a stalled Flow" }
                                throw exception
                            }
                        if (reopened != null) {
                            Logger.w { "Reopened active DB after a stalled Room Flow" }
                        } else if (shouldRethrowFlowFailure(database)) {
                            throw exception
                        }
                    }
            },
        )
    }
        .catch { failure ->
            // Completing rather than waiting for a switch keeps one-shot readers from hanging; the latch already
            // reported it and marked the file to move aside on its next open (markCorruptForNextOpen).
            if (failure is CancellationException || !isDbCorruptException(failure)) throw failure
        }

    /**
     * Arms only the first-emission watchdog for a nested latch; the enclosing [observeCurrentDb] collector catches the
     * resulting [DbFlowStalledException] and owns pool recovery and the shared consecutive-recovery budget.
     */
    override fun <T> observeFirstEmissionOn(
        database: MeshtasticDatabase,
        name: String?,
        query: (MeshtasticDatabase) -> Flow<T>,
    ): Flow<T> = query(database).requireFirstEmissionWithin(
        FLOW_FIRST_EMISSION_TIMEOUT_MS,
        CoroutineName(name ?: callerOf(query)),
    ) {}

    /**
     * Fails the flow with [DbFlowStalledException] if the first value does not arrive within [timeoutMs].
     *
     * A Room DAO Flow always queries once on collection, so a first emission that never arrives means the query never
     * ran. Room 3.0.1 leaks a pool permit under cancellation churn and its pool is configured to *log* acquire timeouts
     * and retry forever, so a wedged pool produces neither a value nor an exception — every DB read hangs silently
     * (#6608). Only the first emission per latch is bounded; later emissions are event-driven and legitimately sparse.
     *
     * [onEmission] runs in the producing coroutine as each value leaves the upstream, before it crosses the channel. A
     * downstream `onEach` could not be used for recovery bookkeeping: the upstream's own failure travels by cancelling
     * this producer and can overtake the value it emitted a moment earlier. The upstream is collected under [name], in
     * that same coroutine, so Room's pool-timeout dump names the query holding a connection.
     */
    private fun <T> Flow<T>.requireFirstEmissionWithin(
        timeoutMs: Long,
        name: CoroutineName,
        onEmission: () -> Unit,
    ): Flow<T> = channelFlow {
        val firstEmission = CompletableDeferred<Unit>()
        // A failing child fails this channelFlow with its own exception, so the stall reaches the recovery
        // `catch`
        // above as DbFlowStalledException rather than as a cancellation.
        val watchdog = launch {
            if (withTimeoutOrNull(timeoutMs) { firstEmission.await() } == null) {
                throw DbFlowStalledException(
                    "Database Flow ${name.name} produced no first emission within ${timeoutMs}ms; the Room " +
                        "connection pool is not serving queries",
                )
            }
        }
        withContext(name) {
            collect { value ->
                onEmission()
                firstEmission.complete(Unit)
                send(value)
            }
        }
        watchdog.cancel()
    }
        // channelFlow buffers 64 by default; DAO snapshots are large, so keep the upstream's rendezvous
        // backpressure.
        .buffer(Channel.RENDEZVOUS)

    /** Checks flow ownership without lazily rebuilding [currentDb] while shutdown is clearing its publication. */
    private fun shouldRethrowFlowFailure(database: MeshtasticDatabase): Boolean {
        val isStillCurrent = synchronized(initializationLock) { currentDbState?.value === database }
        return isStillCurrent || lifecycleState != LifecycleState.OPEN
    }

    private val _currentAddress = MutableStateFlow<String?>(null)
    val currentAddress: StateFlow<String?> = _currentAddress

    private val _readyAddress = MutableStateFlow<String?>(null)
    override val readyAddress: StateFlow<String?> = _readyAddress

    /**
     * Ready-address ownership, guarded by [writerTrackerMutex]. Every switch registers its generation under the switch
     * mutex, so generation order is the order switches execute in and the last-executed switch owns readiness: while a
     * registered switch has not retired, the published address stays null, and a retired generation never names a
     * database other than the active one. A caller cancelled while waiting for the switch mutex never registers, which
     * withdraws it without erasing the last completed result; one failing after registration clears readiness to null.
     * Close supersedes all completion because the published value requires an OPEN lifecycle.
     */
    private var nextSwitchGeneration = 0L
    private val pendingSwitchGenerations = mutableSetOf<Long>()
    private var latestReadyCompletion: Pair<Long, String?>? = null

    private fun beginReadySwitchLocked(): Long {
        val generation = ++nextSwitchGeneration
        pendingSwitchGenerations += generation
        publishReadyAddressLocked()
        return generation
    }

    private fun completeReadySwitchLocked(generation: Long, address: String?) {
        pendingSwitchGenerations -= generation
        if (generation > (latestReadyCompletion?.first ?: Long.MIN_VALUE)) {
            latestReadyCompletion = generation to address
        }
        publishReadyAddressLocked()
    }

    private fun failReadySwitchLocked(generation: Long, started: Boolean) {
        pendingSwitchGenerations -= generation
        if (started && generation > (latestReadyCompletion?.first ?: Long.MIN_VALUE)) {
            latestReadyCompletion = generation to null
        }
        publishReadyAddressLocked()
    }

    private fun publishReadyAddressLocked() {
        _readyAddress.value =
            if (lifecycleState == LifecycleState.OPEN && pendingSwitchGenerations.isEmpty()) {
                latestReadyCompletion?.second
            } else {
                null
            }
    }

    /**
     * Name of the currently active database. Tracked explicitly rather than recomputed from the address, because
     * cross-transport aliasing ([associateDevice]) decouples the two: a secondary transport's address maps to the DB
     * claimed by the first transport, which `buildDbName(address)` would never produce. Written under [mutex].
     */
    @Volatile private var currentDbName: String = DatabaseConstants.DEFAULT_DB_NAME

    /** Initialize the active database for [address]. */
    suspend fun init(address: String?) {
        switchActiveDatabase(address)
    }

    /**
     * Returns a cached database or builds one. Every caller must hold [mutex]. Only a switch passes [moveMarkedAside]:
     * pending-route repair and association read the destination's merge marker, which moving a marked file aside would
     * erase, so they open it as it is and its next fresh open moves it.
     */
    private fun getOrOpenDatabase(dbName: String, moveMarkedAside: Boolean = false): MeshtasticDatabase =
        dbCache.getOrPut(dbName) {
            if (dbName == DatabaseConstants.DEFAULT_DB_NAME) {
                getOrCreateDefaultDatabase()
            } else {
                if (moveMarkedAside) moveMarkedDatabaseAside(dbName)
                newDatabase(dbName)
            }
        }

    /**
     * Opens [dbName] for a switch, moving a corrupt device database aside instead of publishing it. Caller holds
     * [mutex].
     *
     * Room runs migrations on a pool's first connection, so a corrupt file otherwise fails the first query after every
     * launch and the app never gets past it. Only a pool built here is probed: nothing else holds it yet, so it can be
     * closed before its files move, and a live connection never reopens `-wal`/`-shm` by path under the new file. The
     * default database is published before any switch and is left alone.
     */
    private suspend fun openVerifiedDatabase(dbName: String): MeshtasticDatabase {
        val cached = dbCache[dbName]
        val isNewDevicePool = cached == null && dbName != DatabaseConstants.DEFAULT_DB_NAME
        var probeFinished = false
        val failure =
            try {
                val opened = cached ?: withContext(dispatchers.io) { getOrOpenDatabase(dbName, moveMarkedAside = true) }
                (if (isNewDevicePool) corruptionOnOpen(opened) else null).also { probeFinished = true }
            } finally {
                // A cancelled open or probe leaves an unprobed, unpublished pool cached: evict it so the next switch
                // probes again. Only a pool this call created, so a published one is never closed here.
                if (isNewDevicePool && !probeFinished) {
                    dbCache.remove(dbName)?.let { closeUnpublishedDatabase(dbName, it) }
                }
            }
        val db = dbCache.getValue(dbName)
        if (failure == null) return db

        dbCache.remove(dbName)
        // Renaming files under a connection that is still open corrupts whatever replaces them, so the files stay put
        // while any instance on this name is open: this pool if it failed to close, or an older detached one.
        val closed = closeUnpublishedDatabase(dbName, db)
        if (!closed || detachedDatabases.any { it.dbName == dbName }) throw failure
        val asideSuffix = "$CORRUPT_ASIDE_MARKER$nowMillis"
        withContext(dispatchers.io) { moveDatabaseFilesAside(dbName, asideSuffix) }
        Exceptions.report(failure, "database-corrupt", "Moved a corrupt device database aside and started a new one")
        return withContext(dispatchers.io) { getOrOpenDatabase(dbName) }
    }

    /**
     * Moves [dbName] aside before it opens when a query found it corrupt in an earlier session. Nothing holds it yet,
     * so its files can move, and a staged restore applied by the open that follows lands on the fresh file. Caller
     * holds [mutex] and is on the IO dispatcher.
     */
    private fun moveMarkedDatabaseAside(dbName: String) {
        if (!isMarkedCorrupt(dbName) || detachedDatabases.any { it.dbName == dbName }) return
        moveDatabaseFilesAside(dbName, "$CORRUPT_ASIDE_MARKER$nowMillis")
        forgetCorruption(dbName)
        Exceptions.report(
            DbCorruptPageException("A query on $dbName hit a corrupt page in an earlier session"),
            "database-corrupt",
            "Moved a corrupt device database aside and started a new one",
        )
    }

    /** The corruption failure from opening [database], or null when it opens or fails for any other reason. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun corruptionOnOpen(database: MeshtasticDatabase): Exception? = try {
        withContext(dispatchers.io) { probeDatabaseOpen(database) }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.takeIf { isDbCorruptException(it) }
    }

    /**
     * Records that a query on [database] hit a corrupt page, reporting [failure] once per database per process: every
     * re-query of the damaged page fails the same way. The open-time probe never reads that page, and the files cannot
     * move under live connections, so the move-aside waits for the next open of that device database. The default
     * database is never probed on open and is not marked.
     */
    private suspend fun markCorruptForNextOpen(database: MeshtasticDatabase, failure: Throwable) {
        // NonCancellable: a switch holding mutex publishes a new pool, which cancels this collector while it waits.
        // The lookup and the write share one lock hold, so an eviction cannot swap the file between them.
        withContext(NonCancellable) {
            mutex.withLock {
                // A pool another collector replaced meanwhile is detached but still names the same corrupt file. The
                // lazily built default pool is published without a cache entry.
                val dbName =
                    dbCache.entries.firstOrNull { it.value === database }?.key
                        ?: detachedDatabases.firstOrNull { it.database === database }?.dbName
                        ?: DatabaseConstants.DEFAULT_DB_NAME.takeIf {
                            synchronized(initializationLock) { currentDbState?.value === database }
                        }
                        ?: return@withLock
                val (firstReport, needsMark) =
                    synchronized(corruptionLock) {
                        reportedCorruptDbs.add(dbName) to
                            (dbName != DatabaseConstants.DEFAULT_DB_NAME && dbName !in markedCorruptDbs)
                    }
                if (firstReport) Exceptions.report(failure, "database-corrupt", "A database query hit a corrupt page")
                if (needsMark) writeCorruptMark(dbName)
            }
        }
    }

    /** Retried on each corrupt read until it lands; a failed write leaves nothing for the next open. Holds [mutex]. */
    private suspend fun writeCorruptMark(dbName: String) {
        try {
            withContext(dispatchers.io) { markCorrupt(dbName) }
            synchronized(corruptionLock) { markedCorruptDbs.add(dbName) }
        } catch (e: IOException) {
            Logger.w(e) { "Could not mark a corrupt database for the next open" }
        }
    }

    /** Clears [dbName]'s marker and what this process recorded about it, so a recreated database starts clean. */
    private fun forgetCorruption(dbName: String) {
        clearCorruptMark(dbName)
        synchronized(corruptionLock) {
            reportedCorruptDbs.remove(dbName)
            markedCorruptDbs.remove(dbName)
        }
    }

    /** Sidecar that makes the next [openVerifiedDatabase] of [dbName] move it aside. */
    private fun corruptMarkerFor(dbName: String): Path =
        DatabaseBackup.sibling(databaseFileFor(dbName), CORRUPT_PENDING_SUFFIX)

    protected open fun markCorrupt(dbName: String) {
        getFileSystem().write(corruptMarkerFor(dbName)) {}
    }

    protected open fun isMarkedCorrupt(dbName: String): Boolean = getFileSystem().exists(corruptMarkerFor(dbName))

    protected open fun clearCorruptMark(dbName: String) {
        getFileSystem().delete(corruptMarkerFor(dbName), mustExist = false)
    }

    /** The directory holding database files; tests place it in a temporary directory. */
    protected open fun databaseDirectory(): Path = getDatabaseDirectory()

    /** The main database file for [dbName]; tests place it in a temporary directory. */
    protected open fun databaseFileFor(dbName: String): Path = getDatabaseFile(dbName)

    /** Opens [database]'s first connection, which runs any pending migrations. */
    protected open suspend fun probeDatabaseOpen(database: MeshtasticDatabase) {
        database.useReaderConnection { connection -> connection.usePrepared("SELECT 1") { it.step() } }
    }

    /**
     * Renames [dbName]'s `-wal`, `-shm`, `-journal` and then database file to the same name plus [suffix]. The database
     * moves last so an interrupted move never leaves a journal beside a fresh database for SQLite to replay into it.
     */
    private fun moveDatabaseFilesAside(dbName: String, suffix: String) {
        val fileSystem = getFileSystem()
        val dbFile = databaseFileFor(dbName)
        val sidecars = listOf("-wal", "-shm", "-journal").map { DatabaseBackup.sibling(dbFile, it) }
        for (file in sidecars + dbFile) {
            if (fileSystem.exists(file)) fileSystem.atomicMove(file, DatabaseBackup.sibling(file, suffix))
        }
        forgetStorageIdentity(dbName)
    }

    private fun checkOpen() {
        check(lifecycleState == LifecycleState.OPEN) { "DatabaseManager is closing or closed" }
    }

    /**
     * Admits one operation that may touch manager-owned database pools and drains it on completion.
     *
     * Registration happens before the operation captures a pool or waits on [mutex] (after the lifecycle check); the
     * token is removed in `finally` so cancellation, failure, and timeout all release admission. A [close] that
     * observes a non-empty admission set arms [managerOperationDrain] and bound-waits on it before taking its ownership
     * snapshot, so an admitted callback cannot resume against a closed pool.
     */
    private suspend fun <T> withManagerOperation(block: suspend () -> T): T {
        val token = Any()
        writerTrackerMutex.withLock {
            checkOpen()
            activeManagerOperations.add(token)
        }
        try {
            return block()
        } finally {
            withContext(NonCancellable) {
                writerTrackerMutex.withLock {
                    activeManagerOperations.remove(token)
                    if (activeManagerOperations.isEmpty()) {
                        managerOperationDrain?.complete(Unit)
                    }
                }
            }
        }
    }

    /**
     * Builds a new [MeshtasticDatabase] for [dbName]. The default builds the platform file-backed pool and stamps
     * [MeshtasticDatabase.storageIdentity] with the identity of the backing storage incarnation. Tests override this to
     * control file placement (temp directory instead of the platform data dir); an override that still builds a
     * file-backed pool must stamp [backingStorageIdentity], while an in-memory override leaves the fresh per-pool
     * identity so distinct pools never alias each other's storage.
     */
    protected open fun buildDatabase(dbName: String): MeshtasticDatabase =
        getDatabaseBuilder(dbName).build().also { it.storageIdentity = backingStorageIdentity(dbName) }

    /**
     * Identity of [dbName]'s backing storage within this manager lifetime. It is stable across legitimate pool reopens
     * over the same stored database (including wedge recovery) and changes when the stored database is deleted,
     * retired, moved aside as corrupt, or replaced by a staged restore, so work bound to an evicted database can never
     * claim a colliding row of the recreated one. A new process mints a fresh identity; queued rows are rebound to it
     * when the reconnect enumeration runs. In-memory overrides have no backing storage and keep their fresh identity.
     */
    protected open fun backingStorageIdentity(dbName: String): String = synchronized(storageIdentitiesLock) {
        storageIdentities.getOrPut(dbName) { "${databaseFileFor(dbName)}#${Uuid.random()}" }
    }

    private val storageIdentitiesLock = SynchronizedObject()
    private val storageIdentities = mutableMapOf<String, String>()
    private val _storageRetirementRevision = MutableStateFlow(0L)
    override val storageRetirementRevision: StateFlow<Long> = _storageRetirementRevision

    override fun isStorageIdentityLive(storageIdentity: String): Boolean =
        synchronized(storageIdentitiesLock) { storageIdentity in storageIdentities.values }

    private fun forgetStorageIdentity(dbName: String) {
        val retired = synchronized(storageIdentitiesLock) { storageIdentities.remove(dbName) }
        if (retired != null) _storageRetirementRevision.update { it + 1 }
    }

    /** Guarded by [builtDbNamesLock]. Every database name this manager has built a pool for. */
    private val builtDbNames = mutableSetOf<String>()
    private val builtDbNamesLock = SynchronizedObject()

    /**
     * Builds a pool for [dbName], first applying a staged restore if this is the first pool for that name in the
     * process. A later build (wedge recovery, a rebuild after eviction) may run while an older pool still holds the
     * files, and swapping files under an open connection corrupts the database; the restore waits for the restart the
     * user is told to do.
     */
    private fun newDatabase(dbName: String): MeshtasticDatabase {
        val isFirstBuild = synchronized(builtDbNamesLock) { builtDbNames.add(dbName) }
        if (isFirstBuild) applyPendingRestore(dbName)
        val database = buildDatabase(dbName)
        val replaced =
            synchronized(storageIdentitiesLock) {
                val previous = storageIdentities.put(dbName, database.storageIdentity)
                previous?.takeIf { it != database.storageIdentity }
            }
        if (replaced != null) _storageRetirementRevision.update { it + 1 }
        return database
    }

    /** Swaps a staged restore into place for [dbName]. Tests override it: in-memory databases have no files. */
    protected open fun applyPendingRestore(dbName: String) {
        if (applyStagedRestore(dbName, databaseFileFor(dbName), getFileSystem())) {
            forgetStorageIdentity(dbName)
        }
    }

    /**
     * The device database a backup or restore acts on: the active one, or with no device selected the most recently
     * used device database. Null when no device database exists yet.
     */
    suspend fun backupTargetDatabaseName(): String? = withManagerOperation {
        withContext(dispatchers.io) {
            mutex.withLock {
                currentDbName.takeIf { it != DatabaseConstants.DEFAULT_DB_NAME }
                    ?: deviceDbNamesLocked().maxByOrNull { lastUsed(it) }
            }
        }
    }

    /**
     * Resolves the DB name to use for [address], honoring a cross-transport alias when one exists. A secondary
     * transport (e.g. TCP) that has been unified with a node points at the DB the first transport (e.g. BLE) claimed;
     * without an alias this falls back to the address-hashed name — today's default — for a first-time or primary
     * connection. See [associateDevice].
     */
    @Suppress("ReturnCount")
    private suspend fun resolveDbName(address: String?, canReclaimRecoveredSource: Boolean): String {
        val fallback = buildDbName(address)
        if (fallback == DatabaseConstants.DEFAULT_DB_NAME) return fallback
        val transportAddress = address ?: return fallback
        val aliasKey = addrDbKey(transportAddress)
        val pendingSourceKey = pendingSourceDbKey(transportAddress)
        val pendingDestinationKey = pendingDestinationDbKey(transportAddress)
        val prefs = datastore.data.first()

        val pendingSource = prefs[pendingSourceKey]
        val pendingDestination = prefs[pendingDestinationKey]
        if (pendingSource == null && pendingDestination == null) return prefs[aliasKey] ?: fallback
        if (pendingSource == null || pendingDestination == null) {
            datastore.edit {
                it.remove(pendingSourceKey)
                it.remove(pendingDestinationKey)
            }
            return prefs[aliasKey] ?: fallback
        }

        // A pending route is only intent. The destination's merge marker is the durable proof that the data copy
        // committed. Verify it before publishing either database so no caller can write to a merged-away fallback.
        val destinationDb = withContext(dispatchers.io) { getOrOpenDatabase(pendingDestination) }
        val mergeCommitted = verifyMergeMarker(destinationDb, pendingSource)
        if (!mergeCommitted) {
            datastore.edit {
                it.remove(pendingSourceKey)
                it.remove(pendingDestinationKey)
            }
            return prefs[aliasKey] ?: fallback
        }

        // If this process may already have published the source pool, its durable retirement and in-memory
        // protection are one cancellation-atomic transition. Otherwise cancellation after DataStore commits but
        // before logicallyRetired is updated could let cache eviction close/delete a pool still held by consumers.
        withContext(NonCancellable) {
            datastore.edit {
                it[aliasKey] = pendingDestination
                it.remove(pendingSourceKey)
                it.remove(pendingDestinationKey)
                it[lastUsedKey(pendingDestination)] = nowMillis
                it[retiredDbNamesKey] = it[retiredDbNamesKey].orEmpty() + pendingSource
            }
            if (!canReclaimRecoveredSource) logicallyRetired.add(pendingSource)
        }
        if (canReclaimRecoveredSource) {
            physicallyRetireDatabase(pendingSource)
            currentCoroutineContext().ensureActive()
        }
        Logger.i {
            "Repaired pending route from ${anonymizeDbName(pendingSource)} to " + anonymizeDbName(pendingDestination)
        }
        return pendingDestination
    }

    /** Reads the destination merge marker used as commit proof for pending-route recovery. */
    protected open suspend fun verifyMergeMarker(destination: MeshtasticDatabase, sourceName: String): Boolean =
        destination.mergeMarkerDao().isMerged(sourceName)

    /** Switch active database to the one associated with [address]. Serialized via mutex. */
    override suspend fun switchActiveDatabase(address: String?) = withManagerOperation {
        var enteredMutex = false
        var readyFinished = false
        var switchGeneration = 0L
        try {
            mutex.withLock {
                enteredMutex = true
                // Registered under the switch mutex, so generation order is execution order: the last-executed
                // switch owns readiness and a published ready address always names the active database. A caller
                // cancelled while waiting here never registers, withdrawing without erasing the last completion.
                switchGeneration = writerTrackerMutex.withLock { beginReadySwitchLocked() }
                checkOpen()
                cleanupPersistedRetirementsAtStartup()
                val dbName = resolveDbName(address, canReclaimRecoveredSource = !hasOpenedDeviceDatabase)

                // Remember the previously active DB name (any) so we can record its last-used time as well.
                val previousDbName = currentDbName

                // Fast path: no-op only when both the selected address and its resolved database are already active.
                // resolveDbName() may repair a committed pending route to a different destination for the same address.
                if (_currentAddress.value == address && currentDbName == dbName) {
                    markLastUsed(dbName)
                    writerTrackerMutex.withLock {
                        completeReadySwitchLocked(switchGeneration, address)
                        readyFinished = true
                    }
                    return@withLock
                }

                // Build/open Room DB off the main thread
                val db = openVerifiedDatabase(dbName)
                if (dbName != DatabaseConstants.DEFAULT_DB_NAME) hasOpenedDeviceDatabase = true

                // Emit the new DB BEFORE closing the old ones. flatMapLatest collectors on
                // currentDb will cancel their in-flight queries on the previous database once
                // the new value is emitted. Closing the old pool first would race with those
                // collectors, causing "Connection pool is closed" crashes.
                writerTrackerMutex.withLock {
                    publishCurrentDb(db)
                    currentDbName = dbName
                    completeReadySwitchLocked(switchGeneration, address)
                    readyFinished = true
                }
                _currentAddress.value = address
                markLastUsed(dbName)
                // Also mark the previous DB as used "just now" so LRU has an accurate, recent timestamp
                markLastUsed(previousDbName)

                // Do NOT close the previous DB synchronously here. Even though _currentDb has been
                // updated, in-flight `withDb` calls may still hold a reference to the old database
                // (captured before the emission). Closing the connection pool while those queries are
                // executing causes "Connection pool is closed" crashes. Instead, let LRU eviction
                // (enforceCacheLimit) handle cleanup — it only runs on databases that are not the
                // active target and have not been used recently.

                schedulePostSwitchMaintenance(dbName = dbName, db = db)

                Logger.i { "Switched active DB to ${anonymizeDbName(dbName)} for address ${anonymizeAddress(address)}" }
            }
        } finally {
            if (!readyFinished) {
                withContext(NonCancellable) {
                    writerTrackerMutex.withLock { failReadySwitchLocked(switchGeneration, started = enteredMutex) }
                }
            }
        }
    }

    /**
     * Schedules deferred maintenance that runs after switching the active database. Posts work to [managerScope] on
     * [dispatchers.io] so the switch path is not blocked by filesystem or search-index I/O.
     *
     * In production this schedules LRU cache-limit enforcement, legacy-DB cleanup, and FTS search-index backfill.
     * In-memory test fixtures override it to no-op because they do not have a filesystem-backed database directory and
     * must not access platform context singletons (e.g. `ContextServices.app`).
     */
    protected open fun schedulePostSwitchMaintenance(dbName: String, db: MeshtasticDatabase) {
        // Defer LRU eviction so switch is not blocked by filesystem work
        launchManagerWork(dispatchers.io) { enforceCacheLimit() }

        // One-time cleanup: remove legacy DB if present and not active
        launchManagerWork(dispatchers.io) { cleanupLegacyDbIfNeeded(activeDbName = dbName) }

        // Backfill FTS search index for any text messages missing messageText.
        // On the first real device DB, defer this so it does not starve the single DB connection while
        // the UI is collecting startup flows. The default DB should not consume the cold-start delay.
        val shouldDelayBackfill = dbName != DatabaseConstants.DEFAULT_DB_NAME && !hasDelayedFirstDeviceBackfill
        if (shouldDelayBackfill) hasDelayedFirstDeviceBackfill = true
        scheduleSearchIndexBackfill(dbName = dbName, db = db, shouldDelayBackfill = shouldDelayBackfill)
    }

    @Suppress("TooGenericExceptionCaught", "CyclomaticComplexMethod", "LongMethod")
    override suspend fun associateDevice(
        address: String,
        nodeNum: Int,
        deviceId: String?,
        isSessionActive: () -> Boolean,
    ) = withManagerOperation {
        try {
            mutex.withLock {
                fun ensureAssociationActive() {
                    if (!isSessionActive()) throw StaleAssociationException()
                }

                checkOpen()
                ensureAssociationActive()
                if (_currentAddress.value != address) {
                    Logger.i {
                        "Ignored stale database association for ${anonymizeAddress(address)}; active transport is " +
                            anonymizeAddress(_currentAddress.value)
                    }
                    return@withLock
                }
                val sourceName = currentDbName
                // Never claim or merge into the sentinel "no device" DB.
                if (sourceName == DatabaseConstants.DEFAULT_DB_NAME) return@withLock

                // The device-id claim is the durable one (node numbers renumber under firmware 2.8); the
                // node-num claim stays as the fallback for hardware without a device id, for lockdown
                // sessions (device_id zeroed), and for claims written by older app versions. Writes always
                // refresh both keys so either lookup path resolves on the next connection.
                val deviceKey = validDeviceIdOrNull(deviceId)?.let(::deviceDbPrefKey)
                val nodeKey = nodeDbPrefKey(nodeNum)
                val prefs = datastore.data.first()
                val claimed = resolveDbClaim(prefs, deviceKey, nodeKey)
                val localNodeNumKey = localNodeNumPrefKey(address)
                if (prefs[localNodeNumKey] != nodeNum) {
                    datastore.edit {
                        ensureAssociationActive()
                        it[localNodeNumKey] = nodeNum
                    }
                }
                suspend fun writeClaims(dbName: String) = datastore.edit {
                    ensureAssociationActive()
                    deviceKey?.let { key -> it[key] = dbName }
                    it[nodeKey] = dbName
                    ensureAssociationActive()
                }

                when {
                    claimed == null -> {
                        // First transport to learn this device: its current DB becomes the device's canonical DB.
                        // No address alias is needed — a primary connection already resolves to this DB via
                        // buildDbName.
                        writeClaims(sourceName)
                        Logger.i { "Claimed ${anonymizeDbName(sourceName)} as canonical DB for node $nodeNum" }
                    }

                    claimed == sourceName -> {
                        // Already unified — backfill or refresh any stale/missing routing metadata atomically.
                        // This also repairs a post-merge routing failure (merge committed but DataStore edit failed):
                        // the next connect reaches this branch and writes claims + alias in one edit without
                        // re-copying source (the merge marker prevents duplicate data).
                        val addressKey = addrDbKey(address)
                        val needsDeviceKey = deviceKey != null && prefs[deviceKey] != sourceName
                        val needsNodeKey = prefs[nodeKey] != sourceName
                        val needsAlias = prefs[addressKey] != sourceName
                        val pendingSourceKey = pendingSourceDbKey(address)
                        val pendingDestinationKey = pendingDestinationDbKey(address)
                        val needsPendingCleanup =
                            prefs[pendingSourceKey] != null || prefs[pendingDestinationKey] != null
                        if (needsDeviceKey || needsNodeKey || needsAlias || needsPendingCleanup) {
                            datastore.edit {
                                ensureAssociationActive()
                                deviceKey?.let { key -> if (needsDeviceKey) it[key] = sourceName }
                                if (needsNodeKey) it[nodeKey] = sourceName
                                if (needsAlias) it[addressKey] = sourceName
                                it.remove(pendingSourceKey)
                                it.remove(pendingDestinationKey)
                                it[lastUsedKey(sourceName)] = nowMillis
                                ensureAssociationActive()
                            }
                            Logger.i { "Refreshed routing metadata for ${anonymizeDbName(sourceName)}" }
                        }
                    }

                    else -> {
                        // Secondary transport reached an already-known node: fold this DB into the canonical one,
                        // switch the active DB to it, alias this address to it, and retire the now-merged source.
                        ensureAssociationActive()
                        val source = _currentDb.value
                        val dest = withContext(dispatchers.io) { getOrOpenDatabase(claimed) }
                        ensureAssociationActive()

                        // Arm the writer-admission gate before any drain or merge work. The complete armed lifetime is
                        // enclosed by the try/finally below, so every CancellationException, Exception, and Error
                        // releases blocked writers onto source before commit or destination after commit.
                        val gate = CompletableDeferred<MeshtasticDatabase>()
                        val transportAddress = address
                        var mergeCommitted = false
                        var retirementPersisted = false

                        // Publishes and completes this exact gate once. A repeated cleanup call is harmless and cannot
                        // clear a later association's gate.
                        suspend fun releaseWriterGate(canonicalDb: MeshtasticDatabase, canonicalName: String) {
                            withContext(NonCancellable) {
                                val released = writerTrackerMutex.withLock {
                                    if (writerGate !== gate) {
                                        false
                                    } else {
                                        writerGate = null
                                        publishCurrentDb(canonicalDb)
                                        currentDbName = canonicalName
                                        true
                                    }
                                }
                                if (released) gate.complete(canonicalDb)
                            }
                        }

                        // Runs under NonCancellable, so no cancellation of this coroutine can reach the catch.
                        @Suppress("SuspendFunSwallowedCancellation")
                        suspend fun clearPendingRouteBestEffort() {
                            withContext(NonCancellable) {
                                try {
                                    datastore.edit {
                                        it.remove(pendingSourceDbKey(transportAddress))
                                        it.remove(pendingDestinationDbKey(transportAddress))
                                    }
                                } catch (cleanupFailure: Throwable) {
                                    Logger.w(cleanupFailure) { "Failed to clear aborted pending database route" }
                                }
                            }
                        }

                        try {
                            // Start the outer try before arming the gate. Once writerGate is assigned, no Throwable can
                            // escape without running the identity-checked release in finally.
                            writerTrackerMutex.withLock {
                                check(writerGate == null) { "Database writer gate already armed" }
                                writerGate = gate
                            }
                            try {
                                // Phase 1: drain every writer admitted against source before this gate was armed.
                                val drained = withContext(dispatchers.io) { drainWriters(source, sourceName) }
                                if (!drained) {
                                    Logger.w {
                                        "Aborted merge of ${anonymizeDbName(sourceName)} into " +
                                            "${anonymizeDbName(claimed)}: writer drain timed out; kept " +
                                            "${anonymizeDbName(sourceName)} active"
                                    }
                                    return@withLock
                                }

                                // Phase 2: persist address-scoped intent, commit the database merge and marker, then
                                // finalize every route and remove intent in one DataStore transaction. If finalization
                                // fails after the merge commits, a later switch verifies the marker and repairs the
                                // alias before publishing.
                                withContext(NonCancellable + dispatchers.io) {
                                    datastore.edit {
                                        ensureAssociationActive()
                                        it[pendingSourceDbKey(transportAddress)] = sourceName
                                        it[pendingDestinationDbKey(transportAddress)] = claimed
                                        ensureAssociationActive()
                                    }
                                    mergeDatabases(source, dest, sourceName, isSessionActive)
                                    mergeCommitted = true
                                    ensureAssociationActive()
                                    datastore.edit {
                                        ensureAssociationActive()
                                        deviceKey?.let { key -> it[key] = claimed }
                                        it[nodeKey] = claimed
                                        it[addrDbKey(transportAddress)] = claimed
                                        it.remove(pendingSourceDbKey(transportAddress))
                                        it.remove(pendingDestinationDbKey(transportAddress))
                                        it[lastUsedKey(claimed)] = nowMillis
                                        it[retiredDbNamesKey] = it[retiredDbNamesKey].orEmpty() + sourceName
                                        ensureAssociationActive()
                                    }
                                    retirementPersisted = true
                                    Logger.i {
                                        "Unified ${anonymizeDbName(
                                            sourceName,
                                        )} into ${anonymizeDbName(claimed)} for node $nodeNum"
                                    }
                                }
                                currentCoroutineContext().ensureActive()
                            } catch (failure: Throwable) {
                                if (!mergeCommitted) {
                                    clearPendingRouteBestEffort()
                                }
                                when (failure) {
                                    is CancellationException,
                                    is StaleAssociationException,
                                    -> throw failure

                                    is Exception -> {
                                        if (!mergeCommitted) {
                                            Logger.w(failure) {
                                                "Merge into ${anonymizeDbName(claimed)} failed; " +
                                                    "kept ${anonymizeDbName(sourceName)} active"
                                            }
                                        } else {
                                            Logger.w(failure) {
                                                "Routing metadata for ${anonymizeDbName(claimed)} failed after merge " +
                                                    "commit; destination remains active and the pending route will " +
                                                    "repair the address alias on a later switch"
                                            }
                                        }
                                        return@withLock
                                    }

                                    else -> throw failure
                                }
                            }
                        } finally {
                            withContext(NonCancellable) {
                                if (mergeCommitted) {
                                    releaseWriterGate(dest, claimed)
                                    recordLogicalRetirement(sourceName, persistIntent = !retirementPersisted)
                                } else {
                                    releaseWriterGate(source, sourceName)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: StaleAssociationException) {
            Logger.i {
                "Aborted stale database association for ${anonymizeAddress(address)} after radio-session rollover"
            }
        }
    }

    /**
     * Logically retires a database whose contents have been merged into another.
     *
     * Physical close/delete is deferred — the merged source was published through [currentDb]; app-wide Flow, Paging,
     * UI, worker, and one-shot read consumers may still hold its Room instance. Physically closing it now can surface
     * "Connection pool is closed" to those readers (see [switchActiveDatabase] and [reopenActiveDatabaseIfStillCurrent]
     * no-sync-close discipline). Retirement intent is persisted so the next manager lifetime can safely remove the file
     * before opening a device DB; [close] also performs orderly physical teardown when the platform invokes it.
     */
    private suspend fun recordLogicalRetirement(dbName: String, persistIntent: Boolean) {
        // associateDevice already owns the manager mutex. Reacquiring it here would deadlock finalization.
        logicallyRetired.add(dbName)
        if (persistIntent) persistRetirementIntent(dbName)
        Logger.i { "Logically retired merged DB ${anonymizeDbName(dbName)}; physical cleanup deferred" }
    }

    /** Persists merge retirement separately as a fallback when post-commit route finalization failed. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun persistRetirementIntent(dbName: String) {
        try {
            datastore.edit { it[retiredDbNamesKey] = it[retiredDbNamesKey].orEmpty() + dbName }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Logger.w(failure) { "Failed to persist retirement for ${anonymizeDbName(dbName)}" }
        }
    }

    /**
     * Reclaims retirement intents left by a previous application process. This runs at most once and before opening any
     * device DB, which is the only point where no consumer from this process can hold a retired Room instance.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun cleanupPersistedRetirementsAtStartup() {
        if (attemptedStartupRetirementCleanup) return
        attemptedStartupRetirementCleanup = true
        val retiredNames =
            try {
                datastore.data.first()[retiredDbNamesKey].orEmpty()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                Logger.w(failure) { "Failed to read persisted database retirements" }
                return
            }
        retiredNames.forEach {
            currentCoroutineContext().ensureActive()
            physicallyRetireDatabase(it)
            currentCoroutineContext().ensureActive()
        }
    }

    /** Deletes one retired file, then atomically clears its retirement and last-used metadata. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun physicallyRetireDatabase(dbName: String) {
        try {
            deleteDatabaseFilesAndMark(dbName)
        } catch (failure: Throwable) {
            Logger.w(failure) { "Failed to delete retired database ${anonymizeDbName(dbName)}" }
            return
        }
        try {
            datastore.edit {
                it.remove(lastUsedKey(dbName))
                val remaining = it[retiredDbNamesKey].orEmpty() - dbName
                if (remaining.isEmpty()) it.remove(retiredDbNamesKey) else it[retiredDbNamesKey] = remaining
            }
            Logger.i { "Physically retired merged DB ${anonymizeDbName(dbName)}" }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            // The file deletion is idempotent. Retain the intent so a later process retries metadata cleanup.
            Logger.w(failure) { "Failed to clear retirement metadata for ${anonymizeDbName(dbName)}" }
        }
    }

    /**
     * Closes and removes a cached database by name. Safe to call even if the database was already closed or not in the
     * cache. Does NOT delete the underlying file — the database can be re-opened on next access.
     *
     * Room KMP has no common auto-close timeout, so an idle cached database keeps its connections open until explicitly
     * closed. This method is the primary mechanism for releasing them when a database is no longer the active target.
     * The caller must hold [mutex].
     */
    @Suppress("TooGenericExceptionCaught")
    protected open suspend fun closeCachedDatabase(dbName: String) {
        val database = dbCache[dbName] ?: return
        try {
            closeDatabase(database)
        } catch (failure: Throwable) {
            Logger.w(failure) { "Failed to close cached database ${anonymizeDbName(dbName)}" }
            throw failure
        }
        dbCache.remove(dbName)
        // A closed pool can never be admitted again, so its lane and wedge verdict are dead weight.
        writerTrackerMutex.withLock {
            poolLanes.remove(database)
            unrecoverablePools.remove(database)
        }
        Logger.d { "Closed inactive database ${anonymizeDbName(dbName)} to free connections" }
    }

    /** Room-close seam used by deterministic shutdown tests. */
    protected open fun closeDatabase(database: MeshtasticDatabase) = database.close()

    /** Clock for the Flow-recovery rate window; tests override it to drive window expiry deterministically. */
    protected open fun recoveryNowMillis(): Long = nowMillis

    /**
     * Reopens the active database under [mutex], but only if it hasn't switched since the caller snapshotted it.
     *
     * The replaced Room instance is intentionally left open for the rest of the process. [currentDb] reads [_currentDb]
     * directly, so every publication is visible to app-wide collectors on the same program step — but there is no
     * deterministic handoff point where every collector has stopped using the previous instance.
     *
     * Returns the reopened DB, or null if another coroutine switched databases, shutdown has started, the recovery rate
     * limit is reached, or another connection holds the database's write lock.
     */
    private suspend fun reopenFlowDatabaseIfStillCurrent(expectedDb: MeshtasticDatabase): MeshtasticDatabase? {
        val expectedDbName = mutex.withLock {
            if (lifecycleState != LifecycleState.OPEN || _currentDb.value !== expectedDb) return null
            currentDbName
        }
        val result = reopenActiveDatabaseIfStillCurrent(expectedDb, expectedDbName, ReopenOrigin.FLOW_OBSERVER)
        return (result as? ReopenResult.Replaced)?.database
    }

    /** Per-window budget for [origin]. */
    private fun recoveryLimitFor(origin: ReopenOrigin): Int = when (origin) {
        ReopenOrigin.FLOW_OBSERVER -> MAX_FLOW_POOL_RECOVERIES_PER_WINDOW
        ReopenOrigin.WEDGED_OPERATION -> MAX_WEDGE_POOL_RECOVERIES_PER_WINDOW
    }

    /** Drops [origin]'s recoveries that have aged out of the window and returns what remains. Caller holds [mutex]. */
    private fun recoveriesInWindow(origin: ReopenOrigin): ArrayDeque<Long> {
        val timestamps = recoveryTimestamps.getValue(origin)
        val now = recoveryNowMillis()
        while (timestamps.isNotEmpty() && now - timestamps.first() >= POOL_RECOVERY_WINDOW_MS) {
            timestamps.removeFirst()
        }
        return timestamps
    }

    /**
     * Reports whether automatic replacement is still allowed for [origin] right now. Each recovery retains one detached
     * Room instance until orderly shutdown, so an intermittent wedge/recover cycle must not run unbounded — but the
     * bound is a rate, not a lifetime total, so a wedge that recurs for hours stays recoverable (#6608). Caller must
     * hold [mutex].
     */
    private fun hasReachedRecoveryLimit(origin: ReopenOrigin): Boolean {
        val limit = recoveryLimitFor(origin)
        val count = recoveriesInWindow(origin).size
        return (count >= limit).also { reached ->
            if (reached) {
                Logger.w {
                    "DB recovery rate limit reached for $origin ($count in ${POOL_RECOVERY_WINDOW_MS}ms); deferring " +
                        "another automatic replacement until the window clears"
                }
            }
        }
    }

    /** Counts one successful automatic replacement against [origin]'s window budget. Caller must hold [mutex]. */
    private fun recordRecovery(origin: ReopenOrigin) {
        recoveriesInWindow(origin).addLast(recoveryNowMillis())
    }

    @Suppress("ReturnCount")
    private suspend fun reopenActiveDatabaseIfStillCurrent(
        expectedDb: MeshtasticDatabase,
        expectedDbName: String,
        origin: ReopenOrigin,
    ): ReopenResult = withManagerOperation {
        mutex.withLock {
            if (lifecycleState != LifecycleState.OPEN) return@withManagerOperation ReopenResult.NotReplaced
            if (_currentDb.value !== expectedDb || currentDbName != expectedDbName) {
                return@withManagerOperation ReopenResult.NotReplaced
            }
            if (hasReachedRecoveryLimit(origin)) return@withManagerOperation ReopenResult.NotReplaced

            val registered =
                dbCache[expectedDbName]
                    ?: if (expectedDbName == DatabaseConstants.DEFAULT_DB_NAME) {
                        synchronized(initializationLock) { initializedDefaultDb }
                    } else {
                        null
                    }
            if (registered !== expectedDb) {
                Logger.w { "DB recovery: active registration changed before reopen; skipping active DB reopen" }
                return@withManagerOperation ReopenResult.NotReplaced
            }

            // Build a fresh instance directly (not through getOrPut) before touching the cache,
            // so a failed or cancelled build leaves the existing cache entry and _currentDb consistent.
            val reopened = withContext(dispatchers.io) { newDatabase(expectedDbName) }
            if (!isPublishableReplacement(expectedDbName, reopened)) {
                return@withManagerOperation ReopenResult.WriteLockHeld
            }
            // After the probe's suspension, so a shutdown that began during it closes the replacement instead.
            if (lifecycleState != LifecycleState.OPEN) {
                closeUnpublishedDatabase(expectedDbName, reopened)
                return@withManagerOperation ReopenResult.NotReplaced
            }
            dbCache[expectedDbName] = reopened
            if (expectedDbName == DatabaseConstants.DEFAULT_DB_NAME) {
                synchronized(initializationLock) { initializedDefaultDb = reopened }
            }
            publishCurrentDb(reopened)
            recordRecovery(origin)
            if (detachedDatabases.none { it.database === expectedDb }) {
                detachedDatabases.add(NamedDatabase(expectedDbName, expectedDb))
            }
            // The replaced instance can no longer be admitted (beginWrite only ever hands out the published pool), so
            // drop its lane and any wedge verdict. An abandoned block keeps running on the lane it already captured.
            writerTrackerMutex.withLock {
                poolLanes.remove(expectedDb)
                unrecoverablePools.remove(expectedDb)
            }

            // Intentionally do not close expectedDb here. The public currentDb Flow exposes _currentDb directly,
            // so downstream flatMapLatest collectors may still be using the replaced Room instance after this
            // function emits the reopened DB. Closing the old pool here can surface "Connection pool is closed"
            // to app-wide DB observers that do not have closed-pool recovery. This mirrors switchActiveDatabase's
            // no-sync-close discipline. [close] reclaims every retained detached pool during orderly shutdown.
            //
            // Retention is deliberately unbounded before then: a detached pool has no provable last user. Bounded
            // reads/writes are tracked, but DAO Flow collectors are not, and Paging factories latch a raw
            // `currentDb.value` (see PacketRepositoryImpl), so no counter here can show a pool is unreachable.
            // [POOL_RECOVERY_WINDOW_MS] bounds how fast replacements can be created instead.

            ReopenResult.Replaced(reopened)
        }
    }

    /**
     * Decides whether an unpublished [replacement] may be published, closing it if not.
     *
     * A replacement shares its file, and so its write lock, with every older pool. While another connection holds that
     * lock the replacement cannot write either, and Room syncs its invalidation triggers under `BEGIN IMMEDIATE` on
     * first use, where SQLITE_BUSY escapes uncaught. An abandoned block that holds the lock is still writing, so its
     * pool is slow rather than wedged and stays published.
     */
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // closes the replacement, then rethrows
    private suspend fun isPublishableReplacement(dbName: String, replacement: MeshtasticDatabase): Boolean {
        val lockHeld =
            try {
                isWriteLockHeldElsewhere(replacement)
            } catch (probeFailure: Throwable) {
                closeUnpublishedDatabase(dbName, replacement)
                throw probeFailure
            }
        if (lockHeld) {
            closeUnpublishedDatabase(dbName, replacement)
            Logger.w { "DB recovery: another connection holds the database write lock; keeping the active pool" }
        }
        return !lockHeld
    }

    /**
     * Reports whether another connection holds [database]'s write lock, asked on [database]'s own connection. The
     * transaction itself does not wait, but opening that connection can: Room raises the busy timeout to at least 3s
     * before its first statement, and under a rollback journal an EXCLUSIVE holder blocks that open too. A locked open
     * is the same verdict. In-memory test databases override this: they never share a file, so nothing else can hold
     * it.
     */
    protected open suspend fun isWriteLockHeldElsewhere(database: MeshtasticDatabase): Boolean = try {
        database.useWriterConnection { connection ->
            val busyTimeoutMs =
                connection.usePrepared("PRAGMA busy_timeout") { statement ->
                    statement.step()
                    statement.getLong(0)
                }
            connection.executeSQL("PRAGMA busy_timeout = 0")
            connection.immediateTransaction {}
            // Restored only once the lock proved free: a held verdict closes this pool, and at zero Room's post-use
            // refresh fails fast instead of holding up that close for the whole busy timeout.
            connection.executeSQL("PRAGMA busy_timeout = $busyTimeoutMs")
        }
        false
    } catch (busy: SQLiteException) {
        if (!isDbLockedException(busy)) throw busy
        true
    }

    /**
     * Closes a pool that was never published, retaining it for shutdown if the close fails. Returns whether it closed.
     * Caller holds [mutex].
     */
    private fun closeUnpublishedDatabase(dbName: String, database: MeshtasticDatabase): Boolean = runCatching {
        closeDatabase(database)
    }
        .onFailure {
            detachedDatabases.add(NamedDatabase(dbName, database))
            Logger.w(it) { "Failed to close an unpublished database; retained for shutdown retry" }
        }
        .isSuccess

    /** Test-only visibility for detached-pool retention. */
    internal suspend fun debugDetachedPoolCount(): Int = mutex.withLock { detachedDatabases.size }

    /**
     * Deadline for one [withDb] call. Tests override this: a non-positive value waits without a bound, which is the
     * only way a fixture can park a writer across a virtual-time idle period without the scheduler auto-advancing into
     * this deadline.
     */
    protected open val withDbTimeoutMillis: Long
        get() = WITH_DB_TIMEOUT_MS

    /**
     * Executes [block] once against the admitted current DB instance, bounding the caller's wait at
     * [withDbTimeoutMillis].
     *
     * A callback is never replayed after it starts: an arbitrary block can perform one side effect and then fail, so
     * transparently invoking it again against another pool could duplicate or split a logical write. A block abandoned
     * after its deadline may reopen the active database for future calls, but the original failure is still propagated.
     *
     * Containment is per pool, not process-wide: the callback runs on the pool's containment lane ([poolLanes]) in a
     * manager-scoped child coroutine that owns the writer registration and releases it in its own `finally`. Only the
     * *wait* is bounded — a started block still runs to completion under [NonCancellable], so a bounded DB-critical
     * section is never torn apart mid-write. A block that never returns (Room 3.x logs and retries connection-pool
     * acquisition instead of throwing, so a leaked permit hangs forever) is abandoned rather than cancelled: the caller
     * fails with [DatabaseOperationTimeoutException] and the active pool is reopened, so later calls are admitted
     * against the replacement pool and its fresh lane instead of queueing behind the wedge. A block still holding the
     * database's write lock is slow rather than wedged, so its pool is kept and later calls wait for the lock.
     *
     * Long-lived Flow/Paging reads must stay out of `withDb`; see [observeCurrentDb] and [withReadDb].
     */
    @Suppress("ReturnCount")
    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? {
        val timing = DbCallTiming()
        currentCoroutineContext().ensureActive()
        val admission = beginWrite()
        val blockStarted = CompletableDeferred<Unit>()
        val execution = launchDbBlock(admission, blockStarted, timing, block)
        val timeoutMillis = withDbTimeoutMillis
        val completed =
            if (timeoutMillis <= 0) execution.join() else withTimeoutOrNull(timeoutMillis) { execution.join() }
        if (completed == null) abandonWedgedDbBlock(admission, blockStarted, execution, timeoutMillis, callerOf(block))

        // Re-check cancellation so a stale caller does not continue after the DB releases.
        currentCoroutineContext().ensureActive()
        val elapsed = timing.queued.elapsedNow()
        if (elapsed.inWholeMilliseconds >= WITH_DB_SLOW_OPERATION_MS) {
            val started = timing.started
            val finished = timing.finished
            val waited = started?.let { it - timing.queued } ?: elapsed
            val held = if (started != null && finished != null) finished - started else Duration.ZERO
            Logger.w {
                "withDb took ${elapsed.inWholeMilliseconds}ms (waited ${waited.inWholeMilliseconds}ms, held " +
                    "${held.inWholeMilliseconds}ms) in ${callerOf(block)}"
            }
        }
        val failure = execution.getCompletionExceptionOrNull() ?: return execution.getCompleted()
        handleDbBlockFailure(admission, failure)
    }

    /**
     * Names the code that passed [block], from its compiled lambda class (`Owner$method$N`). R8 keeps these names (see
     * `proguard-rules.pro`); a platform without class names reports `unnamed`.
     */
    private fun callerOf(block: Any): String =
        block::class.toString().removePrefix("class ").takeUnless { it.isBlank() || it == "null" } ?: "unnamed"

    /**
     * Starts [block] on the admitted pool's lane.
     *
     * The coroutine owns the writer registration and releases it in its own `finally`, so an abandoned block can never
     * double-release it and always deregisters if it eventually returns. It starts [CoroutineStart.ATOMIC] so that
     * `finally` also runs when the coroutine is cancelled before its first dispatch, and it completes [blockStarted]
     * only once it is about to invoke the callback — a call still waiting for its lane has performed no side effect and
     * is aborted at the cancellation check instead of running late.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun <T> launchDbBlock(
        admission: AdmittedDatabase,
        blockStarted: CompletableDeferred<Unit>,
        timing: DbCallTiming,
        block: suspend (MeshtasticDatabase) -> T,
    ): Deferred<T> = managerScope.async(
        admission.lane + CoroutineName(callerOf(block)),
        start = CoroutineStart.ATOMIC,
    ) {
        val db = admission.database
        try {
            currentCoroutineContext().ensureActive()
            timing.started = TimeSource.Monotonic.markNow()
            blockStarted.complete(Unit)
            try {
                withContext(NonCancellable) { block(db) }
            } finally {
                timing.finished = TimeSource.Monotonic.markNow()
            }
        } finally {
            withContext(NonCancellable) { endWrite(db) }
        }
    }

    /**
     * Stops admitting work against a pool that stayed published after recovery declined to replace it.
     *
     * Recovery declines while the windowed replacement budget is spent, and it can also fail outright. Either way the
     * wedged instance remains [_currentDb], so every later admission would park another block on it forever. Marking it
     * turns those calls into an immediate failure until the quarantine expires (see [unrecoverablePools]). Recovery
     * during shutdown is not a wedge verdict, and neither is a pool that has already been replaced, so both are left
     * unmarked.
     */
    private suspend fun quarantineWedgedPoolIfStillPublished(database: MeshtasticDatabase) {
        if (lifecycleState != LifecycleState.OPEN) return
        val quarantined = writerTrackerMutex.withLock {
            if (lifecycleState != LifecycleState.OPEN || _currentDb.value !== database) {
                false
            } else {
                unrecoverablePools.put(database, recoveryNowMillis()) == null
            }
        }
        if (quarantined) {
            Logger.w {
                "Marked the active DB pool unrecoverable after wedge recovery was refused; database operations fail " +
                    "fast for the next ${POOL_RECOVERY_WINDOW_MS}ms, then one is admitted to drive a replacement"
            }
        }
    }

    /**
     * Resolves a [withDb] call whose bounded wait expired: cancels a block that never started, or abandons a started
     * one and recovers the pool.
     *
     * A started block is not cancellable by design, so it keeps its lane and writer registration until it returns — a
     * merge drain or shutdown drain that waits on it still resolves on its own bound and logs. Reopening the active
     * pool is what unwedges the app: the wedged instance moves to the detached set (protected from eviction, reclaimed
     * by [close]) and later callers admit against the replacement pool and its fresh lane. When another connection
     * still holds the write lock the pool is kept and not quarantined: it is working, and a replacement could not
     * write.
     */
    @Suppress("TooGenericExceptionCaught", "ThrowsCount")
    private suspend fun abandonWedgedDbBlock(
        admission: AdmittedDatabase,
        blockStarted: CompletableDeferred<Unit>,
        execution: Deferred<*>,
        timeoutMillis: Long,
        caller: String,
    ): Nothing {
        if (!blockStarted.isCompleted) {
            execution.cancel()
            // Re-check: the block may have acquired the lane between the timeout and the cancellation, in which case it
            // is inside NonCancellable and must be abandoned instead of reported as never started.
            if (!blockStarted.isCompleted) {
                Logger.w { "withDb waited ${timeoutMillis}ms for the DB lane; its callback never started in $caller" }
                throw DatabaseOperationTimeoutException(
                    "withDb did not start within ${timeoutMillis}ms in $caller; an earlier block is wedged on this " +
                        "database",
                )
            }
        }
        val reopened =
            try {
                reopenActiveDatabaseIfStillCurrent(admission.database, admission.name, ReopenOrigin.WEDGED_OPERATION)
            } catch (recoveryCancel: CancellationException) {
                throw recoveryCancel
            } catch (recoveryFailure: Exception) {
                Logger.w(recoveryFailure) { "withDb: failed to reopen active DB after abandoning a wedged callback" }
                ReopenResult.NotReplaced
            }
        if (reopened == ReopenResult.NotReplaced) quarantineWedgedPoolIfStillPublished(admission.database)
        Logger.w {
            when (reopened) {
                is ReopenResult.Replaced ->
                    "withDb callback exceeded ${timeoutMillis}ms in $caller; abandoned it and reopened the active DB " +
                        "so later calls run on a fresh connection pool"

                ReopenResult.WriteLockHeld ->
                    "withDb callback exceeded ${timeoutMillis}ms in $caller; abandoned it and kept the active DB " +
                        "because another connection still holds its write lock"

                ReopenResult.NotReplaced ->
                    "withDb callback exceeded ${timeoutMillis}ms in $caller; abandoned it but the active DB was not " +
                        "reopened"
            }
        }
        throw DatabaseOperationTimeoutException(
            "withDb callback did not finish within ${timeoutMillis}ms in $caller and was abandoned without being " +
                "replayed",
        )
    }

    /**
     * Executes one bounded read without writer admission or the serialized write-containment lane. Active database
     * publication is synchronous and the captured pool is registered against eviction until the callback completes. The
     * read is also admitted into the shutdown drain, is never replayed automatically, and new reads are rejected once
     * shutdown begins.
     */
    override suspend fun <T> withReadDb(block: suspend (MeshtasticDatabase) -> T): T = withManagerOperation {
        val database = beginRead()
        try {
            withContext(dispatchers.io) {
                currentCoroutineContext().ensureActive()
                val result = block(database)
                currentCoroutineContext().ensureActive()
                result
            }
        } finally {
            withContext(NonCancellable) { endRead(database) }
        }
    }

    /** Captures and registers the currently published pool so eviction cannot close it while the callback is active. */
    private suspend fun beginRead(): MeshtasticDatabase = writerTrackerMutex.withLock {
        checkOpen()
        _currentDb.value.also { database -> activeReaders[database] = (activeReaders[database] ?: 0) + 1 }
    }

    /** Releases a bounded reader and retries an eviction that was deferred while the captured pool was in use. */
    private suspend fun endRead(database: MeshtasticDatabase) {
        val retryEviction = writerTrackerMutex.withLock {
            val remaining = (activeReaders[database] ?: 1) - 1
            if (remaining <= 0) {
                activeReaders.remove(database)
            } else {
                activeReaders[database] = remaining
            }
            !hasActiveDatabaseAccessLocked(database) && deferredEvictions.remove(database)
        }
        if (retryEviction && lifecycleState == LifecycleState.OPEN) {
            launchManagerWork(dispatchers.io) { enforceCacheLimit() }
        }
    }

    /** Caller must hold [writerTrackerMutex]. */
    private fun hasActiveDatabaseAccessLocked(database: MeshtasticDatabase): Boolean =
        (activeWriters[database] ?: 0) > 0 || (activeReaders[database] ?: 0) > 0

    /**
     * Atomically snapshots the canonical active DB (held by [_currentDb], which initializes lazily to the default DB)
     * and registers a writer against it.
     *
     * If an association attempt is in flight, the writer-admission gate is armed. The caller snapshots that gate under
     * [writerTrackerMutex], awaits it outside the lock, then retries admission from the beginning. Selecting the active
     * database and registering the writer happen in the same critical section, so an association cannot arm its gate
     * between those operations. This guarantees a new `withDb` never writes to a DB that is being retired, nor lands on
     * `dest` before its data exists.
     */
    private data class AdmittedDatabase(
        val database: MeshtasticDatabase,
        val name: String,
        /** Containment lane of [database]; see [poolLanes]. */
        val lane: CoroutineDispatcher,
    )

    /**
     * Reports whether [database] is still inside its quarantine, lifting the entry once the window has passed.
     *
     * The expiry is evaluated here rather than against the recovery budget itself because this runs under
     * [writerTrackerMutex] while the budget deques are guarded by [mutex], and the established lock order is [mutex]
     * then [writerTrackerMutex]. Reading the budget from here would invert it. Both are keyed to
     * [POOL_RECOVERY_WINDOW_MS], so the quarantine lifts exactly when a replacement becomes permissible again.
     *
     * Caller must hold [writerTrackerMutex].
     */
    private fun isQuarantinedLocked(database: MeshtasticDatabase): Boolean {
        val quarantinedAt = unrecoverablePools[database] ?: return false
        val expired = recoveryNowMillis() - quarantinedAt >= POOL_RECOVERY_WINDOW_MS
        if (expired) {
            unrecoverablePools.remove(database)
            Logger.i {
                "Lifted the wedged-pool quarantine after ${POOL_RECOVERY_WINDOW_MS}ms; admitting one operation to " +
                    "drive a replacement"
            }
        }
        return !expired
    }

    private suspend fun beginWrite(): AdmittedDatabase {
        while (true) {
            var admitted: AdmittedDatabase? = null
            val gate = writerTrackerMutex.withLock {
                checkOpen()
                val pendingGate = writerGate
                if (pendingGate == null) {
                    val db = _currentDb.value
                    if (isQuarantinedLocked(db)) {
                        throw DatabaseOperationTimeoutException(
                            "database pool is wedged and its replacement budget is spent; refusing to start " +
                                "another operation that cannot finish",
                        )
                    }
                    activeWriters[db] = (activeWriters[db] ?: 0) + 1
                    admitted =
                        AdmittedDatabase(
                            database = db,
                            name = currentDbName,
                            lane = poolLanes.getOrPut(db) { createPoolLane() },
                        )
                }
                pendingGate
            }
            admitted?.let {
                return it
            }
            val pendingGate = checkNotNull(gate) { "Writer admission produced neither a database nor a gate" }
            val released =
                withTimeoutOrNull(WRITER_GATE_TIMEOUT_MS) {
                    pendingGate.await()
                    true
                }
            checkNotNull(released) {
                "Timed out waiting ${WRITER_GATE_TIMEOUT_MS}ms for database writer admission gate"
            }
        }
    }

    /** Deregisters a writer and releases any merge waiting for [db] to quiesce. Cancellation-safe (see call site). */
    private suspend fun endWrite(db: MeshtasticDatabase) {
        val retryEviction = writerTrackerMutex.withLock {
            val remaining = (activeWriters[db] ?: 1) - 1
            val drained = remaining <= 0
            if (drained) {
                activeWriters.remove(db)
                drainWaiters.remove(db)?.forEach { it.complete(Unit) }
            } else {
                activeWriters[db] = remaining
            }
            if (activeWriters.isEmpty()) shutdownWriterDrain?.complete(Unit)
            !hasActiveDatabaseAccessLocked(db) && deferredEvictions.remove(db)
        }
        if (retryEviction && lifecycleState == LifecycleState.OPEN) {
            launchManagerWork(dispatchers.io) { enforceCacheLimit() }
        }
    }

    /**
     * Folds [source] into [dest]. Override in tests to inject merge failures. Production delegates to
     * [DatabaseMerger.merge]; the merge runs in a single transaction so a crash rolls back cleanly and the destination
     * is never left half-merged.
     */
    protected open suspend fun mergeDatabases(
        source: MeshtasticDatabase,
        dest: MeshtasticDatabase,
        sourceName: String,
        isAssociationActive: () -> Boolean,
    ) {
        DatabaseMerger.merge(source, dest, sourceName, isAssociationActive)
    }

    /**
     * Test-only snapshot of the writer tracker: total live writers and total pending drain waiters. Both are zero once
     * every association attempt has released its gate and drained its source — a non-zero pair after a quiescent period
     * indicates a leaked writer or waiter.
     */
    internal suspend fun debugWriterCounts(): Pair<Int, Int> = writerTrackerMutex.withLock {
        activeWriters.values.sum() to drainWaiters.values.sumOf { it.size }
    }

    internal suspend fun debugReaderCount(database: MeshtasticDatabase? = null): Int = writerTrackerMutex.withLock {
        if (database == null) activeReaders.values.sum() else activeReaders[database] ?: 0
    }

    internal suspend fun debugEnforceCacheLimit() = enforceCacheLimit()

    /** Test-only visibility for asserting an association did not leak writer admission. */
    internal suspend fun debugWriterGateArmed(): Boolean = writerTrackerMutex.withLock { writerGate != null }

    /** Test-only visibility for cancellation-atomic pending-route recovery assertions. */
    internal suspend fun debugIsLogicallyRetired(dbName: String): Boolean = mutex.withLock {
        dbName in logicallyRetired
    }

    /** Test-only visibility for deterministic shutdown assertions. */
    internal fun debugAcceptingWrites(): Boolean = lifecycleState == LifecycleState.OPEN

    /** Test-only seam: begins a ready-address switch generation without scheduling a database switch. */
    internal suspend fun debugBeginReadySwitch(): Long = writerTrackerMutex.withLock { beginReadySwitchLocked() }

    /** Test-only seam: records a ready-address switch completion or failure independently of switch scheduling. */
    internal suspend fun debugFinishReadySwitch(generation: Long, address: String?, failed: Boolean) {
        writerTrackerMutex.withLock {
            if (failed) {
                failReadySwitchLocked(generation, started = true)
            } else {
                completeReadySwitchLocked(generation, address)
            }
        }
    }

    /**
     * Suspends until every writer that captured [db] before this call has finished, so a merge never snapshots [db]
     * while a write is still in flight (and then loses it when [db] is retired). Bounded by [WRITER_DRAIN_TIMEOUT_MS]
     * so a wedged writer can't pin the merge — and [mutex] — forever.
     *
     * Returns `true` if all writers drained (or none were active), `false` on timeout. The caller must abort the merge
     * and roll the active DB back to source on `false`.
     *
     * The waiter is removed in a [finally] block on every exit path — success, timeout, and external cancellation — so
     * a stale [CompletableDeferred] never leaks into [drainWaiters]. The cleanup runs under [NonCancellable] so
     * cancellation during cleanup doesn't skip the removal.
     */
    @Suppress("ReturnCount")
    private suspend fun drainWriters(db: MeshtasticDatabase, dbName: String): Boolean {
        val waiter = writerTrackerMutex.withLock {
            if ((activeWriters[db] ?: 0) == 0) return true
            CompletableDeferred<Unit>().also { drainWaiters.getOrPut(db) { mutableListOf() }.add(it) }
        }
        try {
            val drained = withTimeoutOrNull(WRITER_DRAIN_TIMEOUT_MS) { waiter.await() }
            if (drained == null) {
                Logger.w { "Timed out draining writers on ${anonymizeDbName(dbName)} before merge" }
                return false
            }
            return true
        } finally {
            // Remove our waiter on every exit path. On success, endWrite may have already removed the
            // entire list — the removal is idempotent. On timeout or cancellation, the waiter is still
            // registered and must be cleaned up so a late endWrite doesn't complete a dead deferred.
            withContext(NonCancellable) {
                writerTrackerMutex.withLock {
                    val list = drainWaiters[db]
                    if (list != null) {
                        list.remove(waiter)
                        if (list.isEmpty()) drainWaiters.remove(db)
                    }
                }
            }
        }
    }

    /**
     * Rethrows a failed [withDb] execution without replaying the callback. Pool replacement happens only when a block
     * is abandoned after its deadline (see [abandonWedgedDbBlock]), never because of the failure's message.
     */
    @Suppress("ReturnCount", "ThrowsCount", "TooGenericExceptionCaught", "CyclomaticComplexMethod")
    private fun handleDbBlockFailure(admission: AdmittedDatabase, failure: Throwable): Nothing {
        val db = admission.database
        if (failure is CancellationException) {
            // The execution coroutine was cancelled from outside this call — only manager shutdown does that. The
            // caller itself is still active (its own cancellation surfaces from join), so do not impersonate it.
            throw IllegalStateException("withDb work was cancelled before completing", failure)
        }
        val e = failure as? Exception ?: throw failure
        // Shutdown in progress: do not touch _currentDb (its getter calls checkOpen()) nor attempt a reopen that
        // would build a pool. Propagate the original failure with its message intact.
        if (lifecycleState != LifecycleState.OPEN) throw e
        val currentDb = _currentDb.value
        if (currentDb !== db && isDbClosedException(e)) {
            Logger.w {
                "withDb: database closed during switch (${e.message}); callback will not be replayed automatically"
            }
            throw e
        }

        throw e
    }

    /**
     * Runs one bounded DB-critical block under the caller's own writer admission, preserved through cancellation.
     *
     * Unlike [withDb] this has no lane and no wait bound: the only caller is manager-owned search-index backfill, which
     * runs in a cancellable manager job and can legitimately take much longer than [WITH_DB_TIMEOUT_MS].
     */
    private suspend fun <T> runCancellableDbBlock(db: MeshtasticDatabase, block: suspend (MeshtasticDatabase) -> T): T {
        currentCoroutineContext().ensureActive()
        val result = withContext(NonCancellable) { block(db) }
        currentCoroutineContext().ensureActive()
        return result
    }

    internal companion object {
        private const val BACKFILL_COLD_START_DELAY_MS = 2_000L
        private const val WITH_DB_SLOW_OPERATION_MS = 1_000L

        /**
         * Upper bound on the lane wait plus the callback itself. Writer admission is bounded separately by
         * [WRITER_GATE_TIMEOUT_MS] and runs before this deadline starts, so a call blocked behind an association can
         * take the sum of the two. Generous enough that no legitimate one-shot write reaches it, and short enough that
         * a pool wedge surfaces as a failure with recovery instead of a hang.
         */
        internal const val WITH_DB_TIMEOUT_MS = 30_000L

        /**
         * Upper bound on how long a merge waits for in-flight writers on the source DB to drain (see [drainWriters]).
         */
        private const val WRITER_DRAIN_TIMEOUT_MS = 5_000L
        private const val WRITER_GATE_TIMEOUT_MS = 30_000L
        val DB_TERMS = listOf("pool", "database", "connection", "sqlite")

        private const val SQLITE_BUSY_PHRASE = "database is locked"

        fun isDbClosedException(e: Exception): Boolean = generateSequence<Throwable>(e) { it.cause }
            .any { throwable ->
                val msg = throwable.message?.lowercase() ?: return@any false
                val hasDbContext = DB_TERMS.any { it in msg }
                ("closed" in msg && hasDbContext) || SQLITE_BUSY_PHRASE in msg || "sqlite_busy" in msg
            }

        private const val SQLITE_CORRUPT = 11
        private const val SQLITE_NOTADB = 26
        private const val SQLITE_CORRUPT_SEQUENCE = 523

        /** Infix of a corrupt database file moved aside; such files are never device databases. */
        private const val CORRUPT_ASIDE_MARKER = ".corrupt-"

        /** Suffix of the [markCorruptForNextOpen] marker; it carries [CORRUPT_ASIDE_MARKER] so listings skip it. */
        private const val CORRUPT_PENDING_SUFFIX = "${CORRUPT_ASIDE_MARKER}pending"

        /**
         * A main database file in the database directory, so each database appears once. Everything kept beside one
         * adds a `-` or `.` suffix to its name: Room's sidecars, a lock file, a staged restore, a file moved aside.
         */
        fun isDatabaseFileName(name: String): Boolean =
            name.startsWith(DatabaseConstants.DB_PREFIX) && name.removeSuffix(".db").none { it == '.' || it == '-' }

        /**
         * A damaged or non-SQLite file. Matches codes exactly, so `SQLITE_CORRUPT_VTAB` (267) and
         * `SQLITE_CORRUPT_INDEX` (779), which an FTS rebuild or `REINDEX` heals, never count.
         */
        fun isDbCorruptException(e: Throwable): Boolean =
            sqliteErrorCodes(e).any { it in setOf(SQLITE_CORRUPT, SQLITE_NOTADB, SQLITE_CORRUPT_SEQUENCE) }

        private fun isDbLockedException(e: Throwable): Boolean =
            e.message?.contains(SQLITE_BUSY_PHRASE, ignoreCase = true) == true
    }

    /**
     * Returns true if a database exists for the given device address. Android Room stores DB files without an
     * extension; JVM/iOS append `.db`. We check both to stay platform-agnostic.
     */
    override val localNodeNums: Flow<Map<String, Int>> = datastore.data.map(::localNodeNumsFrom).distinctUntilChanged()

    override fun hasDatabaseFor(address: String?): Boolean {
        if (address.isNullOrBlank() || address == "n") return false
        val dbName = buildDbName(address)
        return dbFileExists(dbName)
    }

    private fun dbFileExists(dbName: String): Boolean {
        val dir = databaseDirectory()
        val fs = getFileSystem()
        return fs.exists(dir.resolve(dbName)) || fs.exists(dir.resolve("$dbName.db"))
    }

    private fun dbFileMetadataMillis(dbName: String): Long? {
        val dir = databaseDirectory()
        val fs = getFileSystem()
        return fs.metadataOrNull(dir.resolve(dbName))?.lastModifiedAtMillis
            ?: fs.metadataOrNull(dir.resolve("$dbName.db"))?.lastModifiedAtMillis
    }

    private fun markLastUsed(dbName: String) {
        launchManagerWork { datastore.edit { it[lastUsedKey(dbName)] = nowMillis } }
    }

    private suspend fun lastUsed(dbName: String): Long {
        val key = lastUsedKey(dbName)
        val v = datastore.data.first()[key] ?: 0L
        return if (v == 0L) {
            dbFileMetadataMillis(dbName) ?: 0L
        } else {
            v
        }
    }

    protected open fun listExistingDbNames(): List<String> {
        val dir = databaseDirectory()
        val fs = getFileSystem()
        if (!fs.exists(dir)) return emptyList()

        return fs.list(dir)
            .asSequence()
            .map { it.name }
            .filter(::isDatabaseFileName)
            .map { it.removeSuffix(".db") }
            .distinct()
            .toList()
    }

    /**
     * Device-specific DB names, excluding retired/detached/legacy/default pools. Must be called while holding [mutex].
     * A detached pool is still live for a consumer of an earlier [currentDb] emission, so its files must remain
     * protected until orderly shutdown.
     */
    private fun deviceDbNamesLocked(): List<String> {
        val detachedDbNames = detachedDatabases.mapTo(mutableSetOf()) { it.dbName }
        return listExistingDbNames().filterNot {
            it in logicallyRetired ||
                it in detachedDbNames ||
                it == DatabaseConstants.LEGACY_DB_NAME ||
                it == DatabaseConstants.DEFAULT_DB_NAME
        }
    }

    override suspend fun cachedDeviceDbCount(): Int = withManagerOperation {
        withContext(dispatchers.io) { mutex.withLock { deviceDbNamesLocked().size } }
    }

    /**
     * Holds [mutex] for one database at a time, so a switch, merge or eviction never meets a file opened here. Each of
     * those waits meanwhile, for as long as that database takes to open, migrate and run [block].
     */
    override suspend fun withEachOtherDb(block: suspend (MeshtasticDatabase) -> Unit): Boolean =
        withContext(dispatchers.io) {
            val names = withManagerOperation { mutex.withLock { otherDbNamesLocked() } }
            names
                .map { name ->
                    withManagerOperation {
                        mutex.withLock {
                            // The database can have been selected or evicted since it was listed.
                            when {
                                name !in otherDbNamesLocked() -> name !in listExistingDbNames()
                                name !in dbCache && detachedDatabases.any { it.dbName == name } -> false
                                else -> useOtherDatabase(name, block)
                            }
                        }
                    }
                }
                .all { it }
        }

    /**
     * Stored databases [withEachOtherDb] is for. A retired one is deleted at the next start, and a corrupt one is moved
     * aside when next selected.
     */
    private fun otherDbNamesLocked(): List<String> = listExistingDbNames().filterNot { name ->
        name == currentDbName ||
            name == DatabaseConstants.LEGACY_DB_NAME ||
            name in logicallyRetired ||
            isMarkedCorrupt(name)
    }

    /**
     * Runs [block] on [dbName], closing it afterwards when nothing else had it open, and returns whether it finished.
     * Caller holds [mutex]. A detached pool without a replacement still holds its file open, so it is never passed
     * here.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun useOtherDatabase(dbName: String, block: suspend (MeshtasticDatabase) -> Unit): Boolean = try {
        val isOpen = dbName in dbCache || dbName == DatabaseConstants.DEFAULT_DB_NAME
        val database = if (isOpen) getOrOpenDatabase(dbName) else newDatabase(dbName)
        try {
            val timeoutMillis = withDbTimeoutMillis
            val finished =
                if (timeoutMillis <= 0) block(database) else withTimeoutOrNull(timeoutMillis) { block(database) }
            if (finished == null) Logger.w { "Timed out working on ${anonymizeDbName(dbName)}" }
            finished != null
        } finally {
            if (!isOpen) withContext(NonCancellable) { closeUnpublishedDatabase(dbName, database) }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Logger.w(failure) { "Skipped ${anonymizeDbName(dbName)}" }
        // No later try reads a damaged file either; it is moved aside when next selected.
        isDbCorruptException(failure)
    }

    private suspend fun enforceCacheLimit() = withManagerOperation {
        mutex.withLock {
            // Deferred enforcement can wait behind a later switch. Resolve the protected name under the same mutex
            // that publishes currentDbName so the active database at execution time can never become an LRU victim.
            val activeDbName = currentDbName
            val limit = getCurrentCacheLimit()
            val pendingRouteNames = pendingRouteDbNames(datastore.data.first())
            // Only enforce the limit over device-specific DBs.
            val deviceDbs = deviceDbNamesLocked()

            if (deviceDbs.size <= limit) return@withLock
            val usageSnapshot = deviceDbs.associateWith { lastUsed(it) }
            // A pending destination can be the only merged copy and its merge marker is the proof needed to repair
            // the route after a crash. Keep both route endpoints until address-scoped recovery finalizes or clears it.
            val victims =
                selectEvictionVictims(
                    dbNames = deviceDbs,
                    activeDbName = activeDbName,
                    limit = limit,
                    lastUsedMsByDb = usageSnapshot,
                    protectedDbNames = pendingRouteNames,
                )
            val evictableVictims = writerTrackerMutex.withLock {
                victims.filter { name ->
                    val cached = dbCache[name]
                    if (cached != null && hasActiveDatabaseAccessLocked(cached)) {
                        deferredEvictions.add(cached)
                        false
                    } else {
                        true
                    }
                }
            }

            evictableVictims.forEach { name ->
                try {
                    closeCachedDatabase(name)
                    deleteDatabaseFilesAndMark(name)
                    datastore.edit { it.remove(lastUsedKey(name)) }
                    Logger.i { "Evicted cached DB ${anonymizeDbName(name)}" }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                    Logger.w(failure) { "Failed to evict database ${anonymizeDbName(name)}" }
                }
            }
        }
    }

    private suspend fun cleanupLegacyDbIfNeeded(activeDbName: String) = withManagerOperation {
        mutex.withLock {
            val cleaned = datastore.data.first()[legacyCleanedKey] ?: false
            if (cleaned) return@withLock

            val legacy = DatabaseConstants.LEGACY_DB_NAME
            if (legacy == activeDbName) {
                datastore.edit { it[legacyCleanedKey] = true }
                return@withLock
            }

            if (dbFileExists(legacy)) {
                try {
                    closeCachedDatabase(legacy)
                    deleteDatabaseFilesAndMark(legacy)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
                    Logger.w(failure) { "Failed to delete legacy database ${anonymizeDbName(legacy)}" }
                    return@withLock
                }
                Logger.i { "Deleted legacy DB ${anonymizeDbName(legacy)}" }
            }
            datastore.edit { it[legacyCleanedKey] = true }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun scheduleSearchIndexBackfill(dbName: String, db: MeshtasticDatabase, shouldDelayBackfill: Boolean) {
        backfillJob?.cancel()
        backfillJob =
            launchManagerWork(dispatchers.io) {
                try {
                    if (shouldDelayBackfill) delay(BACKFILL_COLD_START_DELAY_MS)
                    if (_currentDb.value !== db) return@launchManagerWork
                    backfillSearchIndexIfNeeded(db)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(e) { "Failed to backfill search index for ${anonymizeDbName(dbName)}" }
                }
            }
    }

    /**
     * Backfills [Packet.messageText] for existing text-message packets that predate the FTS5 schema, then rebuilds the
     * FTS index so search covers historical messages. The text is decoded in Kotlin from each packet's payload (see
     * [PacketDao.backfillMessageTexts]); it cannot be read in SQL because the message body is stored as serialized
     * `bytes`, not a `text` JSON field.
     */
    internal suspend fun backfillSearchIndexIfNeeded(scheduledDb: MeshtasticDatabase) {
        val admission = beginWrite()
        val admittedDb = admission.database
        try {
            if (admittedDb !== scheduledDb) return
            runCancellableDbBlock(admittedDb) { performSearchIndexBackfill(it) }
        } finally {
            withContext(NonCancellable) { endWrite(admittedDb) }
        }
    }

    /** Performs count, message-text backfill, and FTS rebuild while caller holds one writer admission. */
    protected open suspend fun performSearchIndexBackfill(db: MeshtasticDatabase) {
        if (db.packetDao().countPacketsNeedingBackfill() == 0) return
        val count = db.packetDao().backfillMessageTexts()
        if (count > 0) {
            Logger.i { "Backfilled $count messages for FTS search index" }
            db.packetDao().rebuildFtsIndex()
            Logger.i { "FTS search index rebuild complete" }
        }
    }

    /** Platform file removal seam used by orderly retirement and test fixtures. */
    protected open fun deleteDatabaseFiles(dbName: String) = deleteDatabase(dbName)

    /**
     * Removes a database's files and invalidates state describing that backing storage only after the main database
     * file is gone. Platforms do not all report a failed delete (JVM `File.delete()` returns false without throwing),
     * so the cross-platform existence check after deletion is the removal proof. Once removal is proven, the storage
     * identity retires before fallible corrupt-marker and staged-restore cleanup, so a failed cleanup cannot leave a
     * recreated database aliasing the deleted storage; a marker or staged restore beside a retained database stays
     * while the database does.
     */
    private fun deleteDatabaseFilesAndMark(dbName: String) {
        deleteDatabaseFiles(dbName)
        val dbFile = databaseFileFor(dbName)
        if (!getFileSystem().exists(dbFile)) {
            forgetStorageIdentity(dbName)
            forgetCorruption(dbName)
            getFileSystem().delete(DatabaseBackup.stagedPath(dbFile), mustExist = false)
        }
    }

    /**
     * Establishes an orderly shutdown boundary: rejects new work, bounds manager-job cancellation, admitted
     * manager-operation draining, and admitted-writer draining, waits for the last serialized switch/association to
     * finalize, then closes every manager-owned Room instance. If a cancelled child, admitted operation, writer, or
     * pool close cannot finish successfully, ownership is retained and physical cleanup is skipped so a later [close]
     * call can retry without losing track of live resources. Retried attempts may call Room's idempotent `close()`
     * again for pools that completed during an earlier partial attempt.
     */
    @Suppress("CyclomaticComplexMethod", "LongMethod", "TooGenericExceptionCaught")
    suspend fun close() = withContext(NonCancellable) {
        closeMutex.withLock closeAttempt@{
            var operationsDrain: CompletableDeferred<Unit>? = null
            var writerDrain: CompletableDeferred<Unit>? = null
            var jobsDrain: CompletableDeferred<Unit>? = null
            var closedSuccessfully = false

            val shouldClose = writerTrackerMutex.withLock {
                when (lifecycleState) {
                    LifecycleState.CLOSED -> false

                    LifecycleState.OPEN,
                    LifecycleState.CLOSING,
                    -> {
                        lifecycleState = LifecycleState.CLOSING
                        _readyAddress.value = null
                        operationsDrain =
                            if (activeManagerOperations.isNotEmpty()) {
                                CompletableDeferred<Unit>().also { managerOperationDrain = it }
                            } else {
                                managerOperationDrain = null
                                null
                            }
                        writerDrain =
                            if (activeWriters.isNotEmpty()) {
                                CompletableDeferred<Unit>().also { shutdownWriterDrain = it }
                            } else {
                                shutdownWriterDrain = null
                                null
                            }
                        true
                    }
                }
            }
            if (!shouldClose) return@closeAttempt

            val managerJobs =
                synchronized(managerJobLock) {
                    val jobs = activeManagerJobs.toList()
                    jobsDrain =
                        if (jobs.isNotEmpty()) {
                            CompletableDeferred<Unit>().also { managerJobDrain = it }
                        } else {
                            managerJobDrain = null
                            null
                        }
                    jobs
                }

            try {
                // Manager-owned cleanup jobs hold manager-operation tokens. Publish cancellation before waiting for
                // those operations so cancellable I/O can unwind instead of forcing every close attempt to time
                // out.
                managerJobs.forEach { it.cancel() }

                // Bound-wait for already-admitted manager operations before acquiring [mutex]. New work is rejected
                // while CLOSING, and a timed-out attempt leaves ownership intact so a later close() can retry.
                val operationsDrained =
                    operationsDrain?.let { drain ->
                        // The drain timeout measures real time; on an injected test dispatcher it would expire at
                        // once.
                        @Suppress("InjectDispatcher")
                        val completedBeforeTimeout =
                            withContext(Dispatchers.Default) {
                                withTimeoutOrNull(WRITER_DRAIN_TIMEOUT_MS) {
                                    drain.await()
                                    true
                                } ?: false
                            }
                        completedBeforeTimeout || writerTrackerMutex.withLock { activeManagerOperations.isEmpty() }
                    } ?: true
                if (!operationsDrained) {
                    Logger.w {
                        "Database shutdown timed out waiting for in-flight manager operations; retaining owned pools " +
                            "for a later close retry"
                    }
                    return@closeAttempt
                }

                val managerJobsStopped =
                    jobsDrain?.let { withTimeoutOrNull(WRITER_DRAIN_TIMEOUT_MS) { it.await() } != null } ?: true
                if (!managerJobsStopped) {
                    Logger.w {
                        "Timed out stopping database manager jobs; retaining owned pools for a later close retry"
                    }
                    return@closeAttempt
                }

                val writersDrained =
                    writerDrain?.let { withTimeoutOrNull(WRITER_DRAIN_TIMEOUT_MS) { it.await() } != null } ?: true
                if (!writersDrained) {
                    Logger.w {
                        "Database shutdown could not prove every writer stopped; retaining owned pools for a later " +
                            "close retry"
                    }
                    return@closeAttempt
                }

                // Snapshot ownership without transferring it yet. A failed pool close must leave every instance and
                // retirement intent reachable by a later close() attempt.
                val snapshot = mutex.withLock {
                    val databases = mutableListOf<ShutdownDatabase>()
                    fun addDistinct(dbName: String, database: MeshtasticDatabase?) {
                        if (database == null) return
                        val existing = databases.firstOrNull { it.database === database }
                        if (existing == null) {
                            databases.add(ShutdownDatabase(database, mutableSetOf(dbName)))
                        } else {
                            existing.dbNames.add(dbName)
                        }
                    }

                    dbCache.forEach { (dbName, database) -> addDistinct(dbName, database) }
                    detachedDatabases.forEach { addDistinct(it.dbName, it.database) }
                    synchronized(initializationLock) {
                        addDistinct(DatabaseConstants.DEFAULT_DB_NAME, initializedDefaultDb)
                        addDistinct(currentDbName, currentDbState?.value)
                    }

                    val persistedRetiredNames =
                        try {
                            datastore.data.first()[retiredDbNamesKey].orEmpty()
                        } catch (failure: Throwable) {
                            Logger.w(failure) {
                                "Failed to read persisted database retirements during shutdown"
                            }
                            emptySet()
                        }
                    ShutdownSnapshot(databases, (logicallyRetired + persistedRetiredNames).toList())
                }

                // All tracked work has stopped. The remaining scope-owned collector does not touch Room; cancel it
                // before closing pools, but keep ownership maps intact until every close succeeds.
                managerScope.coroutineContext[Job]?.cancel()
                backfillJob = null

                val failedCloseNames = mutableSetOf<String>()
                snapshot.databases.forEach { owned ->
                    runCatching { closeDatabase(owned.database) }
                        .onFailure {
                            failedCloseNames += owned.dbNames
                            Logger.w(it) { "Failed to close database during shutdown" }
                        }
                }
                if (failedCloseNames.isNotEmpty()) {
                    Logger.w {
                        "Database shutdown retained ${failedCloseNames.size} pool name(s) after close failure; " +
                            "a later close() will retry"
                    }
                    return@closeAttempt
                }

                // Under mutex, like markCorruptForNextOpen, so a marker write cannot recreate a sidecar retirement
                // just cleared and move a later database on that name aside.
                mutex.withLock { snapshot.retiredNames.forEach { physicallyRetireDatabase(it) } }

                // Only now transfer ownership and publish the terminal state. No admitted work can add another pool
                // because the manager has remained CLOSING throughout this attempt.
                mutex.withLock {
                    dbCache.clear()
                    detachedDatabases.clear()
                    logicallyRetired.clear()
                    synchronized(initializationLock) {
                        initializedDefaultDb = null
                        currentDbState = null
                    }
                }
                writerTrackerMutex.withLock {
                    lifecycleState = LifecycleState.CLOSED
                    deferredEvictions.clear()
                    drainWaiters.clear()
                    activeWriters.clear()
                    activeReaders.clear()
                    poolLanes.clear()
                    unrecoverablePools.clear()
                    activeManagerOperations.clear()
                    writerGate?.completeExceptionally(IllegalStateException("DatabaseManager is closing or closed"))
                    writerGate = null
                }
                closedSuccessfully = true
            } finally {
                synchronized(managerJobLock) {
                    if (managerJobDrain === jobsDrain) managerJobDrain = null
                    if (closedSuccessfully) activeManagerJobs.clear()
                }
                writerTrackerMutex.withLock {
                    if (managerOperationDrain === operationsDrain) managerOperationDrain = null
                    if (shutdownWriterDrain === writerDrain) shutdownWriterDrain = null
                }
            }
        }
    }
}

/**
 * A bounded one-shot database operation did not finish within its deadline and was abandoned, never replayed.
 *
 * Room's connection pool retries a failed acquisition indefinitely instead of throwing, so a leaked permit surfaces as
 * a callback that never returns. This is the deadline that turns that silent hang into a failure the caller can react
 * to; the active pool is reopened so subsequent operations proceed.
 */
class DatabaseOperationTimeoutException(message: String) : IllegalStateException(message)

/** Monotonic marks for one [DatabaseManager.withDb] call; the lane coroutine writes them, the caller reads them. */
private class DbCallTiming {
    val queued: TimeSource.Monotonic.ValueTimeMark = TimeSource.Monotonic.markNow()

    @Volatile var started: TimeSource.Monotonic.ValueTimeMark? = null

    @Volatile var finished: TimeSource.Monotonic.ValueTimeMark? = null
}
