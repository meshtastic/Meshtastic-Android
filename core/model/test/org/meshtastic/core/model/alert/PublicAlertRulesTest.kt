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
package org.meshtastic.core.model.alert

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.public_alerts_area_on_map
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PublicAlertRulesTest {

    @Test
    fun empty_area_contains_no_point() {
        assertFalse(AlertArea().contains(0.0, 0.0))
    }

    @Test
    fun an_outline_without_a_name_is_not_called_missing() {
        val outline = listOf(AlertPoint(34.8, -99.1), AlertPoint(34.9, -99.0), AlertPoint(34.7, -98.7))

        val name = PublicAlert(alertId = 1, revision = 1, area = AlertArea(polygon = outline)).areaName()

        assertEquals(UiText.Resource(Res.string.public_alerts_area_on_map), name)
    }

    @Test
    fun polygon_contains_only_points_inside_it() {
        val square =
            AlertArea(
                polygon =
                listOf(AlertPoint(0.0, 0.0), AlertPoint(0.0, 1.0), AlertPoint(1.0, 1.0), AlertPoint(1.0, 0.0)),
            )

        assertTrue(square.contains(0.5, 0.5))
        assertFalse(square.contains(1.5, 0.5))
        assertFalse(square.contains(0.5, -0.5))
    }
}
