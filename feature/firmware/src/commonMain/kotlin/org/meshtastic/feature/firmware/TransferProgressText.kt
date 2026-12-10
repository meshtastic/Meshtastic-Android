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
package org.meshtastic.feature.firmware

import org.meshtastic.core.common.util.formatByteSize
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_update_downloading
import org.meshtastic.core.resources.firmware_update_transfer_percent
import org.meshtastic.core.resources.firmware_update_transfer_progress

private const val PERCENT_MAX = 100

/**
 * Runs [download], publishing [FirmwareUpdateState.Downloading] from zero with [message] and the percent as details.
 */
internal suspend fun <T> downloadWithProgress(
    updateState: (FirmwareUpdateState) -> Unit,
    message: UiText = UiText.Resource(Res.string.firmware_update_downloading),
    download: suspend (onProgress: (Float) -> Unit) -> T,
): T {
    updateState(FirmwareUpdateState.Downloading(ProgressState(message, 0f)))
    return download { progress ->
        updateState(FirmwareUpdateState.Downloading(ProgressState(message, progress, formatTransferPercent(progress))))
    }
}

/** Formats download or transfer progress as a translated bare percentage, e.g. `"42%"` in English. */
internal fun formatTransferPercent(progress: Float): UiText =
    UiText.Resource(Res.string.firmware_update_transfer_percent, (progress * PERCENT_MAX).toInt())

/**
 * Formats firmware-transfer progress as translated detail text, e.g. `"42% (12.60 kB/s, ETA: 5s)"` in English, with the
 * rate in decimal units.
 *
 * When [bytesPerSecond] is non-positive (no throughput sample yet) only the percentage is returned — no empty
 * parentheses. Shared by the ESP32 OTA and Nordic DFU update handlers, which differ only in how they obtain the inputs.
 */
internal fun formatTransferProgress(progress: Float, totalBytes: Int, bytesPerSecond: Long): UiText {
    if (bytesPerSecond <= 0L) return formatTransferPercent(progress)
    val percent = (progress * PERCENT_MAX).toInt()
    val bytesSent = (progress * totalBytes).toLong()
    val etaSeconds = ((totalBytes - bytesSent).toFloat() / bytesPerSecond).toInt()
    return UiText.Resource(
        Res.string.firmware_update_transfer_progress,
        percent,
        formatByteSize(bytesPerSecond),
        etaSeconds,
    )
}
