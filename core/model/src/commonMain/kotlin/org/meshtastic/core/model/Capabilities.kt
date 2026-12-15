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
package org.meshtastic.core.model

import org.meshtastic.core.model.util.IS_DEBUG
import org.meshtastic.proto.FieldMetadata
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.mesh_beacon
import org.meshtastic.proto.statusmessage
import org.meshtastic.proto.tak

/**
 * Defines the capabilities and feature support based on the device firmware version.
 *
 * This class provides a centralized way to check if specific features are supported by the connected node's firmware.
 * Add new features here to ensure consistency across the app.
 *
 * Note: Properties are calculated once during initialization for efficiency.
 */
data class Capabilities(val firmwareVersion: String?, internal val forceEnableAll: Boolean = IS_DEBUG) {
    private val version = firmwareVersion?.let { DeviceVersion(it) }

    private fun atLeast(min: DeviceVersion): Boolean = forceEnableAll || (version != null && version >= min)

    /**
     * Whether a config field is worth offering on this firmware, from the version gates its schema declares. Below
     * `since_firmware` the node ignores the field. At or above `deprecated_since` it is shown only while [isSet], so a
     * value the node still holds stays visible instead of being silently kept.
     */
    fun offers(field: FieldMetadata, isSet: Boolean = false): Boolean {
        val arrived = field.since_firmware?.let(::gate)?.let(::atLeast) ?: true
        val retired =
            field.deprecated_since?.let(::gate)?.let { !forceEnableAll && version != null && version >= it } ?: false
        return arrived && (!retired || isSet)
    }

    // The schema declares these; an unparseable one must fail here rather than silently pass every gate.
    private fun gate(declared: String): DeviceVersion =
        DeviceVersion(declared).also { require(it.isValid) { "Unparseable firmware version in schema: $declared" } }

    /** Ability to mute notifications from specific nodes via admin messages. */
    val canMuteNode = atLeast(V2_7_18)

    /**
     * Ability to play the saved ringtone on the node via `AdminMessage.play_ringtone_request`. Gated to [UNRELEASED]
     * until a release carries the handler (meshtastic/firmware#12351); firmware without it ignores the request.
     */
    val canPlayRingtone = atLeast(UNRELEASED)

    /** Codec2 700C and 450 bitrates; gated to [UNRELEASED] until firmware#12522 ships the library that has them. */
    val supportsCodec2Modes700cAnd450 = atLeast(UNRELEASED)

    /** Ability to send verified shared contacts. Supported since firmware v2.7.12. */
    val canSendVerifiedContacts = atLeast(V2_7_12)

    /** Ability to toggle the 'is_unmessageable' flag in user config. Supported since firmware v2.6.9. */
    val canToggleUnmessageable = atLeast(V2_6_9)

    /** Support for sharing contact information via QR codes. Supported since firmware v2.6.8. */
    val supportsQrCodeSharing = atLeast(V2_6_8)

    /**
     * Support for the DMShell module (a PTY over the mesh, REMOTE_SHELL_APP). Firmware v2.8.2 is the first to carry it,
     * and only Linux `meshtasticd` builds compile it in, which the version alone cannot tell.
     */
    val supportsRemoteShell = atLeast(V2_8_2)

    /** Support for the Status Message module, from the `since_firmware` its `ModuleConfig` field declares. */
    val supportsStatusMessage = offers(ModuleConfig.statusmessage)

    /**
     * Support for TAK (ATAK) module configuration, from the `since_firmware` its `ModuleConfig` field declares.
     *
     * The schema says 2.8.0 because that is where the firmware gained the write, persist and remote-admin read paths
     * (meshtastic/firmware#11216). Before it, v2.7.x `AdminModule::handleSetModuleConfig()` had no case for the `tak`
     * submessage: the node ACKed the write and rebooted without storing anything, so the editor appeared to save and
     * always read back as unspecified (Meshtastic-Android#6430).
     */
    val supportsTakConfig = offers(ModuleConfig.tak)

    /**
     * Support for the v2 TAK port (ATAK_PLUGIN_V2 = 78) with TAKPacketV2 + zstd dictionary compression. Supported since
     * firmware v2.8.0. Firmware v2.7.x and earlier only support the legacy ATAK_PLUGIN port (72) with the original
     * TAKPacket schema (PLI + GeoChat only, no compression), so the bridge falls back to that path for older nodes.
     */
    val supportsTakV2 = atLeast(V2_8_0)

    /** Support for location sharing on secondary channels. Supported since firmware v2.6.10. */
    val supportsSecondaryChannelLocation = atLeast(V2_6_10)

    /** Support for ESP32 Unified OTA. Supported since firmware v2.7.18. */
    val supportsEsp32Ota = atLeast(V2_7_18)

    /** Whether a LoRa config write applies without a reboot: v2.8.0 applies it live, older firmware restarts. */
    val appliesLoraConfigLive = atLeast(V2_8_0)

    /**
     * Whether a `coding_rate` above the modem preset's own raises it while `use_preset` is on. Supported since firmware
     * v2.7.18 (meshtastic/firmware#9155); older firmware uses the preset's rate whatever is stored. `coding_rate` is
     * far older than that, so its schema gates cannot answer this.
     */
    val supportsCodingRateOverride = atLeast(V2_7_18)

    /**
     * Support for the LoRa region→preset compatibility map. Supported since firmware v2.8.0. Older firmware never sends
     * the map, so the UI keeps the preset list unconstrained (preset *availability* is [supportsPreset]).
     */
    val supportsLoraRegionPresetMap = atLeast(V2_8_0)

