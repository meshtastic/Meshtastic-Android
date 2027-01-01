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
package org.meshtastic.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi

/** Audio focus belongs to the phone, so it is asked of the host device rather than the glasses [context]. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class GlassesAudioFocus(private val context: Context, private val onLost: () -> Unit) : GlassesReadout.Focus {

    private val audioManager by lazy {
        context.createDeviceContext(Context.DEVICE_ID_DEFAULT).getSystemService(AudioManager::class.java)
    }

    private var held = false

    // Lasting focus, as the glasses route taps to its holder between messages too.
    private val request =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(SPEECH_ATTRIBUTES)
            // Speech under other audio is not understood, so losing focus in any way ends the message.
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                held = change > 0
                if (!held) onLost()
            }
            .build()

    override fun request(): Boolean {
        if (!held) held = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    override fun abandon() {
        audioManager.abandonAudioFocusRequest(request)
        held = false
    }

    companion object {
        val SPEECH_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
    }
}
