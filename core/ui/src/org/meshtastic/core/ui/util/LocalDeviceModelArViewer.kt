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
import org.meshtastic.core.model.ScreenColors
import org.meshtastic.sdk.DisplayImage

/** Null where there is no AR runtime at all: desktop and the foss flavor. */
@Suppress("CompositionLocalAllowlist") // A host-provided capability, like the barcode and NFC providers.
val LocalDeviceModelArViewer = staticCompositionLocalOf<DeviceModelArViewer?> { null }

/** Places a device's real-size GLB model in the camera view. */
interface DeviceModelArViewer {
    /** False on a phone the AR runtime has ruled out. Asked when a model opens, never at app start. */
    @Composable fun isAvailable(): Boolean

    /**
     * [notice] is the model's own copyright line, shown with it. With [screenMin]/[screenMax] (the display glass, in
     * model coordinates) and a [screenFrame], the live device screen is drawn on the model, in [screenColors] when the
     * model declares its panel's ink. [banana] is the banana's GLB, standing beside the model at its real size while
     * [bananaShown]; [onBananaShownChange] shows or hides it. [onToggleChirpy] swaps the model for Chirpy or back,
     * after which [glb], [title] and [notice] are the new model's. [onScreenInput] sends the device behind the live
     * screen a firmware input event with its touch coordinates in display pixels; null while the device takes none.
     */
    @Composable
    @Suppress("LongParameterList")
    fun Content(
        glb: ByteArray,
        title: String,
        notice: String?,
        onDismiss: () -> Unit,
        screenMin: FloatArray?,
        screenMax: FloatArray?,
        screenFrame: DisplayImage?,
        screenColors: ScreenColors?,
        banana: ByteArray?,
        bananaShown: Boolean,
        onBananaShownChange: (Boolean) -> Unit,
        onToggleChirpy: () -> Unit,
        onScreenInput: ((eventCode: Int, touchX: Int, touchY: Int) -> Unit)?,
    )
}
