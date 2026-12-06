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
package org.meshtastic.feature.map.component

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.proto.Waypoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

/** The Locked and Expires rows are each one target, so tapping the label works the switch. */
@OptIn(ExperimentalTestApi::class)
class EditWaypointDialogTest {

    private val myNode = 0x1234ABCD

    private fun ComposeUiTest.setDialog(myNodeNum: Int?, onSend: (Waypoint) -> Unit = {}) = setContent {
        EditWaypointDialog(
            waypoint = Waypoint.Builder().also { wb -> wb.name = "Camp" }.build(),
            displayUnits = MeasurementSystem.METRIC,
            myNodeNum = myNodeNum,
            onSend = onSend,
            onDelete = {},
            onDismissRequest = {},
        )
    }

    @Test
    fun `tapping the Locked label locks the waypoint to our node`() = runComposeUiTest {
        val sent = mutableListOf<Waypoint>()
        setDialog(myNodeNum = myNode) { sent += it }

        onNodeWithText("Locked", useUnmergedTree = true).performClick()
        onNodeWithText("Send").performClick()

        runOnIdle { assertEquals(listOf(myNode), sent.map { it.locked_to }) }
    }

    @Test
    fun `tapping the Expires label sets an expiry eight hours out`() = runComposeUiTest {
        val sent = mutableListOf<Waypoint>()
        setDialog(myNodeNum = myNode) { sent += it }
        val before = Clock.System.now()

        onNodeWithText("Expires", useUnmergedTree = true).performClick()
        onNodeWithText("Send").performClick()
        val after = Clock.System.now()

        runOnIdle {
            val expire = sent.single().expire.toLong()
            assertTrue(expire in (before + 8.hours).epochSeconds..(after + 8.hours).epochSeconds, "expire=$expire")
        }
    }

    @Test
    fun `the Locked row is disabled until our node number is known`() = runComposeUiTest {
        // Locking with no node number would write locked_to = 0, which leaves the waypoint silently unlocked.
        setDialog(myNodeNum = null)

        onNode(hasText("Locked") and isToggleable()).assertIsNotEnabled()
    }
}
