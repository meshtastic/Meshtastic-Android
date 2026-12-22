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

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Runs [content] on the activity's lifecycle, for a Google map that can move between panes.
 *
 * Navigation gives each scene its own lifecycle and moves the live map when a resize changes the scene. The map
 * registers with the scene it is leaving, stops when that is destroyed, and stays blank.
 */
@Composable
internal fun ActivityLifecycle(content: @Composable () -> Unit) {
    val owner = LocalActivity.current as? LifecycleOwner ?: LocalLifecycleOwner.current
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}
