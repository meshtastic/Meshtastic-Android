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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.qr_code_save_failed
import org.meshtastic.core.resources.qr_code_saved

internal const val QR_PNG_FILE_NAME = "meshtastic-qr.png"
private const val PNG_MIME_TYPE = "image/png"

// Skia's Image and Data own native memory, so each is closed as soon as its bytes are copied out.
internal fun ImageBitmap.encodePng(): ByteArray {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    try {
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "PNG encode failed" }
        try {
            return data.bytes
        } finally {
            data.close()
        }
    } finally {
        image.close()
    }
}

/** Saves the image as a PNG through the file dialog, or shares the text where the browser has a share sheet for it. */
@Composable
actual fun rememberShareTextWithImage(): (text: String, subject: String, image: ImageBitmap) -> Unit {
    val share = rememberShareText()
    val savesImage = shareSavesImage()
    var pending by remember { mutableStateOf<ImageBitmap?>(null) }
    val showToast = rememberShowToast()
    val save =
        rememberFileExporter(
            content = { pending?.encodePng() },
            onResult = { saved ->
                showToast(getStringSuspend(if (saved) Res.string.qr_code_saved else Res.string.qr_code_save_failed))
            },
        )
    return remember(share, save, savesImage) {
        { text, subject, image ->
            if (savesImage) {
                pending = image
                save(QR_PNG_FILE_NAME, PNG_MIME_TYPE)
            } else {
                share(text, subject)
            }
        }
    }
}
