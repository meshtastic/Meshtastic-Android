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

import android.icu.util.MeasureUnit

/**
 * ICU units this engine renders. `android.icu` classes are touched only behind the SDK guard and inside `runCatching` —
 * under a plain host-test JVM the stub `android.jar` leaves ICU statics null and its methods throwing, and either must
 * land the caller on the fallback, never crash.
 */
internal enum class IcuUnit {
    METER,
    FOOT,
    METER_PER_SECOND,
    MILLIMETER,
    ;

    fun toMeasureUnit(): MeasureUnit = when (this) {
        METER -> MeasureUnit.METER
        FOOT -> MeasureUnit.FOOT
        METER_PER_SECOND -> MeasureUnit.METER_PER_SECOND
        MILLIMETER -> MeasureUnit.MILLIMETER
    }
}

/** What this app asks ICU to render, before any locale or `android.icu` object is involved. */
internal data class IcuUnitsSpec(
    val value: Double,
    val unit: IcuUnit,
    /** CLDR unit-preference usage; null pins [unit] as given. */
    val usage: String?,
    /** The `ms` Unicode keyword value that makes CLDR's unit choice agree with the resolved system. */
    val measurementSystemKeyword: String,
)

private fun MeasurementSystem.keyword(): String = when (this) {
    MeasurementSystem.METRIC -> "metric"
    MeasurementSystem.IMPERIAL -> "ussystem"
}

private fun usageSpec(value: Double, system: MeasurementSystem, unit: IcuUnit, usage: String): IcuUnitsSpec? =
    if (value.isFinite()) IcuUnitsSpec(value, unit, usage, system.keyword()) else null

internal fun lengthSpec(meters: Double, system: MeasurementSystem) =
    usageSpec(meters, system, IcuUnit.METER, usage = "default")

internal fun speedSpec(metersPerSecond: Double, system: MeasurementSystem) =
    usageSpec(metersPerSecond, system, IcuUnit.METER_PER_SECOND, usage = "default")

internal fun rainfallSpec(millimeters: Double, system: MeasurementSystem) =
    usageSpec(millimeters, system, IcuUnit.MILLIMETER, usage = "rainfall")

/**
 * Elevation is pinned to the small unit at any magnitude, so the value is converted here and ICU sees only feet or
 * metres.
 */
internal fun elevationSpec(meters: Double, system: MeasurementSystem): IcuUnitsSpec? {
    if (!meters.isFinite()) return null

    @Suppress("MagicNumber")
    val value = if (system == MeasurementSystem.METRIC) meters else meters * 3.28084
    val unit = if (system == MeasurementSystem.METRIC) IcuUnit.METER else IcuUnit.FOOT
    return IcuUnitsSpec(value, unit, usage = null, measurementSystemKeyword = system.keyword())
}
