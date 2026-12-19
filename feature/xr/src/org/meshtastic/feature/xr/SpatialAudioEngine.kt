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
package org.meshtastic.feature.xr

import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PointSourceParams
import androidx.xr.scenecore.SpatialSoundPool
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import meshtasticandroid.feature.xr.generated.resources.Res
import org.jetbrains.compose.resources.MissingResourceException
import java.io.File
import java.io.IOException

/**
 * Plays [SpatialCue]s from one [SoundPool], as a point source at an entity or unplaced when given none. Main thread
 * only.
 */
internal class SpatialAudioEngine(private val session: Session) : AutoCloseable {
    private val pool =
        SoundPool.Builder()
            .setMaxStreams(MAX_STREAMS)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .build(),
            )
            .build()
    private val gate = CueGate()
    private val sounds = mutableMapOf<SpatialCue, Int>()
    private val loaded = mutableSetOf<Int>()

    init {
        pool.setOnLoadCompleteListener { _, sound, status -> if (status == 0) loaded += sound }
    }

    /**
     * Copies the cue files into [directory] on [io], as the pool loads from a path, and loads them. A cue that fails to
     * load stays silent.
     */
    suspend fun load(directory: File, io: CoroutineDispatcher) {
        try {
            for (cue in SpatialCue.entries) {
                val file =
                    withContext(io) {
                        val bytes = Res.readBytes("files/cues/${cue.file}")
                        directory.mkdirs()
                        File(directory, cue.file).also { it.writeBytes(bytes) }
                    }
                sounds[cue] = pool.load(file.path, 1)
            }
        } catch (e: IOException) {
            Logger.w(e) { "Spatial cues failed to load" }
        } catch (e: MissingResourceException) {
            Logger.w(e) { "Spatial cues failed to load" }
        }
    }

    /** Sounds [cue] at [at], or unplaced with none; silent while it is loading, rate limited or audio is off. */
    fun play(cue: SpatialCue, at: Entity?, audioEnabled: Boolean) {
        val sound = sounds[cue]?.takeIf { it in loaded } ?: return
        gate.sound(cue, SystemClock.elapsedRealtime(), audioEnabled) {
            if (at != null) {
                SpatialSoundPool.play(session, pool, sound, PointSourceParams(), at, CUE_VOLUME, 0, 0, 1f)
            } else {
                pool.play(sound, CUE_VOLUME, CUE_VOLUME, 0, 0, 1f)
            }
        }
    }

    override fun close() = pool.release()
}

/** Sounds the message cue when [unreadMessages] rises while this is shown, at [table]'s entity when it has one. */
@Composable
internal fun MessageCue(unreadMessages: UnreadMessages?, ioDispatcher: CoroutineDispatcher, table: () -> Entity?) {
    val session = LocalSession.current ?: return
    val cacheDir = LocalContext.current.cacheDir
    val audioEnabled by rememberUpdatedState(LocalSpatialCapabilities.current.isSpatialAudioEnabled)
    val unread by rememberUpdatedState(unreadMessages)
    val currentTable by rememberUpdatedState(table)
    // Made and released inside the effect, so a composition that is abandoned never holds a pool.
    LaunchedEffect(session) {
        val engine = SpatialAudioEngine(session)
        try {
            engine.load(File(cacheDir, "xr-cues"), ioDispatcher)
            val tracker = UnreadCueTracker()
            snapshotFlow { unread }
                .collect { tracker.cue(it)?.let { cue -> engine.play(cue, currentTable(), audioEnabled) } }
        } finally {
            engine.close()
        }
    }
}

private const val MAX_STREAMS = 4
private const val CUE_VOLUME = 1f
