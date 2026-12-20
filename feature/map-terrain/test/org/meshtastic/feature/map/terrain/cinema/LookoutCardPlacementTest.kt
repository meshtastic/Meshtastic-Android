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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Apple's LookoutCardPlacementTests: the card opens beside its marker as seen from wherever the eye is. */
class LookoutCardPlacementTest {
    private val markerWidth = 6.0
    private val cardHalfWidth = 0.22f
    private val cardHalfDegrees = atan((cardHalfWidth / LookoutCardPlacement.DISTANCE).toDouble()) * 180 / PI
    private val beside = markerWidth / 2 + LookoutCardPlacement.GAP_DEGREES + cardHalfDegrees

    private fun along(from: Vec3, azimuth: Double, elevation: Double, meters: Float): Vec3 {
        val d = LookoutCardPlacement.direction(azimuth, elevation)
        return Vec3(from.x + d.x * meters, from.y + d.y * meters, from.z + d.z * meters)
    }

    private fun angles(eye: Vec3, point: Vec3): Pair<Double, Double> {
        val dx = (point.x - eye.x).toDouble()
        val dy = (point.y - eye.y).toDouble()
        val dz = (point.z - eye.z).toDouble()
        return atan2(dx, -dz) * 180 / PI to atan2(dy, hypot(dx, dz)) * 180 / PI
    }

    private fun distance(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    @Test
    fun `the card hangs at reading distance just right of the marker`() {
        val eye = Vec3(0f, 1.15f, 0f)
        val center = LookoutCardPlacement.center(eye, along(eye, 30.0, 3.0, 400f), markerWidth, cardHalfWidth)
        val (azimuth, elevation) = angles(eye, center)
        assertTrue(abs(distance(center, eye) - LookoutCardPlacement.DISTANCE) < 1e-4)
        assertTrue(abs(azimuth - (30 + beside)) < 0.01)
        assertTrue(abs(elevation - 3) < 0.01)
    }

    @Test
    fun `a viewer off the seat gets the card beside the marker from where they are`() {
        val marker = along(Vec3(0f, 1.15f, 0f), -40.0, -1.0, 300f)
        val eye = Vec3(0.4f, 1.65f, 0.5f)
        val center = LookoutCardPlacement.center(eye, marker, markerWidth, cardHalfWidth)
        assertTrue(abs(angles(eye, center).first - angles(eye, marker).first - beside) < 0.01)
        assertTrue(center.y > eye.y - 0.1f)
    }

    @Test
    fun `a marker down in the valley lifts the card to just under level`() {
        val eye = Vec3(0f, 1.15f, 0f)
        val center = LookoutCardPlacement.center(eye, along(eye, 10.0, -8.0, 200f), markerWidth, cardHalfWidth)
        assertTrue(abs(angles(eye, center).second - LookoutCardPlacement.LOWEST_DEGREES) < 0.01)
    }
}
