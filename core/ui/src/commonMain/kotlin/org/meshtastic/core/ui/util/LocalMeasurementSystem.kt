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

package org.meshtastic.core.ui.util

import androidx.compose.runtime.compositionLocalOf
import org.meshtastic.core.common.util.MeasurementSystem

/**
 * The user's display measurement system, provided once at the app root (see MeshtasticAppShell) so distance and
 * elevation readouts need no graph lookup. Previews and tests that do not provide it render metric.
 */
@Suppress("CompositionLocalAllowlist")
val LocalMeasurementSystem = compositionLocalOf { MeasurementSystem.METRIC }
