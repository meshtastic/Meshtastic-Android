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
package org.meshtastic.core.ui.util

import androidx.compose.runtime.Composable
import co.touchlab.kermit.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.DateFormatter
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.util.ChannelIdentity
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.model.util.channelIdentity
import org.meshtastic.core.model.util.isChannelPlaceholder
import org.meshtastic.core.model.util.normalizeReplacementSettings
import org.meshtastic.core.model.util.toChannelReplacementPlan
import org.meshtastic.core.model.util.withRadioMutesFrom
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.unknown_age
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Position
import kotlin.time.Duration.Companion.days

@Composable
fun Position.formatPositionTime(): String {
    val currentTime = nowMillis
    val sixMonthsAgo = currentTime - 180.days.inWholeMilliseconds
    val isOlderThanSixMonths = time * TimeConstants.MS_PER_SEC < sixMonthsAgo
    val timeText =
        if (isOlderThanSixMonths) {
            stringResource(Res.string.unknown_age)
        } else {
            DateFormatter.formatDateTime(time * TimeConstants.MS_PER_SEC)
        }
    return timeText
}

fun MeshPacket.toPosition(): Position? {
    val decoded = decoded ?: return null
    return if (decoded.want_response != true) {
        decoded.payload.let { runCatching { Position.ADAPTER.decode(it) }.getOrNull() }
    } else {
        null
    }
}

/**
 * Builds a [Channel] list from the difference between two [ChannelSettings] lists. Only changes are included in the
 * resulting list.
 *
 * @param new The updated [ChannelSettings] list.
 * @param old The current [ChannelSettings] list (required when disabling unused channels).
 * @return A [Channel] list containing only the modified channels.
 */
fun getChannelList(new: List<ChannelSettings>, old: List<ChannelSettings>): List<Channel> = buildList {
    for (i in 0..maxOf(old.lastIndex, new.lastIndex)) {
        if (old.getOrNull(i) != new.getOrNull(i)) {
            add(
                Channel.Builder()
                    .also { wb ->
                        wb.role =
                            when (i) {
                                0 -> Channel.Role.PRIMARY
                                in 1..new.lastIndex -> Channel.Role.SECONDARY
                                else -> Channel.Role.DISABLED
                            }
                        wb.index = i
                        wb.settings = new.getOrNull(i) ?: ChannelSettings.Builder().build()
                    }
                    .build(),
            )
        }
    }
}

/**
 * Imports a [ChannelSet] as an authoritative REPLACE: writes every channel and — when present and actually different —
 * the imported LoRa config, all inside one [RadioController.editLocalSettings] transaction, then replaces the local
 * channel cache.
 *
 * Reads the current LoRa config and channel set from [radioConfigRepository]'s flows (avoiding the StateFlow
 * placeholder window) and builds the shared authoritative replacement plan. The edit-settings transaction defers disk
 * persistence and radio reload/reconfiguration until the closing commit, so channels + LoRa apply together with no
 * per-slot reconfigure to pace against. Firmware applies channel and LoRa changes live without rebooting, so an import
 * never reboots the radio. (Firmware still writes each `set_channel` into its in-memory channel table as it arrives —
 * the transaction is not a full staging of channel state — but the expensive persist/reload path runs once at commit.)
 * Writing LoRa inside the same session mirrors `InstallProfileUseCase`: the begin/commit boundary is the settle.
 *
 * The local caches are commit-shaped: transactional channel writes deliberately do not mirror per slot (see
 * `AdminControllerImpl.EditSettingsSession.setChannel`), while transactional `setConfig` stages its LoRa projection
 * until commit acceptance. This function replaces the cached channel list only after the edit session succeeds, so an
 * import that fails at a transaction boundary leaves both channel and LoRa cache state describing the last committed
 * device configuration. The post-commit [RadioConfigRepository.updateChannelSet] call updates the normalized settings
 * and imported LoRa config together; an import without LoRa preserves the cached LoRa config. Cancellation during
 * `editLocalSettings` can leave a committed transaction without running the cache replacement, so the cache lags the
 * device until the next config read. Cancellation after the edit returns does not skip replacement because that final
 * cache update runs under `NonCancellable`.
 *
 * Imported settings are normalized before any write or bounds check, so blank placeholder secondaries and semantic
 * duplicates never reach the radio or the local cache.
 *
 * @param channelSet The imported [ChannelSet] to apply as a replacement. Its `lora_config`, if present and different
 *   from the device's current LoRa config, is written inside the same transaction.
 * @param radioController The [RadioController] used to run the edit transaction.
 * @param radioConfigRepository The [RadioConfigRepository] providing the current channel/LoRa flows and cache.
 */
