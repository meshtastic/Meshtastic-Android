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

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.min
import kotlin.math.sin

/**
 * Every face node's pose for [expression], ported from the Chirpy vtuber's `drawFace`: [blink] (0 open to 1 shut)
 * closes the pill eyes, [lookX] (-1 to 1) slides the eyes and half as far the mouth, and [seconds] drives the heart
 * pulse and the drifting z. Nodes the expression does not draw are [FacePose.HIDDEN]. Writes into [into] and returns
 * it.
 */
internal fun chirpyFace(
    expression: ChirpyExpression,
    blink: Float,
    lookX: Float,
    seconds: Float,
    into: MutableMap<String, FacePose> = mutableMapOf(),
): Map<String, FacePose> {
    val gx = lookX * LOOK_SPAN * FACE_W
    for (node in FACE_NODES) into[node] = FacePose.HIDDEN
    brows(expression, into)
    eyes(expression, blink, gx, seconds, into)
    mouth(expression, gx, into)
    zzz(expression, seconds, into)
    return into
}

/** The vtuber's blink: a half sine over [BLINK_SECONDS] from [startedAt], 0 outside it. */
internal fun chirpyBlink(seconds: Float, startedAt: Float): Float {
    val progress = (seconds - startedAt) / BLINK_SECONDS
    return if (progress in 0f..<1f) sin(progress * PI.toFloat()) else 0f
}

/** The vtuber's idle gaze when nothing is tracked: a slow side-to-side drift. */
internal fun chirpyLook(seconds: Float): Float = sin(seconds * LOOK_RATE) * LOOK_REACH

/** A face node's offset from its rest position in the Face's units, roll about the face normal, and scale. */
internal data class FacePose(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val roll: Float = 0f,
    val sx: Float = 1f,
    val sy: Float = 1f,
    val sz: Float = 1f,
) {
    /** Whether [other] sits in the same place with the same roll. */
    fun samePlace(other: FacePose): Boolean = dx == other.dx && dy == other.dy && roll == other.roll

    /** Whether [other] has the same scale. */
    fun sameScale(other: FacePose): Boolean = sx == other.sx && sy == other.sy && sz == other.sz

    companion object {
        /** Scaled to almost nothing: SceneCore divides by a node's scale to read its rotation, so zero breaks it. */
        val HIDDEN = FacePose(sx = FACE_MIN_SCALE, sy = FACE_MIN_SCALE, sz = FACE_MIN_SCALE)
    }
}

/** What Chirpy's face screen shows. */
internal enum class ChirpyExpression {
    NEUTRAL,
    HAPPY,
    HEARTS,
    SURPRISED,
    SLEEPY,
    ANGRY,
}

private fun brows(expression: ChirpyExpression, into: MutableMap<String, FacePose>) {
    if (expression != ChirpyExpression.ANGRY) {
        into[BROW_L] = FacePose()
        into[BROW_R] = FacePose()
        return
    }
    // The inner end drops by the tilt while the outer stays, so the brow rolls and its middle drops half the tilt.
    val tilt = ANGRY_TILT * FACE_H
    val roll = atan2(tilt, BROW_SPAN * FACE_W)
    into[BROW_L] = FacePose(dy = -tilt / 2f, roll = -roll)
    into[BROW_R] = FacePose(dy = -tilt / 2f, roll = roll)
}

private fun eyes(
    expression: ChirpyExpression,
    blink: Float,
    gx: Float,
    seconds: Float,
    into: MutableMap<String, FacePose>,
) {
    val look = FacePose(dx = gx)
    fun pair(left: String, right: String, pose: FacePose) {
        into[left] = pose
        into[right] = pose
    }
    when (expression) {
        ChirpyExpression.HEARTS -> {
            val pulse = 1f + HEART_PULSE * sin(seconds * HEART_RATE)
            pair("EyeHeartL", "EyeHeartR", look.copy(sx = pulse, sy = pulse))
        }

        ChirpyExpression.HAPPY -> pair("EyeArcL", "EyeArcR", look)

        ChirpyExpression.SURPRISED -> {
            pair("EyeRingL", "EyeRingR", look)
            pair("EyePupilL", "EyePupilR", look)
        }

        ChirpyExpression.SLEEPY -> pair("EyeLineL", "EyeLineR", look)

        ChirpyExpression.NEUTRAL,
        ChirpyExpression.ANGRY,
        -> {
            val open = 1f - min(1f, blink * BLINK_GAIN)
            val squint = if (expression == ChirpyExpression.ANGRY) ANGRY_SQUINT else 1f
            pair("EyePillL", "EyePillR", look.copy(sy = (open * squint).coerceAtLeast(FACE_MIN_SCALE)))
        }
    }
}

