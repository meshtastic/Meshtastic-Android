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
package org.meshtastic.feature.settings.channel

import androidx.lifecycle.ViewModel
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.Channel
import org.meshtastic.core.model.firstSetupDefaultFor
import org.meshtastic.core.model.util.keepingTransparentModeOf
import org.meshtastic.core.model.util.toChannelSet
import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.ui.qr.reportingChannelUpdateFailure
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.core.ui.util.importChannelSet
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Config
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.LocalConfig

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class ChannelViewModel(
    private val radioController: RadioController,
    private val radioConfigRepository: RadioConfigRepository,
    private val analytics: PlatformAnalytics,
    private val snackbarManager: SnackbarManager,
) : ViewModel() {

    val connectionState = radioController.connectionState

    val localConfig =
        radioConfigRepository.localConfigFlow.stateInWhileSubscribed(initialValue = LocalConfig.Builder().build())

    val channels =
        radioConfigRepository.channelSetFlow.stateInWhileSubscribed(initialValue = ChannelSet.Builder().build())

    // managed mode disables all access to configuration
    val isManaged: Boolean
        get() = localConfig.value.security?.is_managed == true

    var txEnabled: Boolean
        get() = localConfig.value.lora?.tx_enabled == true
        set(value) {
            updateLoraConfig { it.newBuilder().also { wb -> wb.tx_enabled = value }.build() }
        }

    var region: Config.LoRaConfig.RegionCode
        get() = localConfig.value.lora?.region ?: Config.LoRaConfig.RegionCode.UNSET
        set(value) {
            updateLoraConfig { it.newBuilder().also { wb -> wb.region = value }.build() }
        }

    private val _requestChannelSet = MutableStateFlow<ChannelSet?>(null)
    val requestChannelSet: StateFlow<ChannelSet?>
        get() = _requestChannelSet

    /**
     * Parse a channel URL string and store the resulting [ChannelSet].
     *
     * Accepts any string that [CommonUri.parse] can handle (e.g. the result of `android.net.Uri.toString()`).
     */
    fun requestChannelUrl(url: String, onError: () -> Unit) = runCatching {
        _requestChannelSet.value = CommonUri.parse(url).toChannelSet()
    }
        .onFailure { ex ->
            Logger.e(ex) { "Channel url error" }
            onError()
        }

    fun clearRequestChannelUrl() {
        _requestChannelSet.value = null
    }

    /**
     * Set the radio config (also updates our saved copy in preferences). A failure is reported with a snackbar that
     * offers to retry the same write.
     */
    fun setChannels(channelSet: ChannelSet) {
        safeLaunch(tag = "setChannels") {
            snackbarManager.reportingChannelUpdateFailure(retry = { setChannels(channelSet) }) {
                importChannelSet(channelSet, radioController, radioConfigRepository)
            }
            analytics.trackAction("channel_update", mapOf("num_channels" to channelSet.settings.size))
        }
    }

    /**
     * Replaces the channels with the default one. The LoRa config is read from the repository here: [localConfig] holds
     * its empty initial value unless something is collecting it, and the reset must keep the device's own settings. The
     * default channel takes the region's first-setup preset (e.g. US -> LongTurbo) so its derived name, hash and
     * frequency match what a freshly set-up node in that region would use.
     */
    fun resetToDefaults(regionPresetMap: LoRaRegionPresetMap?) {
        safeLaunch(tag = "resetToDefaults") {
            val current = radioConfigRepository.localConfigFlow.first().lora
            val preset =
                regionPresetMap.firstSetupDefaultFor(current?.region ?: Config.LoRaConfig.RegionCode.UNSET)
                    ?: Channel.default.loraConfig.modem_preset
            setChannels(
                ChannelSet.Builder()
                    .also { wb ->
                        wb.settings = listOf(Channel.default.settings)
                        wb.lora_config = defaultLoraConfigFor(current, preset)
                    }
                    .build(),
            )
        }
    }

    // Set the radio config (also updates our saved copy in preferences)
    fun setConfig(config: Config) {
        safeLaunch(tag = "setConfig") { radioController.setLocalConfig(config) }
    }

    fun trackShare() {
        analytics.track("share", DataPair("content_type", "channel"))
        analytics.trackAction("channel_share")
    }

    private inline fun updateLoraConfig(crossinline body: (Config.LoRaConfig) -> Config.LoRaConfig) {
        val data = body(localConfig.value.lora ?: Config.LoRaConfig.Builder().build())
        setConfig(Config.Builder().also { wb -> wb.lora = data }.build())
    }
}

/**
 * The LoRa config "reset to defaults" sends: the app's default with [preset], keeping what a reset must not change on
 * the device - its region, whether it transmits, and transparent mode.
 */
internal fun defaultLoraConfigFor(
    current: Config.LoRaConfig?,
    preset: Config.LoRaConfig.ModemPreset,
): Config.LoRaConfig = Channel.default.loraConfig
    .newBuilder()
    .also { wb ->
        wb.region = current?.region ?: Config.LoRaConfig.RegionCode.UNSET
        wb.modem_preset = preset
        wb.tx_enabled = current?.tx_enabled == true
    }
    .build()
    .keepingTransparentModeOf(current)