suspend fun importChannelSet(
    channelSet: ChannelSet,
    radioController: RadioController,
    radioConfigRepository: RadioConfigRepository,
) {
    val currentLoraConfig = radioConfigRepository.localConfigFlow.first().lora
    val current = radioConfigRepository.channelSetFlow.first()
    val currentSettings = current.settings
    // Radio mutes follow the user's own channels by identity, read from the cache: a mute toggled on the radio's
    // screen since the last config read is not seen here.
    val currentLora = current.lora_config ?: currentLoraConfig ?: Config.LoRaConfig.Builder().build()
    val withOwnMutes =
        channelSet
            .newBuilder()
            .also { wb ->
                wb.settings =
                    channelSet.settings.withRadioMutesFrom(
                        current = currentSettings,
                        currentLora = currentLora,
                        incomingLora = channelSet.lora_config ?: currentLora,
                    )
            }
            .build()
    val replacementPlan =
        withOwnMutes.toChannelReplacementPlan(currentSettings = currentSettings, fallbackLoraConfig = currentLoraConfig)
    // Only write LoRa when the import carries one that actually differs from the device — avoids a redundant
    // reconfigure.
    val importedLoraConfig = channelSet.lora_config?.takeIf { it != currentLoraConfig }
    Logger.i {
        "Applying imported channel replacement writes=${replacementPlan.channelWrites.size} " +
            "importedSettings=${channelSet.settings.size} " +
            "normalizedSettings=${replacementPlan.normalizedSettings.size} " +
            "writesLora=${importedLoraConfig != null}"
    }
    radioController.editLocalSettings {
        for (channel in replacementPlan.channelWrites) {
            Logger.i {
                "Writing imported channel index=${channel.index} role=${channel.role} " +
                    "hasName=${channel.settings?.name?.isNotBlank() == true}"
            }
            setChannel(channel)
        }
        importedLoraConfig?.let { setConfig(Config.Builder().also { wb -> wb.lora = it }.build()) }
    }
    withContext(NonCancellable) {
        radioConfigRepository.updateChannelSet(
            settingsList = replacementPlan.normalizedSettings,
            loraConfig = importedLoraConfig,
        )
    }
}

/**
 * Builds the filtered ADD-mode preview for QR import: existing channels followed by only the unique incoming channels.
 *
 * Incoming channels that are semantic duplicates (same effective name + effective PSK) of an existing or earlier
 * incoming channel are omitted from the preview. Unique incoming channels are appended in scanned order and selected by
 * default while firmware channel capacity remains; unique channels beyond [maxChannels] stay visible but unchecked.
 *
 * Semantic identity is resolved via the [Channel] domain model so preset/default channels match correctly across modem
 * presets: empty names resolve to the preset display name, and 1-byte PSK markers expand to the full default key. A
 * unique incoming channel whose effective name matches a channel on the radio (so its key differs) is a name conflict:
 * Add would put two channels of that name on the radio, so it is listed in [ChannelAddPreview.nameConflicts].
 *
 * The radio's channels are listed as the write will leave them: [normalizeReplacementSettings], the same step
 * [importChannelSet] runs, drops blank placeholder secondaries and duplicates and compacts the rest, so slot counts and
 * [ChannelAddPreview.existingCount] describe what is written. Those channels are kept unless the radio is full and the
 * link has a channel it does not have yet; only then may the user drop an existing secondary to make room
 * ([ChannelAddPreview.canDropExisting]).
 *
 * @param existing The current [ChannelSettings] list on the radio, before normalization.
 * @param incoming The imported [ChannelSettings] list. Duplicates omitted; uniques appended in order.
 * @param loraConfig The current [Config.LoRaConfig], used to resolve effective channel identity.
 * @param maxChannels Firmware channel limit. Unique incoming selections stop when this is reached.
 * @return A [ChannelAddPreview] whose [settings] and [selections] are aligned and size-matched.
 */
fun getChannelPreviewForAdd(
    existing: List<ChannelSettings>,
    incoming: List<ChannelSettings>,
    loraConfig: Config.LoRaConfig,
    maxChannels: Int,
): ChannelAddPreview {
    // Normalization drops blank secondaries, so an empty slot cannot shadow an incoming cleartext preset channel.
    val kept = normalizeReplacementSettings(existing, loraConfig)
    val onRadio = kept.map { it.channelIdentity(loraConfig) }.toSet()
    val onRadioNames = onRadio.mapTo(mutableSetOf()) { it.name }
    val seen = onRadio.toMutableSet()
    val previewSettings = kept.toMutableList()
    val previewSelections = MutableList(kept.size) { true }
    var remaining = (maxChannels - kept.size).coerceAtLeast(0)
    val alreadyOnRadio = mutableSetOf<ChannelIdentity>()
    val nameConflicts = mutableSetOf<Int>()
    for (channel in incoming) {
        val shouldShow = !channel.isChannelPlaceholder()
        val identity = if (shouldShow) channel.channelIdentity(loraConfig) else null
        // Omit blank placeholders and semantic duplicates entirely — they are not shown to the user.
        if (identity != null && seen.add(identity)) {
            if (identity.name in onRadioNames) nameConflicts += previewSettings.size
            previewSettings += channel
            val shouldSelect = remaining > 0
            previewSelections += shouldSelect
            if (shouldSelect) remaining--
        } else if (identity != null && identity in onRadio) {
            alreadyOnRadio += identity
        }
    }
    return ChannelAddPreview(
        settings = previewSettings,
        selections = previewSelections,
        alreadyOnRadio = alreadyOnRadio.size,
        nameConflicts = nameConflicts,
        existingCount = kept.size,
        canDropExisting = kept.size >= maxChannels && previewSettings.size > kept.size,
    )
}

/**
 * Filtered ADD-mode preview: the visible channel list paired with its default selections (always size-matched), how
 * many incoming channels were left out because the radio already has them, which [settings] indices share a name with a
 * channel on the radio, how many leading [settings] are the radio's own channels, and whether the user may drop one of
 * them to make room.
 */
data class ChannelAddPreview(
    val settings: List<ChannelSettings>,
    val selections: List<Boolean>,
    val alreadyOnRadio: Int = 0,
    val nameConflicts: Set<Int> = emptySet(),
    val existingCount: Int = 0,
    val canDropExisting: Boolean = false,
)