/**
 * The mouth line's curve depth follows the vtuber's curve over the resting one, capped at the design's
 * [MOUTH_DEPTH_MAX] so the stroke does not thicken much; a smile widens to the design's [SMILE_WIDTH], and a frown is
 * the line turned over.
 */
private fun mouth(expression: ChirpyExpression, gx: Float, into: MutableMap<String, FacePose>) {
    into[MOUTH_LINE] =
        when (expression) {
            ChirpyExpression.ANGRY -> FacePose(dx = gx / 2f, roll = PI.toFloat(), sy = -FROWN_CURVE / REST_CURVE)

            ChirpyExpression.HAPPY,
            ChirpyExpression.HEARTS,
            ->
                FacePose(dx = gx / 2f, sx = SMILE_WIDTH, sy = min(SMILE_CURVE / REST_CURVE, MOUTH_DEPTH_MAX))

            else -> FacePose(dx = gx / 2f)
        }
}

private fun zzz(expression: ChirpyExpression, seconds: Float, into: MutableMap<String, FacePose>) {
    if (expression != ChirpyExpression.SLEEPY) return
    val drift = (seconds * ZZZ_RATE) % 1f
    val fade = (1f - drift).coerceAtLeast(FACE_MIN_SCALE)
    into[ZZZ] = FacePose(dx = drift * ZZZ_DRIFT_X, dy = drift * ZZZ_DRIFT_Y, sx = fade, sy = fade, sz = fade)
}

/**
 * The smallest scale a face node is given. SceneCore rebuilds a node's transform from its rotation, which it reads by
 * dividing by the scale, so a node once scaled to zero comes back with a NaN rotation and never shows again.
 */
internal const val FACE_MIN_SCALE = 1e-4f

private const val BROW_L = "BrowL"
private const val BROW_R = "BrowR"
private const val MOUTH_LINE = "MouthLine"
private const val ZZZ = "Zzz"

/** Every node under the model's `Face` anchor. */
internal val FACE_NODES: List<String> =
    listOf("EyePill", "EyeArc", "EyeHeart", "EyeRing", "EyePupil", "EyeLine").flatMap { listOf("${it}L", "${it}R") } +
        listOf(BROW_L, BROW_R, MOUTH_LINE, "MouthOpen", ZZZ)

/** The vtuber's face screen size in the source model's meters, which the Face anchor's children are in. */
private const val FACE_W = 0.0328f
private const val FACE_H = 0.0284f
private const val FACE_PIXELS_ACROSS = 512f
private const val LOOK_SPAN = 0.035f
private const val LOOK_RATE = 0.5f
private const val LOOK_REACH = 0.6f
private const val BLINK_SECONDS = 0.16f
private const val BLINK_GAIN = 1.25f
private const val ANGRY_SQUINT = 0.7f
private const val ANGRY_TILT = 0.07f
private const val BROW_SPAN = 0.21f
private const val HEART_PULSE = 0.08f
private const val HEART_RATE = 8f
private const val REST_CURVE = 0.02f
private const val SMILE_CURVE = 0.045f
private const val FROWN_CURVE = -0.03f

/** Design values: how deep the mouth curve may scale, and how wide a smile is against the resting mouth. */
private const val MOUTH_DEPTH_MAX = 1.5f
private const val SMILE_WIDTH = 1.375f
private const val ZZZ_RATE = 0.6f
private const val ZZZ_DRIFT_X = 20f * FACE_W / FACE_PIXELS_ACROSS
private const val ZZZ_DRIFT_Y = 40f * FACE_W / FACE_PIXELS_ACROSS
