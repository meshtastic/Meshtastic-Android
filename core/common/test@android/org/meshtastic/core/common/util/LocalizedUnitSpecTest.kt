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
package org.meshtastic.core.common.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What the app asks ICU to render. Usage names and the `ms` keyword values are CLDR's (unit preferences: `default`,
 * `rainfall`; `ms` = `metric` | `ussystem`); 3.28084 is feet per metre.
 */
class LocalizedUnitSpecTest {

    @Test
    fun `length and speed ask for CLDR's default usage and rainfall asks for rainfall`() {
        assertEquals(
            IcuUnitsSpec(5.0, IcuUnit.METER, usage = "default", measurementSystemKeyword = "metric"),
            lengthSpec(5.0, MeasurementSystem.METRIC),
        )
        assertEquals(
            IcuUnitsSpec(5.0, IcuUnit.METER_PER_SECOND, usage = "default", measurementSystemKeyword = "metric"),
            speedSpec(5.0, MeasurementSystem.METRIC),
        )
        assertEquals(
            IcuUnitsSpec(12.0, IcuUnit.MILLIMETER, usage = "rainfall", measurementSystemKeyword = "metric"),
            rainfallSpec(12.0, MeasurementSystem.METRIC),
        )
    }

    @Test
    fun `the resolved system rides the ms keyword whatever the locale`() {
        assertEquals("metric", lengthSpec(1.0, MeasurementSystem.METRIC)?.measurementSystemKeyword)
        assertEquals("ussystem", lengthSpec(1.0, MeasurementSystem.IMPERIAL)?.measurementSystemKeyword)
        assertEquals("ussystem", speedSpec(1.0, MeasurementSystem.IMPERIAL)?.measurementSystemKeyword)
        assertEquals("ussystem", rainfallSpec(1.0, MeasurementSystem.IMPERIAL)?.measurementSystemKeyword)
        assertEquals("metric", elevationSpec(1.0, MeasurementSystem.METRIC)?.measurementSystemKeyword)
        assertEquals("ussystem", elevationSpec(1.0, MeasurementSystem.IMPERIAL)?.measurementSystemKeyword)
    }

    @Test
    fun `metric elevation stays in metres and imperial converts to feet`() {
        assertEquals(
            IcuUnitsSpec(2265.0, IcuUnit.METER, usage = null, measurementSystemKeyword = "metric"),
            elevationSpec(2265.0, MeasurementSystem.METRIC),
        )

        val imperial = elevationSpec(2265.0, MeasurementSystem.IMPERIAL)!!
        assertEquals(IcuUnit.FOOT, imperial.unit)
        assertEquals(7431.1, imperial.value, absoluteTolerance = 0.1)
        assertNull(imperial.usage)
    }

    @Test
    fun `non-finite values produce no spec so the caller falls back`() {
        assertNull(lengthSpec(Double.NaN, MeasurementSystem.METRIC))
        assertNull(speedSpec(Double.POSITIVE_INFINITY, MeasurementSystem.METRIC))
        assertNull(rainfallSpec(Double.NEGATIVE_INFINITY, MeasurementSystem.IMPERIAL))
        assertNull(elevationSpec(Double.NaN, MeasurementSystem.METRIC))
        assertNull(elevationSpec(Double.POSITIVE_INFINITY, MeasurementSystem.IMPERIAL))
    }
}
