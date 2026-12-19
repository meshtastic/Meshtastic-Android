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
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.xr.compose.platform.LocalSession
import androidx.xr.compose.platform.LocalSpatialCapabilities
import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PointSourceParams
import androidx.xr.scenecore.SoundFieldAttributes
import androidx.xr.scenecore.SpatialMediaPlayer
import androidx.xr.scenecore.SpatialSoundPool
import androidx.xr.scenecore.SpatializerConstants
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import meshtasticandroid.feature.xr.generated.resources.Res
import java.io.File

/**
 * Plays [SpatialCue]s from one [SoundPool], as a point source at an entity or unplaced when given none, and looping
 * ambisonic beds. Main thread only.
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

    /** Copies the cue files into [directory], as the pool loads from a path, and loads them. */
    suspend fun load(directory: File, dispatcher: CoroutineDispatcher) {
        for (cue in SpatialCue.entries) {
            val bytes = Res.readBytes("files/cues/${cue.file}")
            val file =
                withContext(dispatcher) {
                    directory.mkdirs()
                    File(directory, cue.file).also { it.writeBytes(bytes) }
                }
            sounds[cue] = pool.load(file.path, 1)
        }
    }

    /** Sounds [cue] at [at], or unplaced with none; silent while it is loading, rate limited or audio is off. */
    fun play(cue: SpatialCue, at: Entity?, audioEnabled: Boolean) {
        val sound = sounds[cue]?.takeIf { it in loaded } ?: return
        if (!gate.admit(cue, SystemClock.elapsedRealtime(), audioEnabled)) return
        if (at != null) {
            SpatialSoundPool.play(session, pool, sound, PointSourceParams(), at, CUE_VOLUME, 0, 0, 1f)
        } else {
            pool.play(sound, CUE_VOLUME, CUE_VOLUME, 0, 0, 1f)
        }
    }

    /** Starts the AmbiX file at [path] looping as a sound field; null while audio is off. Release it to stop. */
    fun startBed(path: String, order: SpatializerConstants.AmbisonicsOrder, audioEnabled: Boolean): MediaPlayer? {
        if (!audioEnabled) return null
        val player = MediaPlayer()
        player.setDataSource(path)
        SpatialMediaPlayer.setSoundFieldAttributes(session, player, SoundFieldAttributes(order))
        player.isLooping = true
        player.setOnPreparedListener { it.start() }
        player.prepareAsync()
        return player
    }

    override fun close() = pool.release()
}

/** Sounds the message cue when [unreadMessages] rises while this is shown, at [table]'s entity when it has one. */
@Composable
internal fun MessageCue(unreadMessages: Int?, dispatcher: CoroutineDispatcher, table: () -> Entity?) {
    val session = LocalSession.current ?: return
    val context = LocalContext.current
    val audioEnabled by rememberUpdatedState(LocalSpatialCapabilities.current.isSpatialAudioEnabled)
    val engine = remember(session) { SpatialAudioEngine(session) }
    DisposableEffect(engine) { onDispose { engine.close() } }
    LaunchedEffect(engine) { engine.load(File(context.cacheDir, "xr-cues"), dispatcher) }
    val tracker = remember { UnreadCueTracker() }
    val currentTable by rememberUpdatedState(table)
    LaunchedEffect(unreadMessages) {
        tracker.cue(unreadMessages)?.let { engine.play(it, currentTable(), audioEnabled) }
    }
}

private const val MAX_STREAMS = 4
private const val CUE_VOLUME = 1f
