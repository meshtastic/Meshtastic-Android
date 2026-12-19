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

import androidx.compose.runtime.staticCompositionLocalOf

/** Opens the 3D terrain map centered on a node, by its number. Null where the host has no 3D map to open. */
@Suppress("CompositionLocalAllowlist") // A host-provided capability, like the barcode and NFC providers.
val LocalShowNodeIn3d = staticCompositionLocalOf<((nodeNum: Int) -> Unit)?> { null }
