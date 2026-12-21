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

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okio.HashingSink
import okio.Path
import okio.buffer
import okio.use

/** Why a room download stopped. */
enum class CinemaDownloadFailure {
    /** The server answered with an error status. */
    HTTP,

    /** A file was not the size the manifest gives. */
    SIZE,

    /** A file's SHA-256 was not the manifest's. */
    HASH,

    /** The connection or a disk write failed. */
    TRANSFER,
}

/** A room download that stopped for [reason]. */
class CinemaDownloadException(val reason: CinemaDownloadFailure) : Exception("Cinema room download failed: $reason")

/**
 * Downloads a room's missing or changed files into part files, checks each one's size and SHA-256, and only then moves
 * them into place together ([CinemaRoomDisk.commit]). A failure or cancel deletes the part files, so a half room is
 * never listed.
 */
class CinemaRoomDownloader(private val http: HttpClient, private val disk: CinemaRoomDisk) {

    /** Brings [room] up to date, reporting bytes done of the bytes it needs. */
    suspend fun download(room: CinemaRoomEntry, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        val stale = room.staleFiles(disk.snapshot())
        val total = stale.values.sumOf { it.size }
        var done = 0L
        try {
            disk.fileSystem.createDirectories(disk.dir)
            stale.forEach { (kind, file) ->
                fetch(file, disk.partPath(kind.fileName(room.id))) { bytes ->
                    done += bytes
                    onProgress(done, total)
                }
            }
            withContext(NonCancellable) { disk.commit(room, stale.keys) }
        } finally {
            withContext(NonCancellable) {
                stale.keys.forEach { disk.fileSystem.delete(disk.partPath(it.fileName(room.id))) }
            }
        }
    }

    private suspend fun request(file: CinemaFile) = http.prepareGet(file.url) {
        // A 20 MB room on a slow link outlasts the app client's whole-request deadline; its socket timeout still
        // holds.
        timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
        // One room would push everything else out of the app's HTTP cache.
        header(HttpHeaders.CacheControl, "no-store")
        // Keeps Content-Length, without which the app's telemetry interceptor buffers the body to measure it.
        header(HttpHeaders.AcceptEncoding, "identity")
    }

    private suspend fun fetch(file: CinemaFile, part: Path, onBytes: (Int) -> Unit) =
        request(file).execute { response ->
            if (!response.status.isSuccess()) throw CinemaDownloadException(CinemaDownloadFailure.HTTP)
            val hashing = HashingSink.sha256(disk.fileSystem.sink(part))
            val written =
                hashing.buffer().use { sink -> copy(response, file.size, onBytes) { buf, n -> sink.write(buf, 0, n) } }
            when {
                written != file.size -> throw CinemaDownloadException(CinemaDownloadFailure.SIZE)

                !hashing.hash.hex().equals(file.sha256, ignoreCase = true) ->
                    throw CinemaDownloadException(CinemaDownloadFailure.HASH)
            }
        }

    // Stops as soon as the body runs past the expected size, so a wrong file never fills the disk.
    private suspend fun copy(
        response: HttpResponse,
        expected: Long,
        onBytes: (Int) -> Unit,
        write: (ByteArray, Int) -> Unit,
    ): Long {
        val channel = response.bodyAsChannel()
        val buffer = ByteArray(BUFFER_BYTES)
        var written = 0L
        var read = channel.readAvailable(buffer)
        while (read >= 0) {
            written += read
            if (written > expected) throw CinemaDownloadException(CinemaDownloadFailure.SIZE)
            write(buffer, read)
            onBytes(read)
            read = channel.readAvailable(buffer)
        }
        return written
    }

    private companion object {
        const val BUFFER_BYTES = 64 * 1024
    }
}
