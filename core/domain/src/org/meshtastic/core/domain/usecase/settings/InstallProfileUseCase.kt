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
package org.meshtastic.core.domain.usecase.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.util.ChannelReplacementPlan
import org.meshtastic.core.model.util.MalformedMeshtasticUrlException
import org.meshtastic.core.model.util.keepingTransparentModeOf
import org.meshtastic.core.model.util.toChannelReplacementPlan
import org.meshtastic.core.model.util.toChannelSet
import org.meshtastic.core.repository.AdminEditScope
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceProfile
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig
import org.meshtastic.proto.User
import org.meshtastic.sdk.toConfigSections
import org.meshtastic.sdk.toModuleConfigSections

/** Use case for installing a device profile onto a radio. */
@SingleIn(AppScope::class)
@Inject
open class InstallProfileUseCase(
    private val radioController: RadioController,
    private val radioConfigRepository: RadioConfigRepository,
) {
    /**
     * Installs the provided [DeviceProfile] onto the radio at [destNum].
     *
     * @param destNum The destination node number.
     * @param profile The device profile to install.
     * @param currentUser The current user configuration of the destination node (to preserve names if not in profile).
     * @throws org.meshtastic.core.repository.RadioRequestRejectedException when any profile write is refused locally.
     * @throws org.meshtastic.core.repository.EditSettingsTransactionException when the begin or commit boundary is
     *   refused locally.
     * @throws org.meshtastic.core.repository.LocalNodeUnavailableException when a fixed-position profile is installed
     *   before the local node identity is available.
     * @throws MalformedMeshtasticUrlException when the profile channel URL or channel set is invalid. This is raised
     *   before the edit transaction opens, so no partial profile is applied.
     */
    open suspend operator fun invoke(
        destNum: Int,
        profile: DeviceProfile,
        currentUser: User?,
        currentLoraConfig: Config.LoRaConfig?,
        isLocal: Boolean,
    ) {
        // Decode and validate before opening the radio transaction. A malformed channel URL must not leave an edit
        // session open or allow the rest of the profile to be partially applied.
        val channelSet = profile.channel_url?.takeIf { it.isNotBlank() }?.let(::parseProfileChannelSet)
        val desiredLoraConfig =
            (channelSet?.lora_config ?: profile.config?.lora)?.keepingTransparentModeOf(currentLoraConfig)
        val replacementPlan = channelSet?.let {
            try {
                it.toChannelReplacementPlan(
                    currentSettings = emptyList(),
                    fallbackLoraConfig = profile.config?.lora ?: currentLoraConfig,
                    requirePrimary = true,
                )
            } catch (e: IllegalArgumentException) {
                throw MalformedMeshtasticUrlException("Invalid channel set in device profile", e)
            }
        }
        val loraConfigToWrite = desiredLoraConfig?.takeIf { it != currentLoraConfig }

        radioController.editSettings(destNum) {
            installOwner(profile, currentUser)
            installConfig(profile.config)
            installFixedPosition(profile.fixed_position)
            installModuleConfig(profile.module_config)
            installChannelsAndLora(replacementPlan, loraConfigToWrite)
        }
        if (isLocal && (replacementPlan != null || loraConfigToWrite != null)) {
            withContext(NonCancellable) {
                radioConfigRepository.updateChannelSet(
                    settingsList = replacementPlan?.normalizedSettings,
                    loraConfig = loraConfigToWrite,
                )
            }
        }
    }

    private fun parseProfileChannelSet(url: String): ChannelSet = try {
        CommonUri.parse(url).toChannelSet()
    } catch (e: IllegalArgumentException) {
        throw MalformedMeshtasticUrlException("Invalid channel URL in device profile", e)
    }

    // is_licensed is deliberately not installed here: enabling ham mode is a dedicated onboarding flow
    // (set_ham_mode — rewrites the owner, disables encryption, applies tx power/frequency) that a plain
    // set_owner would bypass, leaving the radio flagged licensed without those required side effects.
    private suspend fun AdminEditScope.installOwner(profile: DeviceProfile, currentUser: User?) {
        if (profile.long_name != null || profile.short_name != null || profile.is_unmessagable != null) {
            currentUser?.let {
                setOwner(
                    it.newBuilder()
                        .also { wb ->
                            wb.long_name = profile.long_name ?: it.long_name
                            wb.short_name = profile.short_name ?: it.short_name
                            wb.is_unmessagable = profile.is_unmessagable ?: it.is_unmessagable
                        }
                        .build(),
                )
            }
        }
    }

    // LoRa is left to installChannelsAndLora so it is written once, after the channels.
    private suspend fun AdminEditScope.installConfig(config: LocalConfig?) {
        config?.toConfigSections()?.filter { it.lora == null }?.forEach { setConfig(it) }
    }

    private suspend fun AdminEditScope.installFixedPosition(fixedPosition: org.meshtastic.proto.Position?) {
        if (fixedPosition != null) {
            setFixedPosition(Position(fixedPosition))
        }
    }

    // traffic_management is not installed: it has no settings screen, and a node built without the module exports
    // position_min_interval_secs = 0, which would silently turn off this node's default-on position dedup.
    private suspend fun AdminEditScope.installModuleConfig(moduleConfig: LocalModuleConfig?) {
        moduleConfig
            ?.toModuleConfigSections()
            ?.filter { it.traffic_management == null }
            ?.forEach { setModuleConfig(it) }
    }

    private suspend fun AdminEditScope.installChannelsAndLora(
        replacementPlan: ChannelReplacementPlan?,
        loraConfig: Config.LoRaConfig?,
    ) {
        replacementPlan?.channelWrites?.forEach { setChannel(it) }
        loraConfig?.let { setConfig(Config.Builder().also { wb -> wb.lora = it }.build()) }
    }
}
