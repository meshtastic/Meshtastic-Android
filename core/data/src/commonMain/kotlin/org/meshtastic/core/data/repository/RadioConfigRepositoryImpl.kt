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
package org.meshtastic.core.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.meshtastic.core.data.datasource.SwitchingChannelSetDataSource
import org.meshtastic.core.datastore.LocalConfigDataSource
import org.meshtastic.core.datastore.ModuleConfigDataSource
import org.meshtastic.core.model.util.getChannelUrl
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioInterfaceService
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
import org.meshtastic.sdk.ConfigBundle

/**
 * Class responsible for radio configuration data. Combines access to [nodeDB], [ChannelSet], [LocalConfig] &
 * [LocalModuleConfig].
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Suppress("TooManyFunctions") // All functions mandated by RadioConfigRepository interface; logically grouped by concern
open class RadioConfigRepositoryImpl(
    nodeDB: NodeRepository,
    private val channelSetDataSource: SwitchingChannelSetDataSource,
    private val localConfigDataSource: LocalConfigDataSource,
    private val moduleConfigDataSource: ModuleConfigDataSource,
    radioInterfaceService: RadioInterfaceService,
) : RadioConfigRepository {

    /** Flow representing the [ChannelSet] data store. */
    override val channelSetFlow: Flow<ChannelSet> = channelSetDataSource.channelSetFlow

    /** Clears the [ChannelSet] data in the data store. */
    override suspend fun clearChannelSet() {
        channelSetDataSource.clearChannelSet()
    }

    /** Replaces the [ChannelSettings] list with a new [settingsList]. */
    override suspend fun replaceAllSettings(settingsList: List<ChannelSettings>) {
        channelSetDataSource.replaceAllSettings(settingsList)
    }

    override suspend fun updateChannelSet(settingsList: List<ChannelSettings>?, loraConfig: Config.LoRaConfig?) {
        channelSetDataSource.updateChannelSet(settingsList, loraConfig)
    }

    override suspend fun reconcileConversations() {
        channelSetDataSource.reconcileConversations()
    }

    /**
     * Updates the [ChannelSettings] list with the provided channel and returns the index of the admin channel after the
     * update (if not found, returns 0).
     *
     * @param channel The [Channel] provided.
     * @return the index of the admin channel after the update (if not found, returns 0).
     */
    override suspend fun updateChannelSettings(channel: Channel) = channelSetDataSource.updateChannelSettings(channel)

    /** Flow representing the [LocalConfig] data store. */
    override val localConfigFlow: Flow<LocalConfig> = localConfigDataSource.localConfigFlow

    /** Clears the [LocalConfig] data in the data store. */
    override suspend fun clearLocalConfig() {
        localConfigDataSource.clearLocalConfig()
    }

    /**
     * Updates [LocalConfig] from each [Config] oneOf.
     *
     * @param config The [Config] to be set.
     */
    override suspend fun setLocalConfig(config: Config) {
        localConfigDataSource.setLocalConfig(config)
        config.lora?.let { channelSetDataSource.setLoraConfig(it) }
    }

    /** Flow representing the [LocalModuleConfig] data store. */
    override val moduleConfigFlow: Flow<LocalModuleConfig> = moduleConfigDataSource.moduleConfigFlow

    /** Clears the [LocalModuleConfig] data in the data store. */
    override suspend fun clearLocalModuleConfig() {
        moduleConfigDataSource.clearLocalModuleConfig()
    }

    /**
     * Updates [LocalModuleConfig] from each [ModuleConfig] oneOf.
     *
     * @param config The [ModuleConfig] to be set.
     */
    override suspend fun setLocalModuleConfig(config: ModuleConfig) {
        moduleConfigDataSource.setLocalModuleConfig(config)
    }

    // The SDK client's config bundle follows the active session; with no session or no bundle yet both flows are null.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val sessionConfigBundle: Flow<ConfigBundle?> =
        radioInterfaceService.activeSession.flatMapLatest { session ->
            session?.let(radioInterfaceService::clientForSession)?.configBundle ?: flowOf(null)
        }

    override val deviceUIConfigFlow: Flow<DeviceUIConfig?> =
        sessionConfigBundle.map { it?.deviceUIConfig }.distinctUntilChanged()

    override val loraRegionPresetMapFlow: Flow<LoRaRegionPresetMap?> =
        sessionConfigBundle.map { it?.regionPresets }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    override val fileManifestFlow: Flow<List<FileInfo>> =
        radioInterfaceService.activeSession.flatMapLatest { session ->
            session?.let(radioInterfaceService::clientForSession)?.fileManifest ?: flowOf(emptyList())
        }

    /** Flow representing the combined [DeviceProfile] protobuf. */
    override val deviceProfileFlow: Flow<DeviceProfile> =
        combine(nodeDB.ourNodeInfo, channelSetFlow, localConfigFlow, moduleConfigFlow) {
                node,
                channels,
                localConfig,
                localModuleConfig,
            ->
            DeviceProfile.Builder()
                .also { wb ->
                    wb.long_name = node?.user?.long_name
                    wb.short_name = node?.user?.short_name
                    wb.channel_url = channels.getChannelUrl().toString()
                    wb.config = localConfig
                    wb.module_config = localModuleConfig
                    wb.is_unmessagable = node?.user?.is_unmessagable
                    wb.is_licensed = node?.user?.is_licensed
                    wb.fixed_position =
                        if (node != null && localConfig.position?.fixed_position == true) {
                            node.position
                        } else {
                            null
                        }
                }
                .build()
        }
}
