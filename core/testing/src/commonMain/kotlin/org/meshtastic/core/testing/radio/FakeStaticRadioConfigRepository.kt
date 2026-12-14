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
package org.meshtastic.core.testing.radio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig

/**
 * A [RadioConfigRepository] whose flows hold what the constructor was given and ignore writes, for tests that must tell
 * a view model's own state commit from one re-derived from a repository write. [replacedSettings] records each
 * [replaceAllSettings]; [onReplaceAllSettings] may throw or call back into the caller.
 */
class FakeStaticRadioConfigRepository(
    channelSet: ChannelSet = ChannelSet.Builder().build(),
    loraRegionPresetMapFlow: Flow<LoRaRegionPresetMap?> = MutableStateFlow(null),
) : RadioConfigRepository by FakeRadioConfigRepository() {
    val replacedSettings = mutableListOf<List<ChannelSettings>>()
    var onReplaceAllSettings: suspend (List<ChannelSettings>) -> Unit = {}

    override val channelSetFlow: Flow<ChannelSet> = MutableStateFlow(channelSet)
    override val loraRegionPresetMapFlow: Flow<LoRaRegionPresetMap?> = loraRegionPresetMapFlow
    override val localConfigFlow: Flow<LocalConfig> = MutableStateFlow(LocalConfig.Builder().build())
    override val moduleConfigFlow: Flow<LocalModuleConfig> = MutableStateFlow(LocalModuleConfig.Builder().build())

    override suspend fun replaceAllSettings(settingsList: List<ChannelSettings>) {
        replacedSettings += settingsList
        onReplaceAllSettings(settingsList)
    }

    override suspend fun updateChannelSet(settingsList: List<ChannelSettings>?, loraConfig: Config.LoRaConfig?) = Unit

    override suspend fun updateChannelSettings(channel: Channel) = Unit
}
