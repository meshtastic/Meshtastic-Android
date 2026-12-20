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
package org.meshtastic.feature.map.terrain.spatial

import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

class QuatTest {
    // A quarter turn about +y takes +z to +x: (0, sin 45°, 0, cos 45°).
    @Test
    fun `fromTo turns plus z onto plus x by a quarter turn about y`() {
        val q = Quat.fromTo(Vec3(0f, 0f, 2f), Vec3(3f, 0f, 0f))
        val half = sqrt(0.5f)
        assertQuat(Quat(0f, half, 0f, half), q)
        assertVec(Vec3(1f, 0f, 0f), q.rotate(Vec3(0f, 0f, 1f)))
    }

    @Test
    fun `fromTo turns a direction onto its opposite`() {
        assertVec(Vec3(0f, 0f, -1f), Quat.fromTo(Vec3(0f, 0f, 1f), Vec3(0f, 0f, -1f)).rotate(Vec3(0f, 0f, 1f)))
    }

    // Facing +x with +y up: +z goes to +x, +y stays, and +x goes to -z by the right-hand rule.
    @Test
    fun `lookRotation faces plus z forward and keeps up`() {
        val q = Quat.lookRotation(Vec3(5f, 0f, 0f), Vec3(0f, 1f, 0f))
        assertVec(Vec3(1f, 0f, 0f), q.rotate(Vec3(0f, 0f, 1f)))
        assertVec(Vec3(0f, 1f, 0f), q.rotate(Vec3(0f, 1f, 0f)))
        assertVec(Vec3(0f, 0f, -1f), q.rotate(Vec3(1f, 0f, 0f)))
    }

    private fun assertQuat(expected: Quat, actual: Quat) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
        assertEquals(expected.z, actual.z, TOLERANCE)
        assertEquals(expected.w, actual.w, TOLERANCE)
    }

    private fun assertVec(expected: Vec3, actual: Vec3) {
        assertEquals(expected.x, actual.x, TOLERANCE)
        assertEquals(expected.y, actual.y, TOLERANCE)
        assertEquals(expected.z, actual.z, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-5f
    }
}
