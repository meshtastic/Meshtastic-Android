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

import org.meshtastic.proto.ModuleConfig.AudioConfig.Audio_Baud
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioBitrateOptionsTest {

    // The ESP32_Codec2 library pinned by firmware develop has eight modes: 3200, 2400, 1600, 1400, 1300, 1200, 700,
    // 700B.
    private val libraryModes =
        setOf(
            Audio_Baud.CODEC2_3200,
            Audio_Baud.CODEC2_2400,
            Audio_Baud.CODEC2_1600,
            Audio_Baud.CODEC2_1400,
            Audio_Baud.CODEC2_1300,
            Audio_Baud.CODEC2_1200,
            Audio_Baud.CODEC2_700,
            Audio_Baud.CODEC2_700B,
        )

    @Test
    fun unsupported_offers_exactly_the_library_modes_plus_default() {
        val options = audioBitrateOptions(supportsNewModes = false, selected = Audio_Baud.CODEC2_DEFAULT)
        assertEquals(libraryModes + Audio_Baud.CODEC2_DEFAULT, options.toSet())
    }

    @Test
    fun unsupported_keeps_a_selected_new_mode() {
        val options = audioBitrateOptions(supportsNewModes = false, selected = Audio_Baud.CODEC2_700C)
        assertTrue(Audio_Baud.CODEC2_700C in options)
        assertTrue(Audio_Baud.CODEC2_450 !in options)
    }

    @Test
    fun supported_offers_700c_and_450() {
        val options = audioBitrateOptions(supportsNewModes = true, selected = Audio_Baud.CODEC2_DEFAULT)
        assertTrue(Audio_Baud.CODEC2_700C in options && Audio_Baud.CODEC2_450 in options)
    }
}
