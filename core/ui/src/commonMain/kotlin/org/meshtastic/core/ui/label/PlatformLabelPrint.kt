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
package org.meshtastic.core.ui.label

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontFamily
import org.meshtastic.core.ui.util.isBluetoothSupported

/** True where the app can reach a Niimbot label printer over Bluetooth LE, so share screens offer Print only there. */
internal expect val platformLabelPrintSupported: Boolean

/** The bold condensed face labeltastic's bands use, so the band's words stand tall instead of being squeezed. */
internal expect fun labelBandFont(): FontFamily

/** Whether to offer Print label here: only where the app can reach the printer and the device has Bluetooth LE. */
@Composable
fun isLabelPrintSupported(): Boolean {
    val bluetoothSupported = isBluetoothSupported()
    return platformLabelPrintSupported && bluetoothSupported
}
