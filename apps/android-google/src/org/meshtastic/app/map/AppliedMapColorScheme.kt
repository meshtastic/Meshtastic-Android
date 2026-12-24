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
package org.meshtastic.app.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.luminance
import com.google.maps.android.compose.ComposeMapColorScheme

/**
 * The Google map color scheme for the applied theme, read from the surface in use, so a map follows the app's theme
 * setting and Full Space on Android XR and not only the system.
 */
@Composable
@ReadOnlyComposable
internal fun appliedMapColorScheme(): ComposeMapColorScheme =
    if (MaterialTheme.colorScheme.surface.luminance() < DARK_SURFACE_LUMINANCE) {
        ComposeMapColorScheme.DARK
    } else {
        ComposeMapColorScheme.LIGHT
    }

private const val DARK_SURFACE_LUMINANCE = 0.5f
