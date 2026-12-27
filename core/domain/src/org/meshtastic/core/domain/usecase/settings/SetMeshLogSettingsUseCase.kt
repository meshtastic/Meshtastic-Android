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
package org.meshtastic.core.domain.usecase.settings

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRepository
import kotlin.time.Duration.Companion.seconds

/**
 * Use case for managing mesh log settings.
 *
 * The deletes run on [applicationScope], not the caller's scope: a retention prune deletes in batches and stops at
 * cancellation, so closing the screen that asked for it must not cut the pass short.
 */
@SingleIn(AppScope::class)
@Inject
open class SetMeshLogSettingsUseCase(
    private val meshLogRepository: MeshLogRepository,
    private val meshLogPrefs: MeshLogPrefs,
    private val applicationScope: ApplicationCoroutineScope,
) {
    /**
     * Sets the retention period for mesh logs, turns logging on, and prunes to the period in the background.
     *
     * @param days The number of days to retain logs.
     */
    fun setRetentionDays(days: Int) {
        val clamped = days.coerceIn(MeshLogPrefs.MIN_RETENTION_DAYS, MeshLogPrefs.MAX_RETENTION_DAYS)
        meshLogPrefs.setRetentionDays(clamped)
        meshLogPrefs.setLoggingEnabled(true)
        launchDeletion("prune to the new retention") { meshLogRepository.deleteLogsOlderThan(clamped) }
    }

    /** Turns mesh logging off and clears the stored logs of every radio in the background. */
    fun turnLoggingOff() {
        meshLogPrefs.setLoggingEnabled(false)
        launchDeletion("clear the disabled log") {
            // The setter returns before the preference changes; a packet logged in between would outlive the clear.
            withTimeoutOrNull(PREFERENCE_WRITE_TIMEOUT) { meshLogPrefs.loggingEnabled.first { !it } }
                ?: Logger.w { "Clearing the mesh log before its preference reads disabled" }
            meshLogRepository.deleteAllOfEveryRadio()
        }
    }

    /** Clears the stored logs of every radio in the background. Logging stays as it is. */
    fun clearLogs() = launchDeletion("clear the logs") {
        safeCatching { meshLogPrefs.requestClear() }
            .onFailure { Logger.w(it) { "Clearing the logs without storing the request first" } }
        meshLogRepository.deleteAllOfEveryRadio()
    }

    private fun launchDeletion(action: String, block: suspend () -> Unit) {
        applicationScope.launch {
            safeCatching { block() }.onFailure { Logger.e(it) { "Mesh log settings failed to $action" } }
        }
    }

    private companion object {
        /** The log is cleared even when the preference write fails. */
        val PREFERENCE_WRITE_TIMEOUT = 5.seconds
    }
}
