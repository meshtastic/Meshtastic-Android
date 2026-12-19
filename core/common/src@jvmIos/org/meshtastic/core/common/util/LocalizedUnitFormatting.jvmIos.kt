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

// No ICU units data on desktop or iOS; callers render the hand-rolled fallback. icu4j (~14 MB) could bring the
// desktop to parity and is left as a deliberate follow-up.
actual fun formatLengthLocalized(meters: Double, system: MeasurementSystem): String? = null

actual fun formatElevationLocalized(meters: Double, system: MeasurementSystem): String? = null

actual fun formatSpeedLocalized(metersPerSecond: Double, system: MeasurementSystem): String? = null

actual fun formatRainfallLocalized(millimeters: Double, system: MeasurementSystem): String? = null
