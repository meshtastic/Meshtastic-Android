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
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.DeviceUIConfig
import org.meshtastic.proto.FileInfo
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.ModuleConfig

/**
 * A test double for [RadioConfigRepository] backed by in-memory [kotlinx.coroutines.flow.MutableStateFlow]s.
 *
 * All mutator methods update the underlying state flows synchronously so tests can observe changes immediately.
 * [deviceProfileFlow] is derived from [localConfigFlow], [moduleConfigFlow], and the current channel set.
 */
@Suppress("TooManyFunctions")
class FakeRadioConfigRepository :
    BaseFake(),
    RadioConfigRepository {

    data class ChannelSetUpdate(val settingsList: List<ChannelSettings>?, val loraConfig: Config.LoRaConfig?)

    private val channelSetBacking = mutableStateFlow(ChannelSet.Builder().build())
    override val channelSetFlow: Flow<ChannelSet> = channelSetBacking

    private val localConfigBacking = mutableStateFlow(LocalConfig.Builder().build())
    override val localConfigFlow: Flow<LocalConfig> = localConfigBacking

    private val moduleConfigBacking = mutableStateFlow(LocalModuleConfig.Builder().build())

    /** Replaces [moduleConfigFlow] with a flow the test emits on itself, e.g. one without replay. */
    var moduleConfigFlowOverride: Flow<LocalModuleConfig>? = null

    override val moduleConfigFlow: Flow<LocalModuleConfig>
        get() = moduleConfigFlowOverride ?: moduleConfigBacking

    private val deviceProfileBacking = mutableStateFlow(DeviceProfile.Builder().build())
    override val deviceProfileFlow: Flow<DeviceProfile> = deviceProfileBacking
    val currentDeviceProfile: DeviceProfile
        get() = deviceProfileBacking.value

    private val deviceUIConfigBacking = mutableStateFlow<DeviceUIConfig?>(null)
    override val deviceUIConfigFlow: Flow<DeviceUIConfig?> = deviceUIConfigBacking

    override val fileManifestFlow: Flow<List<FileInfo>> = flowOf(emptyList())

    private val loraRegionPresetMapBacking = mutableStateFlow<LoRaRegionPresetMap?>(null)
    override val loraRegionPresetMapFlow: Flow<LoRaRegionPresetMap?> = loraRegionPresetMapBacking

    val currentChannelSet: ChannelSet
        get() = channelSetBacking.value

    val currentLocalConfig: LocalConfig
        get() = localConfigBacking.value

    val currentModuleConfig: LocalModuleConfig
        get() = moduleConfigBacking.value

    /**
     * Last [Config] passed to [setLocalConfig] (null until called). Tests should use [setLocalConfigDirect] to drive
     * state.
     */
    var lastSetLocalConfig: Config? = null
        private set

    /** Last [ModuleConfig] passed to [setLocalModuleConfig] (null until called). */
    var lastSetModuleConfig: ModuleConfig? = null
        private set

    /** Arguments supplied to [updateChannelSet], in call order. */
    val channelSetUpdates = mutableListOf<ChannelSetUpdate>()

    /** Channels passed to [updateChannelSettings], in call order. */
    val channelSettingsUpdates = mutableListOf<Channel>()

    /** Number of times [clearLocalConfig] was called. */
    var clearLocalConfigCount: Int = 0
        private set

    init {
        registerResetAction {
            lastSetLocalConfig = null
            lastSetModuleConfig = null
            reconcileConversationsCount = 0
            channelSetUpdates.clear()
            channelSettingsUpdates.clear()
            clearLocalConfigCount = 0
        }
    }

    override suspend fun clearChannelSet() {
        channelSetBacking.value = ChannelSet.Builder().build()
    }

    override suspend fun replaceAllSettings(settingsList: List<ChannelSettings>) {
        updateChannelSet(settingsList = settingsList, loraConfig = null)
    }

    override suspend fun updateChannelSet(settingsList: List<ChannelSettings>?, loraConfig: Config.LoRaConfig?) {
        channelSetUpdates += ChannelSetUpdate(settingsList, loraConfig)
        val current = channelSetBacking.value
        channelSetBacking.value =
            current
                .newBuilder()
                .also { wb ->
                    wb.settings = settingsList ?: current.settings
                    wb.lora_config = loraConfig ?: current.lora_config
                }
                .build()
    }

    /** Number of times [reconcileConversations] was called. */
    var reconcileConversationsCount: Int = 0
        private set

    override suspend fun reconcileConversations() {
        reconcileConversationsCount++
    }

    override suspend fun updateChannelSettings(channel: Channel) {
        channelSettingsUpdates += channel
        val current = channelSetBacking.value.settings.toMutableList()
        while (current.size <= channel.index) current.add(ChannelSettings.Builder().build())
        current[channel.index] = channel.settings ?: ChannelSettings.Builder().build()
        channelSetBacking.value = channelSetBacking.value.newBuilder().also { wb -> wb.settings = current }.build()
    }

    override suspend fun clearLocalConfig() {
        clearLocalConfigCount++
        localConfigBacking.value = LocalConfig.Builder().build()
    }

    override suspend fun setLocalConfig(config: Config) {
        lastSetLocalConfig = config
    }

    override suspend fun clearLocalModuleConfig() {
        moduleConfigBacking.value = LocalModuleConfig.Builder().build()
    }

    override suspend fun setLocalModuleConfig(config: ModuleConfig) {
        lastSetModuleConfig = config
    }

    /** Directly sets the [LocalConfig] without merging (preferred for test setup). */
    fun setLocalConfigDirect(config: LocalConfig) {
        localConfigBacking.value = config
    }

    /** Directly sets the [LocalModuleConfig] without merging (preferred for test setup). */
    fun setLocalModuleConfigDirect(config: LocalModuleConfig) {
        moduleConfigBacking.value = config
    }

    /** Directly sets the combined [DeviceProfile] emitted by [deviceProfileFlow]. */
    fun setDeviceProfile(profile: DeviceProfile) {
        deviceProfileBacking.value = profile
    }

    /** Directly sets the [ChannelSet] (bypasses [updateChannelSettings]/[replaceAllSettings]). */
    fun setChannelSet(channelSet: ChannelSet) {
        channelSetBacking.value = channelSet
    }
}
