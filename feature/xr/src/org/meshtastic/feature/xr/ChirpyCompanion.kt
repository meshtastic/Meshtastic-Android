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
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import meshtasticandroid.feature.xr.generated.resources.Res
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.feature.xr.di.FeatureXrAccessors
import org.meshtastic.feature.xr.scene.loadGltfOrNull
import org.meshtastic.feature.xr.scene.releaseEntity
import java.util.concurrent.Executor
import java.util.function.Consumer
import kotlin.random.Random

/**
 * Chirpy stands past the lower left corner of [host], or of the main panel without one, in Full Space, idles, waves
 * when Full Space opens, and reacts to mesh events with his face and body clips. With animations removed only his
 * expression changes.
 */
@Composable
internal fun ChirpyCompanion(unreadMessages: UnreadMessages?, host: WallScreen? = null) {
    val session = LocalSession.current ?: return
    val unread by rememberUpdatedState(unreadMessages)
    LaunchedEffect(session, host) {
        val model = loadChirpy(session) ?: return@LaunchedEffect
        var entity: GltfModelEntity? = null
        var director: ChirpyDirector? = null
        try {
            val panel = host?.panel ?: session.scene.mainPanelEntity
            // The panel on a room's screen is scaled to its anchor.
            val scale = host?.panel?.getScale() ?: 1f
            val perch = chirpyPerch(panel.size.width, panel.size.height, scale)
            val pose = Pose(Vector3(perch.x, perch.y, perch.z), Quaternion.fromEulerAngles(0f, CHIRPY_TURN_DEGREES, 0f))
            val placed = GltfModelEntity.create(session, model, pose, panel).also { entity = it }
            placed.setScale(1f / scale)
            val motion = ValueAnimator.areAnimatorsEnabled()
            val cues = ChirpyDirector(placed, motion).also { director = it }
            val waved = chirpyClip(ChirpyEvent.FullSpaceOpened, cues.names)?.let(cues::play) == true
            val startMs = chirpyNowMs()
            val keeper = ChirpyMoodKeeper(ChirpyMood(lastClipMs = startMs.takeIf { waved }))
            val repos = graphAccessor<FeatureXrAccessors>()
            val sources = ChirpyMoodSources.of(repos.serviceRepository, repos.nodeRepository, snapshotFlow { unread })
            launch {
                chirpyMoodEvents(sources).collect { event ->
                    keeper.react(event, chirpyNowMs())?.clip?.let(cues::play)
                }
            }
            guardFace { ChirpyFacePoser(placed).run(motion, keeper) }
        } finally {
            director?.close()
            entity?.let(::releaseEntity)
            model.close()
        }
    }
}

/** Holds Chirpy's mood; every time comes from [chirpyNowMs], so holds and events agree. */
private class ChirpyMoodKeeper(private var mood: ChirpyMood) {
    /** Bumped on every event, so a still face wakes for it. */
    val changes = MutableStateFlow(0)

    /** Applies [event] at [nowMs] and returns what to show, null when it was dropped. */
    fun react(event: ChirpyMoodEvent, nowMs: Long): ChirpyReaction? {
        val (next, reaction) = reduceChirpyMood(mood, event, nowMs)
        mood = next
        changes.update { it + 1 }
        return reaction
    }

    /** The expression at [nowMs], once any hold that ran out has reverted. */
    fun expressionAt(nowMs: Long): ChirpyExpression {
        mood = mood.settle(nowMs)
        return mood.expression
    }

    /** When the current hold runs out, or null for none or one held until the link returns. */
    fun holdEndsAt(): Long? = mood.holdUntilMs.takeIf { mood.holding != null && it != Long.MAX_VALUE }
}

/** Poses the model's Face nodes, writing a node's pose or scale only when that part changes. */
private class ChirpyFacePoser(entity: GltfModelEntity) {
    private val nodes: Map<String, GltfModelNode> =
        entity.nodes.mapNotNull { node -> node.name?.takeIf { it in FACE_NODES }?.let { it to node } }.toMap()
    private val rest: Map<String, Pair<GltfModelNode, Pose>> = nodes.mapValues { it.value to it.value.localPose }
    private val shown = mutableMapOf<String, FacePose>()
    private val frame = mutableMapOf<String, FacePose>()

