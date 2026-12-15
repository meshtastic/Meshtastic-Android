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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.geofence_alerts_opt_in
import org.meshtastic.core.resources.getString
import org.meshtastic.proto.Waypoint
import kotlin.test.Test
import kotlin.test.assertEquals

/** The alerts opt-in row draws a handler-less Switch, so the row itself has to carry the switch semantics and click. */
@OptIn(ExperimentalTestApi::class)
class WaypointInfoDialogAlertsTest {

    private val waypoint = Waypoint.Builder().also { it.name = "Camp" }.build()

    private fun ComposeUiTest.showDialog(alertsEnabled: () -> Boolean, onToggleAlerts: (Boolean) -> Unit = {}) =
        setContent {
            WaypointInfoDialog(
                waypoint = waypoint,
                displayUnits = MeasurementSystem.METRIC,
                alertsEnabled = alertsEnabled(),
                onToggleAlerts = onToggleAlerts,
                onDismissRequest = {},
            )
        }

    @Test
    fun `the alerts row announces a switch that tracks alertsEnabled`() = runComposeUiTest {
        var alertsEnabled by mutableStateOf(true)
        showDialog(alertsEnabled = { alertsEnabled })

        val row = onNodeWithText(getString(Res.string.geofence_alerts_opt_in))
        val switch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        row.assert(switch).assertIsOn()

        alertsEnabled = false
        row.assert(switch).assertIsOff()
    }

    @Test
    fun `clicking the alerts row asks for the opposite state`() = runComposeUiTest {
        val requested = mutableListOf<Boolean>()
        showDialog(alertsEnabled = { false }, onToggleAlerts = { requested += it })

        onNodeWithText(getString(Res.string.geofence_alerts_opt_in)).performClick()

        runOnIdle { assertEquals(listOf(true), requested) }
    }
}
