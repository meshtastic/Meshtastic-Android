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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.tiles3d.EnuFrame
import org.meshtastic.feature.map.terrain.tiles3d.Geodetic
import org.meshtastic.feature.map.terrain.tiles3d.TileCachePolicy
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PhotorealTest {
    @Test
    fun `the placeholder and blank keys turn 3D Tiles off`() {
        assertNull(Photoreal.usableKey("DEFAULT_API_KEY"))
        assertNull(Photoreal.usableKey(" "))
        assertNull(Photoreal.usableKey(null))
        assertEquals("AIzaReal", Photoreal.usableKey("AIzaReal"))
    }

    // Google's 3D Tiles policy: split on semicolons, each source once, most frequent first.
    @Test
    fun `credits list each source once with the most frequent first`() {
        val line = Photoreal.attribution(listOf("Data SIO; Landsat", "Google", "Landsat;Google", "Landsat"))
        assertEquals("Landsat; Google; Data SIO", line)
    }

    @Test
    fun `the copyright comes from the glb json chunk`() {
        val json = """{"asset":{"version":"2.0","copyright":"Google; Airbus"}}  """.encodeToByteArray()
        val glb = ByteArray(GLB_HEADER) + littleEndian(json.size) + "JSON".encodeToByteArray() + json
        assertEquals("Google; Airbus", Photoreal.glbCopyright(glb))
    }

    @Test
    fun `json escapes in the copyright are decoded`() {
        val json = """{"asset":{"copyright":"\u00a9 \"G\" \\ x"}}""".encodeToByteArray()
        val glb = ByteArray(GLB_HEADER) + littleEndian(json.size) + "JSON".encodeToByteArray() + json
        assertEquals("\u00a9 \"G\" \\ x", Photoreal.glbCopyright(glb))
    }

    // At 0°N 0°E east is ECEF +y, north +z, up +x. glTF (a+10, 0, -20) is ECEF (a+10, 20, 0): 20 m east, 10 m up.
    @Test
    fun `a tile point at the equator lands east and up on the table`() {
        val frame = EnuFrame(Geodetic(0.0, 0.0, 0.0))
        val placed = apply(Photoreal.placement(frame, scale = 0.01, baseHeight = 0.0), EQUATOR + 10, 0.0, -20.0)
        assertClose(doubleArrayOf(0.2, 0.1, 0.0), placed)
    }

    // At the pole north is ECEF −x. glTF (5, b+3, 0) is ECEF (5, 0, b+3): 5 m south and 3 m up, less the 1 m base.
    @Test
    fun `a tile point at the pole lands south of center and the base height is taken off`() {
        val frame = EnuFrame(Geodetic(90.0, 0.0, 0.0))
        val placed = apply(Photoreal.placement(frame, scale = 0.1, baseHeight = 1.0), 5.0, POLE + 3, 0.0)
        assertClose(doubleArrayOf(0.0, 0.2, 0.5), placed)
    }

    @Test
    fun `tiles are kept only while their headers allow`() {
        val cache = PhotorealCache()
        cache.put(
            "a",
            byteArrayOf(1),
            TileCachePolicy.Store(freshUntilEpochSeconds = 100, staleUntilEpochSeconds = 200),
        )
        cache.put("b", byteArrayOf(2), TileCachePolicy.DoNotStore)
        assertContentEquals(byteArrayOf(1), cache.get("a", nowEpochSeconds = 99))
        assertNull(cache.get("a", nowEpochSeconds = 100))
        assertNull(cache.get("b", nowEpochSeconds = 0))
    }

    // Each tile is 4 bytes under a 10-byte cap: the third put pushes out the first, and an oversized tile is never
    // kept.
    @Test
    fun `the oldest tiles go once the byte cap is passed`() {
        val cache = PhotorealCache(maxBytes = 10)
        val keep = TileCachePolicy.Store(freshUntilEpochSeconds = 100, staleUntilEpochSeconds = 200)
        cache.put("a", ByteArray(4), keep)
        cache.put("b", ByteArray(4), keep)
        cache.put("c", ByteArray(4), keep)
        cache.put("huge", ByteArray(11), keep)
        assertNull(cache.get("a", nowEpochSeconds = 0))
        assertContentEquals(ByteArray(4), cache.get("b", nowEpochSeconds = 0))
        assertContentEquals(ByteArray(4), cache.get("c", nowEpochSeconds = 0))
        assertNull(cache.get("huge", nowEpochSeconds = 0))
    }

    private fun apply(p: TilePlacement, x: Double, y: Double, z: Double): DoubleArray {
        val (qx, qy, qz, qw) = p.orientation.let { listOf(it.x, it.y, it.z, it.w).map(Float::toDouble) }
        val v = doubleArrayOf(x * p.scale, y * p.scale, z * p.scale)
        // v' = v + 2w(q×v) + 2q×(q×v)
        val t = cross(doubleArrayOf(qx, qy, qz), v).map { it * 2 }.toDoubleArray()
        val u = cross(doubleArrayOf(qx, qy, qz), t)
        return DoubleArray(3) { v[it] + qw * t[it] + u[it] + p.translation[it] }
    }

    private fun cross(a: DoubleArray, b: DoubleArray) =
        doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

    private fun assertClose(expected: DoubleArray, actual: DoubleArray) {
        expected.indices.forEach { assertEquals(expected[it], actual[it], absoluteTolerance = 1e-3) }
    }

    private fun littleEndian(value: Int) = ByteArray(4) { (value shr (it * 8)).toByte() }

    private companion object {
        const val GLB_HEADER = 12
        const val EQUATOR = 6378137.0
        const val POLE = 6356752.314245
    }
}
