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
package org.meshtastic.core.prefs.emoji

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.CustomEmojiDataStore
import org.meshtastic.core.prefs.store.intPrefsKey
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.CustomEmojiPrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CustomEmojiPrefsImpl(private val dataStore: CustomEmojiDataStore, dispatchers: CoroutineDispatchers) :
    CustomEmojiPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val customEmojiFrequency: StateFlow<String?> =
        dataStore.data.map { it[KEY_EMOJI_FREQ_PREF] }.stateIn(scope, SharingStarted.Eagerly, null)

    override val preferredSkinToneIndex: StateFlow<Int> =
        dataStore.data.map { it[KEY_SKIN_TONE_PREF] ?: 0 }.stateIn(scope, SharingStarted.Eagerly, 0)

    override fun setCustomEmojiFrequency(frequency: String?) {
        scope.launch {
            dataStore.edit { prefs ->
                if (frequency == null) {
                    prefs.remove(KEY_EMOJI_FREQ_PREF)
                } else {
                    prefs[KEY_EMOJI_FREQ_PREF] = frequency
                }
            }
        }
    }

    override fun setPreferredSkinToneIndex(index: Int) {
        scope.launch { dataStore.edit { prefs -> prefs[KEY_SKIN_TONE_PREF] = index } }
    }

    companion object {
        const val KEY_EMOJI_FREQ = "pref_key_custom_emoji_freq"
        val KEY_EMOJI_FREQ_PREF = stringPrefsKey(KEY_EMOJI_FREQ)
        val KEY_SKIN_TONE_PREF = intPrefsKey("pref_key_skin_tone")
    }
}
