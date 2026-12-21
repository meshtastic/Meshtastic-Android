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
package org.meshtastic.feature.cinema.catalog

import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.network.HttpClientDefaults
import kotlin.concurrent.Volatile

/** A download that is running or has stopped. */
sealed interface CinemaDownload {
    /** [done] of [total] bytes so far. */
    data class Running(val done: Long, val total: Long) : CinemaDownload

    /** Stopped for [reason]; nothing of it is kept. */
    data class Failed(val reason: CinemaDownloadFailure) : CinemaDownload
}

/** A room's plan, and its download while it runs or after it failed, until it is started again or the room is ready. */
data class CinemaRoomState(val plan: CinemaRoomPlan, val download: CinemaDownload? = null)

/**
 * The cinema rooms a release build offers: the manifest at [manifestUrl], falling back to the last one read, planned
 * against [disk] and [freeBytes], with downloads the user starts. Downloads run on [scope], not the caller's, so
 * closing a panel does not cancel one. Like offline maps, a download starts only when asked, on any network.
 */
class CinemaCatalog(
    private val http: HttpClient,
    private val disk: CinemaRoomDisk,
    private val manifestUrl: String,
    private val freeBytes: () -> Long,
    private val scope: CoroutineScope,
) {
    private val downloader = CinemaRoomDownloader(http, disk)

    @Volatile private var manifest: CinemaManifest? = null
    private val inUse = MutableStateFlow(emptySet<String>())
    private val jobs = MutableStateFlow(emptyMap<String, Job>())
    private val _rooms = MutableStateFlow(emptyList<CinemaRoomState>())

    /** Every room in the manifest, in its order; empty until a manifest has been read. */
    val rooms: StateFlow<List<CinemaRoomState>> = _rooms.asStateFlow()

    /** Reads the manifest, keeping the last good one when the network or the new file fails, and plans again. */
    suspend fun refresh() = withContext(ioDispatcher) {
        val remote = safeCatching { fetchManifest() }.onFailure { Logger.w(it) { "Cinema manifest fetch failed" } }
        val text = remote.getOrNull()
        val fresh = text?.let(::parseCinemaManifest)
        if (fresh != null) {
            // A full disk must not lose the manifest just read.
            safeCatching { disk.cacheManifest(text) }.onFailure { Logger.w(it) { "Cinema manifest not cached" } }
        }
        manifest = fresh ?: manifest ?: disk.cachedManifest()?.let(::parseCinemaManifest)
        replan()
    }

    /** Marks the rooms the environment is showing, which are never deleted or replaced. */
    fun setInUse(ids: Set<String>) {
        inUse.value = ids
        replan()
    }

    /** Starts downloading room [id] when it needs one, fits, and is not shown. */
    fun start(id: String) {
        val room = _rooms.value.map { it.plan }.firstOrNull { it.room.id == id && it.isStartable }?.room
        if (room == null || jobs.value[id]?.isActive == true) return
        var failure: CinemaDownloadFailure? = null
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                setDownload(id, CinemaDownload.Running(0, 0))
                safeCatching {
                    downloader.download(room) { done, total -> setDownload(id, CinemaDownload.Running(done, total)) }
                }
                    .onFailure { failure = it.reason() }
            }
        jobs.update { it + (id to job) }
        job.invokeOnCompletion {
            jobs.update { running -> if (running[id] == job) running - id else running }
            replan(failed = failure?.let { id to it })
        }
        job.start()
    }

    /** Cancels room [id]'s download; its part files are deleted. */
    fun cancel(id: String) {
        jobs.value[id]?.cancel()
    }

    /**
     * Deletes room [id]'s files, whether or not the manifest names it, unless it is in use or downloading. Returns
     * whether it did.
     */
    suspend fun delete(id: String): Boolean = withContext(ioDispatcher) {
        val deletable = id !in inUse.value && jobs.value[id]?.isActive != true
        val deleted =
            deletable &&
                safeCatching { disk.delete(CinemaRoomFileKind.entries.map { it.fileName(id) }) }
                    .onFailure { Logger.w(it) { "Cinema room not deleted" } }
                    .isSuccess
        if (deleted) setDownload(id, null)
        replan()
        deleted
    }

    /** Deletes files no manifest room names, sparing rooms in use or downloading. */
    suspend fun removeLeftovers() = withContext(ioDispatcher) {
        val current = manifest ?: return@withContext
        disk.delete(plan(current, removeLeftovers = true).removals)
        replan()
    }

    private suspend fun fetchManifest(): String {
        val response =
            http.get(manifestUrl) { timeout { requestTimeoutMillis = HttpClientDefaults.REQUEST_TIMEOUT_MS } }
        check(response.status.isSuccess()) { "Cinema manifest answered ${response.status.value}" }
        return response.bodyAsText()
    }

    private fun setDownload(id: String, download: CinemaDownload?) = _rooms.update { rooms ->
        rooms.map { if (it.plan.room.id == id) it.copy(download = download) else it }
    }

    private fun replan(failed: Pair<String, CinemaDownloadFailure>? = null) {
        val current = manifest ?: return
        // An update, not a set, so a plan made before a download landed never overwrites the one made after it.
        _rooms.update { rooms ->
            val known = rooms.associate { it.plan.room.id to it.download }
            plan(current, removeLeftovers = false).rooms.map { plan ->
                val id = plan.room.id
                val download =
                    when {
                        failed?.first == id -> CinemaDownload.Failed(failed.second)
                        jobs.value[id]?.isActive == true -> known[id]
                        plan is CinemaRoomPlan.Ready -> null
                        else -> known[id] as? CinemaDownload.Failed
                    }
                CinemaRoomState(plan, download)
            }
        }
    }

    private fun plan(current: CinemaManifest, removeLeftovers: Boolean) = planCinemaRooms(
        manifest = current,
        disk = disk.snapshot(),
        freeBytes = freeBytes(),
        inUse = inUse.value,
        downloading = jobs.value.filterValues { it.isActive }.keys,
        removeLeftovers = removeLeftovers,
    )
}

private val CinemaRoomPlan.isStartable: Boolean
    get() = (this is CinemaRoomPlan.NeedsDownload && fits) || (this is CinemaRoomPlan.Update && fits && !inUse)

private fun Throwable.reason(): CinemaDownloadFailure =
    (this as? CinemaDownloadException)?.reason ?: CinemaDownloadFailure.TRANSFER
