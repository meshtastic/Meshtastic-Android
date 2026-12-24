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
package org.meshtastic.app.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.ReadOnlyComposable

/** Jetpack XR depends on ARCore, which is proprietary, so the foss flavor runs as a plain 2D app on XR. */
@Composable @NonRestartableComposable
fun AppSpatialShell(content: @Composable () -> Unit) = content()

/** Whether the app draws dark given the theme [setting]'s answer: the same here, where the app has no Full Space. */
@Composable @ReadOnlyComposable
fun xrDarkTheme(setting: Boolean): Boolean = setting
