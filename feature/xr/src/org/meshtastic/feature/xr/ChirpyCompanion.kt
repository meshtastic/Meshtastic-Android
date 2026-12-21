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

import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfAnimation
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import meshtasticandroid.feature.xr.generated.resources.Res
import org.meshtastic.feature.xr.scene.releaseEntity
import java.util.concurrent.Executor
import java.util.function.Consumer

/**
 * Chirpy stands past the lower left corner of [host], or of the main panel without one, in Full Space, idles, waves when Full Space opens and hops when
 * [unreadMessages] rises. With animations removed he stands still.
 */
@Composable
internal fun ChirpyCompanion(unreadMessages: UnreadMessages?, host: PanelEntity? = null) {
    val session = LocalSession.current ?: return
    val unread by rememberUpdatedState(unreadMessages)
    LaunchedEffect(session, host) {
        val model = loadChirpy(session) ?: return@LaunchedEffect
        var entity: GltfModelEntity? = null
        var director: ChirpyDirector? = null
        try {
            val panel = host ?: session.scene.mainPanelEntity
            val perch = chirpyPerch(panel.size.width, panel.size.height)
            val pose = Pose(Vector3(perch.x, perch.y, perch.z), Quaternion.fromEulerAngles(0f, CHIRPY_TURN_DEGREES, 0f))
            val placed = GltfModelEntity.create(session, model, pose, panel).also { entity = it }
            // The screen panel is scaled to its anchor; Chirpy keeps his real size on it.
            host?.let { placed.setScale(1f / it.getScale()) }
            val cues = ChirpyDirector(placed, ValueAnimator.areAnimatorsEnabled()).also { director = it }
            cues.react(ChirpyEvent.FullSpaceOpened)
            val tracker = UnreadCueTracker()
            snapshotFlow { unread }.collect { if (tracker.cue(it) != null) cues.react(ChirpyEvent.MessageArrived) }
            awaitCancellation()
        } finally {
            director?.close()
            entity?.let(::releaseEntity)
            model.close()
        }
    }
}

/** Plays Chirpy's clips: [CHIRPY_IDLE] looping, broken by one-shots that return to it when they stop. */
@OptIn(ExperimentalGltfAnimationApi::class)
private class ChirpyDirector(private val entity: GltfModelEntity, private val animate: Boolean) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val clips: Map<String, GltfAnimation> = entity.getAnimations().associateBy { it.name.orEmpty() }
    private val idle = clips[CHIRPY_IDLE]
    private var oneShot: Pair<GltfAnimation, Consumer<GltfAnimation.AnimationState>>? = null

    fun react(event: ChirpyEvent) {
        if (!animate) return
        val clip = chirpyClip(event, clips.keys)?.let(clips::get)
        if (clip == null) {
            playIdle()
            return
        }
        clearOneShot()
        entity.stopAllAnimations()
        val listener =
            Consumer<GltfAnimation.AnimationState> { if (it == GltfAnimation.AnimationState.STOPPED) playIdle() }
        clip.addAnimationStateListener(mainExecutor, listener)
        oneShot = clip to listener
        clip.loop = false
        clip.start()
    }

    private fun playIdle() {
        clearOneShot()
        idle?.loop = true
        idle?.start()
    }

    private fun clearOneShot() {
        oneShot?.let { (clip, listener) -> clip.removeAnimationStateListener(listener) }
        oneShot = null
    }

    override fun close() {
        clearOneShot()
        main.removeCallbacksAndMessages(null)
    }
}

private suspend fun loadChirpy(session: Session): GltfModel? = runCatching {
    GltfModel.create(session, Res.readBytes(CHIRPY_MODEL), CHIRPY_MODEL)
}
    .onFailure { e ->
        if (e is CancellationException) throw e
        Logger.w(e) { "Chirpy failed to load" }
    }
    .getOrNull()

private const val CHIRPY_MODEL = "files/models/chirpy_companion.glb"
private const val CHIRPY_TURN_DEGREES = 20f
