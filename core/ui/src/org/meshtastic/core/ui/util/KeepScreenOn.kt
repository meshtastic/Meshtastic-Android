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

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn

/**
 * Keeps the screen awake while [enabled] is true, through Compose's own [keepScreenOn]. It is a modifier, so this
 * places a zero-size node in the caller's layout while [enabled].
 */
@Composable
@Suppress("ModifierMissing") // there is no layout to style: the node is zero-size
fun KeepScreenOn(enabled: Boolean) {
    if (enabled) Spacer(Modifier.keepScreenOn())
}
