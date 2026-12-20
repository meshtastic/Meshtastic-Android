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
 * pulse and the drifting z. Nodes the expression does not draw are [FacePose.HIDDEN].
 */
internal fun chirpyFace(
    expression: ChirpyExpression,
    blink: Float,
    lookX: Float,
    seconds: Float,
): Map<String, FacePose> {
    val gx = lookX * LOOK_SPAN * FACE_W
    return FACE_NODES.associateWith { FacePose.HIDDEN } +
        brows(expression) +
        eyes(expression, blink, gx, seconds) +
        mouth(expression, gx) +
        zzz(expression, seconds)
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
    companion object {
        /** Scaled to nothing. */
        val HIDDEN = FacePose(sx = 0f, sy = 0f, sz = 0f)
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

private fun brows(expression: ChirpyExpression): Map<String, FacePose> {
    if (expression != ChirpyExpression.ANGRY) return mapOf(BROW_L to FacePose(), BROW_R to FacePose())
    // The inner end drops by the tilt while the outer stays, so the brow rolls and its middle drops half the tilt.
    val tilt = ANGRY_TILT * FACE_H
    val roll = atan2(tilt, BROW_SPAN * FACE_W)
    return mapOf(BROW_L to FacePose(dy = -tilt / 2f, roll = -roll), BROW_R to FacePose(dy = -tilt / 2f, roll = roll))
}

private fun eyes(expression: ChirpyExpression, blink: Float, gx: Float, seconds: Float): Map<String, FacePose> {
    val look = FacePose(dx = gx)
    val shown: Map<String, FacePose> =
        when (expression) {
            ChirpyExpression.HEARTS -> {
                val pulse = 1f + HEART_PULSE * sin(seconds * HEART_RATE)
                mapOf("EyeHeart" to look.copy(sx = pulse, sy = pulse))
            }

            ChirpyExpression.HAPPY -> mapOf("EyeArc" to look)

            ChirpyExpression.SURPRISED -> mapOf("EyeRing" to look, "EyePupil" to look)

            ChirpyExpression.SLEEPY -> mapOf("EyeLine" to look)

            ChirpyExpression.NEUTRAL,
            ChirpyExpression.ANGRY,
            -> {
                val open = 1f - min(1f, blink * BLINK_GAIN)
                val squint = if (expression == ChirpyExpression.ANGRY) ANGRY_SQUINT else 1f
                mapOf("EyePill" to look.copy(sy = open * squint))
            }
        }
    return shown.flatMap { (part, pose) -> listOf("${part}L" to pose, "${part}R" to pose) }.toMap()
}

private fun mouth(expression: ChirpyExpression, gx: Float): Map<String, FacePose> {
    val curve =
        when (expression) {
            ChirpyExpression.ANGRY -> FROWN_CURVE

            ChirpyExpression.HAPPY,
            ChirpyExpression.HEARTS,
            -> SMILE_CURVE

            else -> REST_CURVE
        }
    return mapOf(MOUTH_LINE to FacePose(dx = gx / 2f, sy = curve / REST_CURVE))
}

private fun zzz(expression: ChirpyExpression, seconds: Float): Map<String, FacePose> {
    if (expression != ChirpyExpression.SLEEPY) return emptyMap()
    val drift = (seconds * ZZZ_RATE) % 1f
    val fade = 1f - drift
    return mapOf(ZZZ to FacePose(dx = drift * ZZZ_DRIFT_X, dy = drift * ZZZ_DRIFT_Y, sx = fade, sy = fade, sz = fade))
}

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
private const val ZZZ_RATE = 0.6f
private const val ZZZ_DRIFT_X = 20f * FACE_W / FACE_PIXELS_ACROSS
private const val ZZZ_DRIFT_Y = 40f * FACE_W / FACE_PIXELS_ACROSS