    /**
     * Support for runtime lockdown mode (per-connection passphrase auth). Supported since firmware v2.8.0. Note:
     * lockdown is also hardware-gated (nRF52 only) — the device advertises real support by sending a `LockdownStatus`,
     * which is the authoritative signal and drives the actual UI state.
     */
    val supportsLockdown = atLeast(V2_8_0)

    /**
     * Bytes of owner long name the node keeps. Firmware v2.8.0 truncates every name it stores or sends to 24 bytes;
     * `User.long_name` stays 40 wide on the wire only so older senders still decode. Earlier firmware keeps 39.
     */
    val maxLongNameBytes = if (atLeast(V2_8_0)) LONG_NAME_BYTES else LEGACY_LONG_NAME_BYTES

    /**
     * Support for the Mesh Beacon module (`ModuleConfig.MeshBeaconConfig` broadcast/listen), from the `since_firmware`
     * its `ModuleConfig` field declares. The proto is upstream but the firmware module traces to a community fork, so
     * an older radio would silently ignore the config the editor writes.
     */
    val supportsMeshBeacon = offers(ModuleConfig.mesh_beacon)

    /**
     * Ability to pin a Mesh Beacon broadcast target to a frequency slot. Supported since firmware v2.8.2
     * (`meshtastic/firmware#12126`); older firmware drops `BroadcastTarget.frequency_slot` on decode.
     */
    val supportsBeaconTargetFrequencySlot = atLeast(V2_8_2)

    /**
     * Whether the node reports [NodeInfo.heard_on_current_lora] - whether it has heard each node over RF on the LoRa
     * configuration it is using now, from 2.8.1. Older firmware never sends the field, and a proto3 bool defaults to
     * false, so an ungated read marks every node as unheard.
     *
     * Deliberately outside [forceEnableAll]: every other capability being wrong in a debug build shows a UI the
     * firmware ignores, but this one being wrong persists false into the node DB and offers real nodes for removal.
     */
    val supportsHeardOnCurrentLora = version != null && version >= V2_8_1

    /**
     * Whether the node plans JP frequency slots on the ARIB STD-T108 200 kHz unit-channel grid (firmware#11559), so the
     * app must too. Firmware at or below [LAST_PRE_ARIB_JP_FIRMWARE], and an unknown or unparseable version, keeps the
     * legacy grid: showing it the new one would put a wrong slot count and frequency on screen and could pin a slot the
     * node rejects.
     *
     * Deliberately outside [forceEnableAll]: like [supportsHeardOnCurrentLora], turning this on in a debug build
     * against pre-ARIB JP firmware does not merely reveal an ignored control — it displays wrong RF frequencies, blocks
     * valid legacy slots, and stamps the wrong beacon offer slot.
     *
     * [DeviceVersion] compares `major.minor.patch` only and ignores a trailing build hash, so this tells builds apart
     * only when the ARIB release carries a higher `major.minor.patch` than [LAST_PRE_ARIB_JP_FIRMWARE].
     */
    val supportsJpAribSlotGrid = version != null && version > LAST_PRE_ARIB_JP_FIRMWARE

    /**
     * Whether this firmware's region table contains [region]. Regions declare the release that introduced them via
     * [RegionInfo.minFirmware]; older firmware would treat an unknown region code as UNSET, so the picker hides it.
     */
    fun supportsRegion(region: RegionInfo): Boolean = region.minFirmware?.let { atLeast(it) } ?: true

    /**
     * Whether this firmware's preset table contains [preset], from [ChannelOption.minFirmware] and
     * [ChannelOption.removedInFirmware]. Firmware silently falls back to LONG_FAST when sent a preset its table lacks,
     * so the picker hides it.
     */
    fun supportsPreset(preset: ChannelOption): Boolean {
        val arrived = preset.minFirmware?.let { atLeast(it) } ?: true
        val removed = preset.removedInFirmware?.let { !forceEnableAll && version != null && version >= it } ?: false
        return arrived && !removed
    }

    companion object {
        /**
         * PLACEHOLDER: the newest firmware release that does NOT carry the JP ARIB STD-T108 slot grid (firmware#11559,
         * tracked in firmware#12441). It is the current alpha, not the real boundary. Once #11559 has shipped, replace
         * it with the version string of the last release before it, alpha or beta, whichever is the latest. If that
         * release shares its `major.minor.patch` with the first ARIB one, [DeviceVersion] cannot tell them apart: gate
         * on the first ARIB release with `>=` instead.
         */
        private val LAST_PRE_ARIB_JP_FIRMWARE = DeviceVersion("2.8.2.d5f1619")

        private val V2_6_8 = DeviceVersion("2.6.8")
        private val V2_6_9 = DeviceVersion("2.6.9")
        private val V2_6_10 = DeviceVersion("2.6.10")
        private val V2_7_12 = DeviceVersion("2.7.12")
        private val V2_7_18 = DeviceVersion("2.7.18")
        private val V2_8_0 = DeviceVersion("2.8.0")
        private val V2_8_1 = DeviceVersion("2.8.1")
        private val V2_8_2 = DeviceVersion("2.8.2")
        private val UNRELEASED = DeviceVersion("9.9.9")

        private const val LONG_NAME_BYTES = 24 // firmware MAX_LONG_NAME_BYTES
        private const val LEGACY_LONG_NAME_BYTES = 39 // User.long_name max_size:40
    }
}
