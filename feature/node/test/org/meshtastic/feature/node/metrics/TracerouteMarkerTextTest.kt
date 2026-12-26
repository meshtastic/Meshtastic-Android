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
package org.meshtastic.feature.node.metrics

import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.marker.LineCartesianLayerMarkerTarget
import org.meshtastic.core.ui.theme.GraphColors
import org.meshtastic.core.ui.theme.TracerouteColors
import kotlin.test.Test
import kotlin.test.assertEquals

class TracerouteMarkerTextTest {

    private fun target(vararg points: Pair<Double, androidx.compose.ui.graphics.Color>) =
        object : LineCartesianLayerMarkerTarget {
            override val x = 0.0
            override val canvasX = 0f
            override val points = points.map { (y, color) ->
                LineCartesianLayerMarkerTarget.Point(LineCartesianLayerModel.Entry(0.0, y), 0f, color)
            }
        }

    /** The route colors are translucent, so the marker must not compare them against an opaque copy. */
    @Test
    fun marker_names_each_traceroute_series() {
        val targets =
            listOf(
                target(2.0 to TracerouteColors.OutgoingRoute),
                target(3.0 to TracerouteColors.ReturnRoute),
                target(4.5 to GraphColors.Purple),
            )

        assertEquals(
            "Fwd: 2 hops, Ret: 3 hops, RTT: 4.5 s",
            ChartStyling.coloredMarkerText(targets, ::tracerouteMarkerText).text,
        )
    }
}
