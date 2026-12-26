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
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.PI
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

/** A soft two-note sound, played on the device [context] belongs to. */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class GlassesCue(context: Context, attributes: AudioAttributes, firstHz: Double, secondHz: Double) {

    private val samples = note(firstHz) + note(secondHz)

    private val track: AudioTrack =
        AudioTrack.Builder()
            .setContext(context)
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * Short.SIZE_BYTES)
            .build()
            .also { it.write(samples, 0, samples.size) }

    fun play() {
        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
        track.reloadStaticData()
        track.play()
    }

    fun release() = track.release()

    companion object {
        private const val SAMPLE_RATE = 48_000
        private const val NOTE_SAMPLES = SAMPLE_RATE / 8
        private const val VOLUME = 0.25

        val LENGTH = 250.milliseconds

        /** Each note swells and fades, so it neither clicks nor startles. */
        private fun note(hz: Double) = ShortArray(NOTE_SAMPLES) { i ->
            val swell = sin(PI * i / NOTE_SAMPLES)
            (sin(2 * PI * hz * i / SAMPLE_RATE) * swell * VOLUME * Short.MAX_VALUE).toInt().toShort()
        }
    }
}
