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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.window.DialogProperties

/** Opens a window for a dialog's content. */
typealias DialogHost =
    @Composable (onDismissRequest: () -> Unit, properties: DialogProperties, content: @Composable () -> Unit) -> Unit

/** Null keeps each dialog's own platform window; the XR shell provides one that elevates dialogs in Full Space. */
@Suppress("CompositionLocalAllowlist") // Platform window seam, matching LocalOpenDeskTable.
val LocalDialogHost = staticCompositionLocalOf<DialogHost?> { null }