    /** Shows [keeper]'s expression: every frame with blinks and gaze if [motion], else only when it changes. */
    suspend fun run(motion: Boolean, keeper: ChirpyMoodKeeper): Nothing = if (motion) moving(keeper) else still(keeper)

    private suspend fun moving(keeper: ChirpyMoodKeeper): Nothing {
        val start = withFrameNanos { it }
        var blinkAt = -1f
        var nextBlink = BLINK_MIN_GAP_S
        while (true) {
            val nanos = withFrameNanos { it }
            val t = (nanos - start) / NANOS_PER_SECOND
            if (t > nextBlink) {
                blinkAt = t
                nextBlink = t + BLINK_MIN_GAP_S + Random.nextFloat() * BLINK_SPREAD_S
            }
            val face = keeper.expressionAt(chirpyNowMs())
            show(chirpyFace(face, chirpyBlink(t, blinkAt), chirpyLook(t), t, frame))
        }
    }

    private suspend fun still(keeper: ChirpyMoodKeeper): Nothing {
        while (true) {
            withFrameNanos {}
            val now = chirpyNowMs()
            val seen = keeper.changes.value
            show(chirpyFace(keeper.expressionAt(now), 0f, 0f, 0f, frame))
            val wait = keeper.holdEndsAt()?.let { (it - now).coerceAtLeast(1L) } ?: Long.MAX_VALUE
            withTimeoutOrNull(wait) { keeper.changes.first { it != seen } }
        }
    }

    private fun show(poses: Map<String, FacePose>) {
        for ((name, pose) in poses) {
            val (node, home) = rest[name] ?: continue
            val was = shown[name]
            if (was?.samePlace(pose) != true) {
                node.localPose =
                    Pose(
                        home.translation + Vector3(pose.dx, pose.dy, 0f),
                        Quaternion.fromEulerAngles(0f, 0f, pose.roll * DEGREES_PER_RADIAN),
                    )
            }
            if (was?.sameScale(pose) != true) node.localScale = Vector3(pose.sx, pose.sy, pose.sz)
            shown[name] = pose
        }
    }
}

/** Runs [pose]; if the alpha node API rejects a lookup or a write, logs it and leaves the face at rest. */
private suspend fun guardFace(pose: suspend () -> Nothing): Nothing = try {
    pose()
} catch (e: IllegalStateException) {
    if (e is CancellationException) throw e
    Logger.w(e) { "Chirpy's face could not be posed" }
    awaitCancellation()
} catch (e: IllegalArgumentException) {
    Logger.w(e) { "Chirpy's face could not be posed" }
    awaitCancellation()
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

    /**
     * Plays the one-shot [name] and returns whether it started. A one-shot still playing is never cut short, since
     * stopping it mid-clip would leave its nodes off rest; nothing plays with animations removed.
     */
    fun play(name: String): Boolean {
        val busy = oneShot?.first?.animationState == GltfAnimation.AnimationState.PLAYING
        val clip = clips[name]?.takeIf { animate && it !== idle && !busy } ?: return false
        clearOneShot()
        var played = false
        val listener =
            Consumer<GltfAnimation.AnimationState> {
                if (it == GltfAnimation.AnimationState.PLAYING) played = true
                if (it == GltfAnimation.AnimationState.STOPPED && played) {
                    clearOneShot()
                    playIdle()
                }
            }
        clip.addAnimationStateListener(mainExecutor, listener)
        oneShot = clip to listener
        clip.loop = false
        clip.start()
        return true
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

/** Monotonic milliseconds read without suspending, so stamping a mesh event never waits for a frame. */
private fun chirpyNowMs(): Long = System.nanoTime() / NANOS_PER_MILLI

private suspend fun loadChirpy(session: Session): GltfModel? = safeCatching {
    Res.readBytes(CHIRPY_MODEL)
}
    .onFailure { Logger.w(it) { "Chirpy's model failed to read" } }
    .getOrNull()
    ?.let { loadGltfOrNull(session, it, CHIRPY_MODEL) }

private const val CHIRPY_MODEL = "files/models/chirpy_companion.glb"
private const val CHIRPY_TURN_DEGREES = 20f
private const val NANOS_PER_SECOND = 1e9f
private const val NANOS_PER_MILLI = 1_000_000L
private const val DEGREES_PER_RADIAN = 57.29578f
private const val BLINK_MIN_GAP_S = 2f
private const val BLINK_SPREAD_S = 3.5f
