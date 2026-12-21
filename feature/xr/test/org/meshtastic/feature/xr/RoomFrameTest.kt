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
import kotlin.test.Test
import kotlin.test.assertEquals

/** Room anchors are in the room frame, which stands under the user's head, not at the activity space's origin. */
class RoomFrameTest {

    // The environment 1.3 m ahead, 1.2 m up and turned 20 degrees left; sin 20 = 0.342020, cos 20 = 0.939693.
    private val env = RigidPose(Vec3(0f, 1.2f, -1.3f), Quat.aroundY((20 * PI / 180).toFloat()))

    @Test
    fun `the fire lookout screen anchor lands where the environment carries it`() {
        val screen = roomToActivity(env, RigidPose(Vec3(0f, 1.49f, -1.06f), Quat.IDENTITY)).position

        // x = -1.06 sin 20, z = -1.3 - 1.06 cos 20.
        assertNear(Vec3(-0.362541f, 2.69f, -2.296074f), screen)
    }

    @Test
    fun `an environment at the activity origin leaves the anchor where it is`() {
        val screen = roomToActivity(RigidPose.IDENTITY, RigidPose(Vec3(0f, 1.49f, -1.06f), Quat.IDENTITY)).position

        assertNear(Vec3(0f, 1.49f, -1.06f), screen)
    }

    @Test
    fun `a panel already 1_3 m in front of the seat stays put`() {
        // The room's (0, 1, -1.3): x = -1.3 sin 20, z = -1.3 - 1.3 cos 20.
        val panel = Vec3(-0.444626f, 2.2f, -2.521601f)

        assertNear(panel, clampedInRoom(env, panel))
    }

    @Test
    fun `a panel on the seat is pushed 1_2 m toward the screen`() {
        // The room's (0, 0.5, 0) goes to (0, 0.5, -1.2): x = -1.2 sin 20, z = -1.3 - 1.2 cos 20.
        val moved = clampedInRoom(env, Vec3(0f, 1.7f, -1.3f))

        assertNear(Vec3(-0.410424f, 1.7f, -2.427632f), moved)
    }

    // A head 1.6 m up at (0.4, -1), turned 20 degrees left and looking 30 degrees down.
    private val head =
        RigidPose(
            Vec3(0.4f, 1.6f, -1f),
            Quat.aroundY((20 * PI / 180).toFloat()) * Quat.axisAngle(Vec3(1f, 0f, 0f), (-30 * PI / 180).toFloat()),
        )

    @Test
    fun `the room floor sits one seated eye height below the head`() {
        // The room rendered from 1.15 m: floor at 1.6 - 1.15 = 0.45 m, under the head.
        val room = envFromHead(head, eyeHeight = 1.15f)

        assertNear(Vec3(0.4f, 0.45f, -1f), room.position)
    }

    @Test
    fun `the room faces where the head faces and stays upright when the head looks down`() {
        val room = envFromHead(head, eyeHeight = 1.15f)

        // -Z turned 20 degrees left: (-sin 20, 0, -cos 20).
        assertNear(Vec3(-0.342020f, 0f, -0.939693f), room.rotation.rotate(Vec3(0f, 0f, -1f)))
        assertNear(Vec3(0f, 1f, 0f), room.rotation.rotate(Vec3(0f, 1f, 0f)))
    }

    private fun assertNear(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
        assertEquals(expected.z, actual.z, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-4f
    }
}
