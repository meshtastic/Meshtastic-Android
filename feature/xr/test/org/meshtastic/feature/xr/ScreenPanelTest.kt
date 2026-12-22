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

import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Quat
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/** The cinema screen panel's design size and the strip under it, as apple's CinemaScreen and its tab strip. */
class ScreenPanelTest {

    @Test
    fun `the city rooftop screen is apple's 1500 by 940 point screen`() {
        // city_rooftop_anchors.json: 2.4 by 1.504 m. 1500 * 1.504 / 2.4 = 940, apple's CinemaScreen.size.
        val (width, height) = screenDesignSize(2.4f, 1.504f)

        assertEquals(1500f, width, TOLERANCE)
        assertEquals(940f, height, TOLERANCE)
    }

    @Test
    fun `the controls strip hangs under the screen's bottom edge and out in front`() {
        // Screen center y 1.49, 1.504 m tall: bottom edge 0.738; less the 0.04 m gap and half of a 0.1 m strip, 0.648.
        val screen = CinemaBoardPose(Vec3(0f, 1.49f, -2.66f), Quat.IDENTITY, 2.4f, 1.504f)

        val strip = controlsStripCenter(screen, 0.1f)

        assertEquals(0f, strip.position.x, TOLERANCE)
        assertEquals(0.648f, strip.position.y, TOLERANCE)
        assertEquals(-2.61f, strip.position.z, TOLERANCE)
    }

    @Test
    fun `on a side wall the strip stands out along that wall's front`() {
        // A screen on the left wall at x -2 turned a quarter about +Y faces +X, so 0.05 m out is x -1.95.
        val screen = CinemaBoardPose(Vec3(-2f, 1.49f, 0f), Quat.aroundY((PI / 2).toFloat()), 2f, 1.2f)

        val strip = controlsStripCenter(screen, 0.1f)

        assertEquals(-1.95f, strip.position.x, TOLERANCE)
        assertEquals(0f, strip.position.z, TOLERANCE)
    }

    @Test
    fun `a strip past a windowsill comes within reach at the same place in view`() {
        // From the eye at 1.15 m to a strip 1.2 m ahead and 0.9 m below it is a 3-4-5 line 1.5 m long; two thirds of it
        // is 0.8 m ahead and 0.6 m below, at two thirds the size.
        val (strip, scale) = inReach(RigidPose(Vec3(0f, 0.25f, -1.2f), Quat.IDENTITY))

        assertEquals(0.55f, strip.position.y, TOLERANCE)
        assertEquals(-0.8f, strip.position.z, TOLERANCE)
        assertEquals(2f / 3f, scale, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-3f
    }
}
