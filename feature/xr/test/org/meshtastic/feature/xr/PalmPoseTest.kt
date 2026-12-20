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

import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PalmPoseTest {
    // A hand held out at chest height: 40 cm ahead of the eyes (-z is ahead) and 40 cm below them.
    private val palm = Vec3(0f, 1f, -0.4f)
    private val head = Vec3(0f, 1.4f, 0f)
    private val up = Vec3(0f, 1f, 0f)

    /** Straight up tipped [degrees] toward +x, which keeps it side on to a viewer who is behind and above. */
    private fun tippedSideways(degrees: Float): Vec3 {
        val radians = degrees * PI.toFloat() / 180f
        return Vec3(sin(radians), cos(radians), 0f)
    }

    /** Straight up tipped [degrees] toward -z, away from the viewer. */
    private fun tippedAway(degrees: Float): Vec3 {
        val radians = degrees * PI.toFloat() / 180f
        return Vec3(0f, cos(radians), -sin(radians))
    }

    private fun assertVec(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, 1e-4f)
        assertEquals(expected.y, actual.y, 1e-4f)
        assertEquals(expected.z, actual.z, 1e-4f)
    }

    private fun assertQuat(expected: Quat, actual: Quat) {
        assertEquals(expected.x, actual.x, 1e-4f)
        assertEquals(expected.y, actual.y, 1e-4f)
        assertEquals(expected.z, actual.z, 1e-4f)
        assertEquals(expected.w, actual.w, 1e-4f)
    }

    @Test
    fun `the palm faces out of the joint's underside and the wrist is along its z`() {
        // OpenXR's palm joint: +Y out of the back of the hand, +Z from the fingertips toward the wrist.
        val flatPalmDown = Quat(0f, 0f, 0f, 1f)
        val halfTurnAboutZ = Quat(0f, 0f, 1f, 0f)
        val quarterTurnAboutZ = Quat(0f, 0f, sin(PI.toFloat() / 4), cos(PI.toFloat() / 4))

        assertVec(Vec3(0f, -1f, 0f), PalmPose.normal(flatPalmDown))
        assertVec(Vec3(0f, 1f, 0f), PalmPose.normal(halfTurnAboutZ))
        // A quarter turn about z carries x to y and y to -x, so -y to x.
        assertVec(Vec3(1f, 0f, 0f), PalmPose.normal(quarterTurnAboutZ))
        assertVec(Vec3(0f, 0f, 1f), PalmPose.towardWrist(halfTurnAboutZ))
        // A half turn about x flips both y and z.
        assertVec(Vec3(0f, 0f, -1f), PalmPose.towardWrist(Quat(1f, 0f, 0f, 0f)))
    }

    @Test
    fun `a palm turned up under the eyes shows the card`() {
        assertTrue(PalmPose.isShown(wasShown = false, palm, up, head))
    }

    @Test
    fun `a palm on its side or turned down does not show the card even when it faces the eyes`() {
        // On its side, square on to eyes level with it.
        assertFalse(PalmPose.isShown(wasShown = true, palm, Vec3(1f, 0f, 0f), Vec3(0.4f, 1f, -0.4f)))
        // Held 60 cm above the head and turned down, 34 degrees off the eyes.
        assertFalse(PalmPose.isShown(wasShown = true, Vec3(0f, 2f, -0.4f), Vec3(0f, -1f, 0f), head))
    }

    @Test
    fun `a palm turned up above the eyes faces away and does not show the card`() {
        // 60 cm above the head: the eyes are 146 degrees round from the palm's up.
        val raised = Vec3(0f, 2f, -0.4f)

        assertFalse(PalmPose.isShown(wasShown = true, raised, up, head))
    }

    @Test
    fun `the card waits for a palm within 35 degrees of up and then holds to 50`() {
        assertTrue(PalmPose.isShown(wasShown = false, palm, tippedSideways(30f), head))
        assertFalse(PalmPose.isShown(wasShown = false, palm, tippedSideways(40f), head))
        assertTrue(PalmPose.isShown(wasShown = true, palm, tippedSideways(40f), head))
        assertFalse(PalmPose.isShown(wasShown = true, palm, tippedSideways(55f), head))
    }

    @Test
    fun `the card waits for a palm within 70 degrees of the eyes and then holds to 85`() {
        // The eyes are 45 degrees back from straight up, so tipping the palm away by t puts it 45 + t from them.
        assertTrue(PalmPose.isShown(wasShown = false, palm, tippedAway(20f), head))
        assertFalse(PalmPose.isShown(wasShown = false, palm, tippedAway(30f), head))
        assertTrue(PalmPose.isShown(wasShown = true, palm, tippedAway(30f), head))
        // 45 degrees is inside the hold for up, and 90 from the eyes.
        assertFalse(PalmPose.isShown(wasShown = true, palm, tippedAway(45f), head))
    }

    @Test
    fun `without a head the eyes are taken to be up and back along the forearm`() {
        // A forearm sloping down toward the elbow still points level back at the body.
        assertVec(Vec3(0f, 1.35f, -0.05f), PalmPose.estimatedViewer(palm, Vec3(0f, -0.6f, 0.8f)))
        // A hand pointing along -x has its wrist toward +x.
        assertVec(Vec3(0.35f, 1.35f, -0.4f), PalmPose.estimatedViewer(palm, Vec3(1f, 0f, 0f)))
    }

    @Test
    fun `the card floats 10 cm straight above the palm and squarely faces a level viewer`() {
        val pose = PalmPose.cardPose(palm, Vec3(0f, 1.1f, 0.6f))

        assertVec(Vec3(0f, 1.1f, -0.4f), pose.position)
        // The viewer is along +z from the card, which is where an unturned panel already faces.
        assertQuat(Quat(0f, 0f, 0f, 1f), pose.rotation)
    }

    @Test
    fun `the card turns about the vertical to a viewer at its side`() {
        val pose = PalmPose.cardPose(palm, Vec3(1f, 1.1f, -0.4f))

        // A quarter turn about y carries the face from +z to +x.
        val half = sin(PI.toFloat() / 4)
        assertQuat(Quat(0f, half, 0f, half), pose.rotation)
    }

    @Test
    fun `the card tips back to a viewer above it and stays upright`() {
        // 30 cm above and 30 cm behind the card: 45 degrees up.
        val pose = PalmPose.cardPose(palm, Vec3(0f, 1.4f, -0.1f))

        val diagonal = cos(PI.toFloat() / 4)
        assertVec(Vec3(0f, diagonal, diagonal), pose.rotation.rotate(Vec3(0f, 0f, 1f)))
        assertVec(Vec3(0f, diagonal, -diagonal), pose.rotation.rotate(Vec3(0f, 1f, 0f)))
        assertVec(Vec3(1f, 0f, 0f), pose.rotation.rotate(Vec3(1f, 0f, 0f)))
    }
}
