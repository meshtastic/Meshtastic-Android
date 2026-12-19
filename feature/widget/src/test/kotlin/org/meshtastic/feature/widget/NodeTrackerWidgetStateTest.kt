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
package org.meshtastic.feature.widget

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.NodeTrackerInputs
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.model.widget.asLastKnown
import org.meshtastic.core.model.widget.nodeTrackerState
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class NodeTrackerWidgetStateTest {

    private val ourNode = testNode(OUR_NUM, latitudeI = 476_000_000, longitudeI = -1_223_000_000)
    private val tracked =
        testNode(
            TRACKED_NUM,
            lastHeard = HEARD,
            battery = 76,
            snr = 9.5f,
            rssi = -85,
            latitudeI = 476_100_000,
            longitudeI = -1_223_000_000,
        )

    private fun inputs(vararg extra: Pair<Int, Node>, connected: Boolean = true) = NodeTrackerInputs(
        nodes = mapOf(OUR_NUM to ourNode, TRACKED_NUM to tracked) + extra,
        ourNode = ourNode,
        connectionState = if (connected) ConnectionState.Connected else ConnectionState.Disconnected,
    )

    @Test
    fun `the last reading survives a round trip through Glance state`() {
        val live = assertIs<NodeTrackerWidgetState.Tracking>(nodeTrackerState(TRACKED_NUM, inputs(), HEARD - 1))
        val bareNode = testNode(0x41, hopsAway = -1)
        val bare = assertIs<NodeTrackerWidgetState.Tracking>(nodeTrackerState(0x41, inputs(0x41 to bareNode)))
        val prefs = mutablePreferencesOf()

        assertNull(prefs.lastKnownTracking())
        prefs.storeLastKnown(live.asLastKnown())
        assertEquals(live.asLastKnown(), prefs.lastKnownTracking())
        prefs.storeLastKnown(bare.asLastKnown())
        assertEquals(bare.asLastKnown(), prefs.lastKnownTracking())
    }

    private companion object {
        const val OUR_NUM = 0x10
        const val TRACKED_NUM = 0x20
        const val HEARD = 1_700_000_000
    }
}
