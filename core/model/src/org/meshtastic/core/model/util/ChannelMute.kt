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
package org.meshtastic.core.model.util

import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.ChannelSet
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.ModuleSettings

/** Whether the radio mutes this channel (`module_settings.is_muted`): its buzzer, LED and screen stay quiet for it. */
val ChannelSettings.isRadioMuted: Boolean
    get() = module_settings?.is_muted == true

/**
 * Whether the radio mutes the conversation [contactKey]. Only a live channel conversation can be: firmware judges a
 * direct message by its sender's node mute, never by the channel it arrived on.
 */
fun ChannelSet.isRadioMuted(contactKey: String): Boolean {
    val key = ContactKey(contactKey)
    val index = key.channelOrNull
    return index != null && key.address is NodeAddress.Broadcast && settings.getOrNull(index)?.isRadioMuted == true
}

/**
 * These settings with the radio mute set to [muted]. When `module_settings` must be created to hold it, a
 * [legacyPrimary] (a primary on firmware that sends full precision for a channel without them) keeps full precision, so
 * muting does not turn its position sharing off.
 */
fun ChannelSettings.withRadioMute(muted: Boolean, legacyPrimary: Boolean = false): ChannelSettings {
    val module = module_settings
    if ((module?.is_muted ?: false) == muted) return this
    val updated =
        (module ?: ModuleSettings.Builder().also { if (legacyPrimary) it.position_precision = FULL_PRECISION }.build())
            .newBuilder()
            .also { it.is_muted = muted }
            .build()
    return newBuilder().also { it.module_settings = updated }.build()
}

/**
 * [incoming] with each channel's radio mute taken from the channel of the same identity in [current], and cleared on a
 * channel [current] does not have. An imported link or QR code never decides what the user's radio mutes.
 */
fun List<ChannelSettings>.withRadioMutesFrom(
    current: List<ChannelSettings>,
    currentLora: Config.LoRaConfig,
    incomingLora: Config.LoRaConfig,
): List<ChannelSettings> {
    val mutedByIdentity = current.filter { it.isRadioMuted }.associateBy { it.channelIdentity(currentLora) }
    return map { it.withRadioMuteOf(mutedByIdentity[it.channelIdentity(incomingLora)]) }
}

/**
 * These settings with the radio mute [onRadio] has, cleared when it is null. Settings without `module_settings` take a
 * muted [onRadio]'s, which keep the radio's position precision where newly created ones would change it.
 */
private fun ChannelSettings.withRadioMuteOf(onRadio: ChannelSettings?): ChannelSettings = when {
    onRadio == null || !onRadio.isRadioMuted -> withRadioMute(false)
    module_settings == null -> newBuilder().also { it.module_settings = onRadio.module_settings }.build()
    else -> withRadioMute(true)
}

/**
 * For each of [edited], the slot in [baseline] holding the same channel: its own slot when that still has its identity,
 * else the slot with its identity, else its own index when no edited channel claims that slot by identity and it kept
 * that slot's name or key (an in-place rename or key change). Null for a channel [baseline] does not have.
 */
fun baselineSlots(
    edited: List<ChannelSettings>,
    baseline: List<ChannelSettings>,
    loraConfig: Config.LoRaConfig,
): List<Int?> {
    val baselineIdentities = baseline.map { it.channelIdentity(loraConfig) }
    val byIdentity = edited.mapIndexed { index, channel ->
        val identity = channel.channelIdentity(loraConfig)
        if (baselineIdentities.getOrNull(index) == identity) index else baselineIdentities.indexOf(identity)
    }
    val claimed = byIdentity.filter { it >= 0 }.toSet()
    return byIdentity.mapIndexed { index, slot ->
        when {
            slot >= 0 -> slot
            index in baseline.indices && index !in claimed && edited[index].isEditOf(baseline[index]) -> index
            else -> null
        }
    }
}

/**
 * [edited] with the radio's current mute adopted on every channel about to be written whose mute the user left as it
 * was when [shown] to them, so a mute toggled on the radio since [baseline] was read is not reverted. [readChannel]
 * reads one baseline slot from the radio and throws when it cannot; the caller aborts the save then rather than write a
 * stale mute.
 */
suspend fun List<ChannelSettings>.withFreshRadioMutes(
    baseline: List<ChannelSettings>,
    loraConfig: Config.LoRaConfig,
    shown: List<ChannelSettings> = baseline,
    readChannel: suspend (slot: Int) -> ChannelSettings?,
): List<ChannelSettings> {
    val slots = baselineSlots(this, baseline, loraConfig)
    val shownSlots = baselineSlots(this, shown, loraConfig)
    return mapIndexed { index, channel ->
        val slot = slots[index]
        val written = channel != baseline.getOrNull(index)
        val toggled = shownSlots[index]?.let { channel.isRadioMuted != shown[it].isRadioMuted } ?: true
        if (slot == null || !written || toggled) {
            channel
        } else {
            channel.withRadioMuteOf(readChannel(slot))
        }
    }
}

private fun ChannelSettings.isEditOf(original: ChannelSettings): Boolean = name == original.name || psk == original.psk

private const val FULL_PRECISION = 32

/** This channel set with every channel's radio mute cleared, so sharing it never mutes the recipient's radio. */
fun ChannelSet.withoutRadioMutes(): ChannelSet = if (settings.none { it.isRadioMuted }) {
    this
} else {
    newBuilder().also { wb -> wb.settings = settings.map { it.withRadioMute(false) } }.build()
}
