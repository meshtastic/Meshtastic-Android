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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.MeshLogRetention
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Prunes the mesh log to the persisted retention policy. Android runs [runOnce] from `MeshLogCleanupWorker` on
 * WorkManager's hourly schedule; desktop and web have no WorkManager and run [runHourly] for as long as the app is
 * open.
 */
@SingleIn(AppScope::class)
@Inject
class MeshLogCleanup(private val meshLogRepository: MeshLogRepository, private val meshLogPrefs: MeshLogPrefs) {

    /** One pass under the persisted policy. Failures propagate so each scheduler reports them its own way. */
    suspend fun runOnce() {
        val policy = meshLogPrefs.awaitCleanupPolicy()
        val retentionWindow = MeshLogRetention.windowOrNull(policy.retentionDays)
        policy.unfinishedClearUpTo?.let { meshLogRepository.finishClear(it) }
        if (!policy.loggingEnabled) {
            // Another radio's log can still hold rows: older versions cleared only the one open when logging was turned
            // off. Not after finishing a clear, which can outlast logging being turned on again.
            if (policy.unfinishedClearUpTo == null) meshLogRepository.deleteAll()
        } else if (retentionWindow == null) {
            logger.i { "Skipping cleanup because retention is set to never delete" }
        } else {
            logger.d { "Cleaning logs older than $retentionWindow" }
            meshLogRepository.deleteLogsOlderThan(policy.retentionDays)
            logger.i { "Successfully cleaned old MeshLog entries" }
        }
    }

    /** [runOnce] as a scheduled job: a failure is logged and reported, cancellation still propagates. */
    @Suppress("TooGenericExceptionCaught")
    suspend fun runAsWork(): WorkOutcome = try {
        runOnce()
        WorkOutcome.Success
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.e(e) { "Failed to clean MeshLog entries" }
        WorkOutcome.Failure
    }

    /**
     * Runs [runOnce] [FIRST_RUN_DELAY] after it is called and every [INTERVAL] after that, until the calling coroutine
     * is cancelled. A failed pass is logged and the next one still runs, as WorkManager runs the next period after a
     * failed one.
     */
    suspend fun runHourly(): Nothing {
        delay(FIRST_RUN_DELAY)
        while (true) {
            safeCatching { runOnce() }.onFailure { logger.e(it) { "Failed to clean MeshLog entries" } }
            delay(INTERVAL)
        }
    }

    companion object {
        /** Keeps the first pass clear of the startup database switch and radio handshake. */
        val FIRST_RUN_DELAY = 1.minutes

        val INTERVAL = 1.hours

        private val logger = Logger.withTag("MeshLogCleanup")
    }
}
