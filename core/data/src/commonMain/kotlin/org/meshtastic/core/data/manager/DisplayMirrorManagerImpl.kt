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
package org.meshtastic.core.data.manager

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.repository.DisplayMirrorManager
import org.meshtastic.proto.DisplayPalette
import org.meshtastic.sdk.DisplayImage

/** This singleton outlives a session, so [reset] must be called when one ends. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class DisplayMirrorManagerImpl : DisplayMirrorManager {

    override val frame: StateFlow<DisplayImage?>
        field: MutableStateFlow<DisplayImage?> = MutableStateFlow(null)

    override val palette: StateFlow<DisplayPalette?>
        field: MutableStateFlow<DisplayPalette?> = MutableStateFlow(null)

    override fun handleImage(image: DisplayImage) {
        frame.value = image
    }

    override fun handlePalette(palette: DisplayPalette) {
        if (palette.regions.size > MAX_PALETTE_REGIONS) {
            Logger.w { "DisplayMirror: dropping palette ${palette.signature} with ${palette.regions.size} regions" }
            return
        }
        this.palette.value = palette
    }

    override fun reset() {
        frame.value = null
    }

    private companion object {
        // The firmware's region table caps at 48; anything past this is a bug or an attack.
        const val MAX_PALETTE_REGIONS = 512
    }
}
