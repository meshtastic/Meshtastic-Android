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
package org.meshtastic.feature.xr.showcase

import org.meshtastic.feature.node.showcase.ShowcaseAnchor
import org.meshtastic.feature.node.showcase.ShowcaseVec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Expected poses are hand arithmetic from the surface's center, extents and the five-row split. */
class ShowcaseSurfacesTest {
    private fun desk(x: Float, z: Float, width: Float, depth: Float, yaw: Float = 0f) =
        ShowcaseSurface(ShowcaseSurfaceKind.TABLE, ShowcaseVec3(x, 0.75f, z), width, depth, yaw)

    private fun wall(x: Float, z: Float, width: Float, height: Float, yaw: Float = 0f, y: Float = 1.5f) =
        ShowcaseSurface(ShowcaseSurfaceKind.WALL, ShowcaseVec3(x, y, z), width, height, yaw)

    private fun assertNear(expected: Float, actual: Float) =
        assertTrue(abs(expected - actual) < 1e-4f, "expected $expected, was $actual")

    // A 0.6 m deep desk splits into rows 0.12 m apart; the front row's middle is 0.06 m in from the front edge.
    @Test
    fun `the front row stands nearest the viewer and the back row farthest`() {
        val plan = ShowcaseSurfaces.plan(listOf(desk(0f, -1f, width = 1.2f, depth = 0.6f)))
        assertNear(-0.76f, plan.found.getValue(ShowcaseAnchor.TABLE_1).position.z)
        assertNear(-1.24f, plan.found.getValue(ShowcaseAnchor.TABLE_5).position.z)
        assertNear(0.75f, plan.found.getValue(ShowcaseAnchor.TABLE_3).position.y)
    }

    @Test
    fun `a row is the desk width less its margins and never longer than a room table`() {
        assertNear(1.1f, ShowcaseSurfaces.plan(listOf(desk(0f, -1f, width = 1.2f, depth = 0.6f))).rowLength)
        assertNear(1.8f, ShowcaseSurfaces.plan(listOf(desk(0f, -1f, width = 2.4f, depth = 0.6f))).rowLength)
    }

    // Turned a quarter, the plane's depth runs across the viewer, so the long side becomes the row.
    @Test
    fun `a desk whose plane is turned a quarter still faces the viewer with its long side`() {
        val plan = ShowcaseSurfaces.plan(listOf(desk(0f, -1f, width = 0.6f, depth = 1.2f, yaw = (PI / 2).toFloat())))
        assertNear(1.1f, plan.rowLength)
        assertNear(-0.76f, plan.found.getValue(ShowcaseAnchor.TABLE_1).position.z)
        assertNear(0f, plan.found.getValue(ShowcaseAnchor.TABLE_1).position.x)
    }

    @Test
    fun `the biggest desk in reach wins and one out of reach or too small is left to the fallback`() {
        val plan =
            ShowcaseSurfaces.plan(
                listOf(
                    desk(0f, -4f, width = 3f, depth = 1f),
                    desk(0f, -1f, width = 0.3f, depth = 0.6f),
                    desk(0.3f, -1f, width = 1f, depth = 0.5f),
                ),
            )
        assertNear(0.3f, plan.found.getValue(ShowcaseAnchor.TABLE_1).position.x)
        assertNull(ShowcaseSurfaces.plan(listOf(desk(0f, -4f, width = 3f, depth = 1f))).found[ShowcaseAnchor.TABLE_1])
    }

    // Top of the wall is 1.5 + 1.2 = 2.7; less half the rack, 2.25, which the 2.2 m rack height caps.
    @Test
    fun `the rack hangs on a wall facing the viewer just off its face`() {
        val rack =
            ShowcaseSurfaces.plan(listOf(wall(0.5f, -2.5f, width = 3f, height = 2.4f)))
                .found
                .getValue(ShowcaseAnchor.WALL_RACK)
        assertNear(0.5f, rack.position.x)
        assertNear(2.2f, rack.position.y)
        assertNear(-2.49f, rack.position.z)
    }

    // The wall spans 2.35 to 3.25 m; capped at 2.2 m the rack spans 1.75 to 2.65 m, hanging below it.
    @Test
    fun `a high wall the rack height cap would hang the rack below takes no rack`() {
        val plan = ShowcaseSurfaces.plan(listOf(wall(0f, -2.5f, width = 3f, height = 0.9f, y = 2.8f)))
        assertNull(plan.found[ShowcaseAnchor.WALL_RACK])
    }

    @Test
    fun `a wall facing away from the viewer or too narrow takes no rack`() {
        val plan =
            ShowcaseSurfaces.plan(
                listOf(
                    wall(0f, -2.5f, width = 3f, height = 2.4f, yaw = PI.toFloat()),
                    wall(0f, -2f, width = 2.5f, height = 2.4f),
                ),
            )
        assertEquals(emptyMap(), plan.found)
    }
}
