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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Expected values are the Chirpy vtuber's drawFace and frame maths, worked by hand. */
class ChirpyFaceTest {
    private fun face(expression: ChirpyExpression, blink: Float = 0f, seconds: Float = 0f) =
        chirpyFace(expression, blink, 0f, seconds)

    private fun shown(poses: Map<String, FacePose>) = poses.filterValues { it != FacePose.HIDDEN }.keys

    @Test
    fun `a blink closes the pill eyes over a sixth of a second`() {
        assertEquals(1f, chirpyBlink(0.08f, 0f), 1e-6f)
        assertEquals(0f, chirpyBlink(0.16f, 0f), 1e-6f)
        // open = 1 - min(1, blink * 1.25)
        assertEquals(FACE_MIN_SCALE, face(ChirpyExpression.NEUTRAL, blink = 1f).getValue("EyePillL").sy, 1e-9f)
        assertEquals(0.5f, face(ChirpyExpression.NEUTRAL, blink = 0.4f).getValue("EyePillR").sy, 1e-6f)
    }

    @Test
    fun `angry squints the pills rolls the brows inward and frowns`() {
        val angry = face(ChirpyExpression.ANGRY)
        assertEquals(0.7f, angry.getValue("EyePillL").sy, 1e-6f)
        // atan(0.07 * 0.0284 / (0.21 * 0.0328)) = 0.28098 rad, the inner ends down.
        assertEquals(-0.28098f, angry.getValue("BrowL").roll, 1e-4f)
        assertEquals(0.28098f, angry.getValue("BrowR").roll, 1e-4f)
        // The frown is the resting line turned over, 0.03H deep against the resting 0.02H.
        assertEquals(PI.toFloat(), angry.getValue("MouthLine").roll, 1e-6f)
        assertEquals(1.5f, angry.getValue("MouthLine").sy, 1e-6f)
    }

    @Test
    fun `switching expression swaps which eye nodes show and hides the rest`() {
        val happy = face(ChirpyExpression.HAPPY)
        assertEquals(FACE_NODES.toSet(), happy.keys)
        assertEquals(setOf("EyeArcL", "EyeArcR", "BrowL", "BrowR", "MouthLine"), shown(happy))
        // Design values: the smile's depth capped at 1.5 and its width 1.375 of the resting mouth.
        assertEquals(1.5f, happy.getValue("MouthLine").sy, 1e-6f)
        assertEquals(1.375f, happy.getValue("MouthLine").sx, 1e-6f)
        assertEquals(
            setOf("EyeRingL", "EyeRingR", "EyePupilL", "EyePupilR", "BrowL", "BrowR", "MouthLine"),
            shown(face(ChirpyExpression.SURPRISED)),
        )
    }

    @Test
    fun `hearts pulse and the sleepy z drifts up and fades`() {
        // 1 + 0.08 * sin(8t) at t = pi / 16
        assertEquals(
            1.08f,
            face(ChirpyExpression.HEARTS, seconds = (PI / 16).toFloat()).getValue("EyeHeartL").sx,
            1e-5f,
        )
        // (t * 0.6) % 1 = 0.5 at t = 5 / 6; 20 px of a 512 px face 0.0328 m across
        val z = face(ChirpyExpression.SLEEPY, seconds = 5f / 6f).getValue("Zzz")
        assertEquals(0.5f, z.sx, 1e-5f)
        assertEquals(0.000640625f, z.dx, 1e-7f)
        assertEquals(0.00128125f, z.dy, 1e-7f)
    }

    @Test
    fun `no face node is ever scaled to zero so a blink cannot erase the eyes`() {
        // SceneCore's Matrix4 reads rotation by dividing each column by the scale: a zero scale leaves a NaN rotation
        // that every later pose or scale write carries, so the node never shows again.
        for (expression in ChirpyExpression.entries) {
            for (step in 0..BLINK_STEPS) {
                val poses =
                    chirpyFace(expression, blink = step / BLINK_STEPS.toFloat(), lookX = 0f, seconds = step * 0.1f)
                poses.forEach { (node, pose) ->
                    assertTrue(minOf(pose.sx, pose.sy, pose.sz) > 0f, "$node in $expression at step $step")
                }
            }
        }
    }

    private companion object {
        const val BLINK_STEPS = 20
    }
}
