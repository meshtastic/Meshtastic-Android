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
package org.meshtastic.core.service.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import org.meshtastic.core.service.MeshLogCleanup

@AssistedInject
class MeshLogCleanupWorker(
    appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val meshLogCleanup: MeshLogCleanup,
) : CoroutineWorker(appContext, workerParams) {

    @WorkerKey(MeshLogCleanupWorker::class)
    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @AssistedFactory
    abstract class Factory : MetroWorkerFactory.WorkerInstanceFactory<MeshLogCleanupWorker>

    @Suppress("TooGenericExceptionCaught")
    override suspend fun doWork(): Result = try {
        meshLogCleanup.runOnce()
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logger.e(e) { "Failed to clean MeshLog entries" }
        Result.failure()
    }

    companion object {
        const val WORK_NAME = "meshlog_cleanup_worker"
    }

    private val logger = Logger.withTag(WORK_NAME)
}
