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
import androidx.compose.runtime.withFrameNanos
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.ExperimentalGltfAnimationApi
import androidx.xr.scenecore.GltfAnimation
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.GltfModelNode
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import meshtasticandroid.feature.xr.generated.resources.Res
import org.meshtastic.feature.xr.scene.releaseEntity
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.feature.xr.di.FeatureXrAccessors
import java.util.concurrent.Executor
import java.util.function.Consumer
import kotlin.random.Random
import kotlin.time.TimeSource

/**
 * Chirpy stands past the main panel's lower left corner in Full Space, idles, waves when Full Space opens, and reacts to
 * mesh events with his face and body clips. With animations removed only his expression changes.
 */
@Composable
internal fun ChirpyCompanion(unreadMessages: UnreadMessages?) {
    val session = LocalSession.current ?: return
    val unread by rememberUpdatedState(unreadMessages)
    LaunchedEffect(session) {
        val model = loadChirpy(session) ?: return@LaunchedEffect
        var entity: GltfModelEntity? = null
        var director: ChirpyDirector? = null
        try {
            val panel = session.scene.mainPanelEntity
            val perch = chirpyPerch(panel.size.width, panel.size.height)
            val pose = Pose(Vector3(perch.x, perch.y, perch.z), Quaternion.fromEulerAngles(0f, CHIRPY_TURN_DEGREES, 0f))
            val placed = GltfModelEntity.create(session, model, pose, panel).also { entity = it }
            val motion = ValueAnimator.areAnimatorsEnabled()
            val cues = ChirpyDirector(placed, motion).also { director = it }
            chirpyClip(ChirpyEvent.FullSpaceOpened, cues.names)?.let(cues::play)
            val clock = TimeSource.Monotonic.markNow()
            var mood = ChirpyMood()
            val repos = graphAccessor<FeatureXrAccessors>()
            launch {
                chirpyMoodEvents(repos.serviceRepository, repos.nodeRepository, snapshotFlow { unread }).collect {
                    val (next, reaction) = reduceChirpyMood(mood, it, clock.elapsedNow().inWholeMilliseconds)
                    mood = next
                    reaction?.clip?.let(cues::play)
                }
            }
            ChirpyFacePoser(placed).run(motion) { nowMs ->
                mood = mood.settle(nowMs)
                mood.expression
            }
        } finally {
            director?.close()
            entity?.let(::releaseEntity)
            model.close()
        }
    }
}

/** Poses the model's Face nodes, writing to a node only when its pose changes. */
private class ChirpyFacePoser(entity: GltfModelEntity) {
    private val nodes: Map<String, GltfModelNode> =
        entity.nodes.mapNotNull { node -> node.name?.takeIf { it in FACE_NODES }?.let { it to node } }.toMap()
    private val rest: Map<String, Pose> = nodes.mapValues { it.value.localPose }
    private val shown = mutableMapOf<String, FacePose>()

    /** Each frame shows what [expression] gives for the elapsed milliseconds, blinking and looking if [motion]. */
    suspend fun run(motion: Boolean, expression: (Long) -> ChirpyExpression): Nothing {
        val start = withFrameNanos { it }
        var blinkAt = -1f
        var nextBlink = BLINK_MIN_GAP_S
        while (true) {
            val nanos = withFrameNanos { it } - start
            val t = nanos / NANOS_PER_SECOND
            if (motion && t > nextBlink) {
                blinkAt = t
                nextBlink = t + BLINK_MIN_GAP_S + Random.nextFloat() * BLINK_SPREAD_S
            }
            val face = expression(nanos / NANOS_PER_MILLI)
            show(
                if (motion) {
                    chirpyFace(face, chirpyBlink(t, blinkAt), chirpyLook(t), t)
                } else {
                    chirpyFace(face, 0f, 0f, 0f)
                },
            )
        }
    }

    private fun show(poses: Map<String, FacePose>) {
        for ((name, pose) in poses) {
            val node = nodes[name]
            val home = rest[name]
            if (node == null || home == null || shown[name] == pose) continue
            node.localPose =
                Pose(
                    home.translation + Vector3(pose.dx, pose.dy, 0f),
                    Quaternion.fromEulerAngles(0f, 0f, pose.roll * DEGREES_PER_RADIAN),
                )
            node.localScale = Vector3(pose.sx, pose.sy, pose.sz)
            shown[name] = pose
        }
    }
}

/** Keeps [CHIRPY_IDLE] looping and plays one-shot clips over it, restarting idle if a one-shot stopped it. */
@OptIn(ExperimentalGltfAnimationApi::class)
private class ChirpyDirector(entity: GltfModelEntity, private val animate: Boolean) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { main.post(it) }
    private val clips: Map<String, GltfAnimation> = entity.getAnimations().associateBy { it.name.orEmpty() }
    private val idle = clips[CHIRPY_IDLE]
    private var oneShot: Pair<GltfAnimation, Consumer<GltfAnimation.AnimationState>>? = null

    /** The clip names the model carries. */
    val names: Set<String> = clips.keys

    init {
        playIdle()
    }

    /** Plays the one-shot [name], replacing any one-shot still playing; nothing with animations removed. */
    fun play(name: String) {
        val clip = clips[name]?.takeIf { animate && it !== idle } ?: return
        oneShot?.first?.stop()
        clearOneShot()
        val listener =
            Consumer<GltfAnimation.AnimationState> { if (it == GltfAnimation.AnimationState.STOPPED) playIdle() }
        clip.addAnimationStateListener(mainExecutor, listener)
        oneShot = clip to listener
        clip.loop = false
        clip.start()
    }

    private fun playIdle() {
        val loop = idle?.takeIf { animate && it.animationState != GltfAnimation.AnimationState.PLAYING } ?: return
        loop.loop = true
        loop.start()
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
private const val NANOS_PER_SECOND = 1e9f
private const val NANOS_PER_MILLI = 1_000_000L
private const val DEGREES_PER_RADIAN = 57.29578f
private const val BLINK_MIN_GAP_S = 2f
private const val BLINK_SPREAD_S = 3.5f
