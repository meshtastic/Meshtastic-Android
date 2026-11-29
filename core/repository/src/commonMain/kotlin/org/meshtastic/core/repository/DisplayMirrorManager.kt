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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.sdk.DisplayImage

/**
 * Holds the connected device's mirrored display while mirroring is enabled (see `AdminMessage.set_display_mirror`). The
 * SDK reassembles, validates and composites the frames; this publishes its image for the UI.
 */
interface DisplayMirrorManager {
    /** Latest complete frame, or null before the first one arrives. */
    val frame: StateFlow<DisplayImage?>

    /** Latest complete color palette, or null when the device renders monochrome. */
    val palette: StateFlow<DisplayPalette?>

    /** Publishes the SDK's current display image. */
    fun handleImage(image: DisplayImage)

    /** Publishes a complete palette from the SDK. */
    fun handlePalette(palette: DisplayPalette)

    /**
     * Clears the latest frame. Call when a session ends or a fresh mirror UI opens, so a previous device's final screen
     * is never shown as if live. The palette outlives a reset because the device sends it once per connection.
     */
    fun reset()
}
