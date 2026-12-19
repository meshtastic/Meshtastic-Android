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
package org.meshtastic.feature.settings.radio.component

import android.media.MediaPlayer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import co.touchlab.kermit.Logger
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.play
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.PlayArrow
import java.io.File

@Suppress("TooGenericExceptionCaught")
@Composable
internal actual fun RingtonePreviewButton(ringtoneInput: String, enabled: Boolean) {
    val context = LocalContext.current
    IconButton(
        onClick = {
            var tempFile: File? = null
            var mediaPlayer: MediaPlayer? = null
            try {
                val file = File.createTempFile("ringtone", ".rtttl", context.cacheDir).also { tempFile = it }
                file.writeText(ringtoneInput)
                val player = MediaPlayer().also { mediaPlayer = it }
                player.setDataSource(file.absolutePath)
                player.prepare()
                player.setOnCompletionListener {
                    it.release()
                    file.delete()
                }
                player.start()
            } catch (e: Exception) {
                mediaPlayer?.release()
                tempFile?.delete()
                Logger.e(e) { "Failed to play ringtone" }
            }
        },
        enabled = enabled,
    ) {
        Icon(MeshtasticIcons.PlayArrow, contentDescription = stringResource(Res.string.play))
    }
}
