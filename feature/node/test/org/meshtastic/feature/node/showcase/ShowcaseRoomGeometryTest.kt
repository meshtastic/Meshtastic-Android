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
package org.meshtastic.feature.node.showcase

import kotlin.test.Test
import kotlin.test.assertEquals

class ShowcaseRoomGeometryTest {

    /** Each table's anchor in apple's Showcase.usda, which the fallback room is measured from. */
    private val tableAnchors =
        mapOf(
            ShowcaseAnchor.TABLE_1 to ShowcaseVec3(-0.25f, 0.9533f, -0.985f),
            ShowcaseAnchor.TABLE_2 to ShowcaseVec3(-0.25f, 1.07f, -1.335f),
            ShowcaseAnchor.TABLE_3 to ShowcaseVec3(-0.25f, 1.1867f, -1.685f),
            ShowcaseAnchor.TABLE_4 to ShowcaseVec3(-0.25f, 1.3033f, -2.035f),
            ShowcaseAnchor.TABLE_5 to ShowcaseVec3(-0.25f, 1.42f, -2.385f),
        )

    @Test
    fun `the tables step up and back from the viewer to the back wall`() {
        for ((anchor, expected) in tableAnchors) {
            val distance = ShowcaseRoomGeometry.defaultPose(anchor).position.distanceTo(expected)
            assertEquals(0f, distance, 1e-4f, "$anchor")
        }
    }

    @Test
    fun `a found surface wins and only the anchors without one fall back to the room`() {
        val desk = ShowcasePose(ShowcaseVec3(1f, 2f, 3f))

        val resolved = ShowcaseRoomGeometry.resolve(mapOf(ShowcaseAnchor.TABLE_5 to desk))

        assertEquals(desk, resolved.poses[ShowcaseAnchor.TABLE_5])
        assertEquals(ShowcaseAnchor.entries - ShowcaseAnchor.TABLE_5, resolved.missing)
        assertEquals(
            (ShowcaseAnchor.entries - ShowcaseAnchor.TABLE_5).associateWith(ShowcaseRoomGeometry::defaultPose),
            resolved.poses - ShowcaseAnchor.TABLE_5,
        )
    }
}
