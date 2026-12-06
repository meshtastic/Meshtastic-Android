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

import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.model.Channel
import org.meshtastic.feature.settings.util.FixedUpdateIntervals
import org.meshtastic.feature.settings.util.IntervalConfiguration
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.proto.LoRaPresetGroup
import org.meshtastic.proto.LoRaRegionPresetMap
import org.meshtastic.proto.LoRaRegionPresets
import org.meshtastic.proto.ModuleConfig.MeshBeaconConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeshBeaconConfigPolicyTest {

    @Test
    fun beaconPresetConstraint_noMap_usesConservativeSet() {
        val constraint = beaconPresetConstraint(null, RegionCode.EU_868)

        assertEquals(CONSERVATIVE_BEACON_PRESETS, constraint.presets)
        assertTrue(ModemPreset.LONG_FAST in constraint.presets)
        assertEquals(false, constraint.licensedOnly)
    }

    @Test
    fun beaconPresetConstraint_mapPresent_usesFirmwareGroup() {
        val map =
            LoRaRegionPresetMap.Builder()
                .also { wb ->
                    wb.groups =
                        listOf(
                            LoRaPresetGroup.Builder()
                                .also { wb ->
                                    wb.presets = listOf(ModemPreset.SHORT_FAST, ModemPreset.SHORT_TURBO)
                                    wb.default_preset = ModemPreset.SHORT_FAST
                                    wb.licensed_only = true
                                }
                                .build(),
                        )
                    wb.region_groups =
                        listOf(
                            LoRaRegionPresets.Builder()
                                .also { wb ->
                                    wb.region = RegionCode.US
                                    wb.group_index = 0
                                }
                                .build(),
                        )
                }
                .build()

        val constraint = beaconPresetConstraint(map, RegionCode.US)

        assertEquals(listOf(ModemPreset.SHORT_FAST, ModemPreset.SHORT_TURBO), constraint.presets)
        assertEquals(ModemPreset.SHORT_FAST, constraint.defaultPreset)
        assertTrue(constraint.licensedOnly)
    }

    @Test
    fun beaconPresetConstraint_mapPresentButRegionMissing_fallsBackToConservative() {
        val map =
            LoRaRegionPresetMap.Builder()
                .also { wb ->
                    wb.groups = emptyList()
                    wb.region_groups = emptyList()
                }
                .build()

        val constraint = beaconPresetConstraint(map, RegionCode.JP)

        assertEquals(CONSERVATIVE_BEACON_PRESETS, constraint.presets)
    }

    @Test
    fun beaconIntervalFallback_storedValueMatchesAllowed_returnsNull() {
        val allowed = IntervalConfiguration.MESH_BEACON_BROADCAST.allowedIntervals

        val fallback = beaconIntervalFallback(FixedUpdateIntervals.ONE_HOUR.value, allowed)

        assertNull(fallback)
    }

    @Test
    fun beaconIntervalFallback_neverConfiguredSentinelZero_isKeptVisible() {
        val allowed = IntervalConfiguration.MESH_BEACON_BROADCAST.allowedIntervals

        val fallback = beaconIntervalFallback(0L, allowed)

        assertEquals(0L, fallback)
    }

    @Test
    fun beaconIntervalFallback_nonstandardStoredValue_isKeptVisible() {
        val allowed = IntervalConfiguration.MESH_BEACON_BROADCAST.allowedIntervals

        val fallback = beaconIntervalFallback(5400L, allowed)

        assertEquals(5400L, fallback)
    }

    @Test
    fun beaconOfferChannelIndex_nullChannel_returnsNull() {
        val channelList = listOf(ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build())

        assertNull(beaconOfferChannelIndex(null, selectableBeaconChannels(channelList)))
    }

    @Test
    fun beaconOfferChannelIndex_matchByNameAndPsk_returnsIndex() {
        val channelList =
            listOf(
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Primary"
                        wb.psk = "a".encodeUtf8()
                    }
                    .build(),
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Secondary"
                        wb.psk = "b".encodeUtf8()
                    }
                    .build(),
            )
        val offer =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Secondary"
                    wb.psk = "b".encodeUtf8()
                }
                .build()

        assertEquals(1, beaconOfferChannelIndex(offer, selectableBeaconChannels(channelList)))
    }

    @Test
    fun beaconOfferChannelIndex_noRadioChannelMatches_returnsNull() {
        val channelList =
            listOf(
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Primary"
                        wb.psk = "a".encodeUtf8()
                    }
                    .build(),
            )
        val offer =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Stale"
                    wb.psk = "z".encodeUtf8()
                }
                .build()

        assertNull(beaconOfferChannelIndex(offer, selectableBeaconChannels(channelList)))
    }

    @Test
    fun beaconOfferChannelIndex_offerMatchesOnlyAPlaceholderSlot_returnsNull() {
        // A blank/empty offer's identity coincidentally matches the placeholder secondary in the RAW list; once
        // filtered through selectableBeaconChannels that slot is gone, so the match must not go through (design#140
        // Q2) -- otherwise the offer picker would silently select an excluded, never-rendered item.
        val channelList =
            listOf(
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Primary"
                        wb.psk = "a".encodeUtf8()
                    }
                    .build(),
                ChannelSettings.Builder().build(),
            )
        val offer = ChannelSettings.Builder().build()

        assertNull(beaconOfferChannelIndex(offer, selectableBeaconChannels(channelList)))
    }

    @Test
    fun selectableBeaconChannels_placeholderSecondaryExcluded_followingRealSlotKeepsTrueIndex() {
        val channelList =
            listOf(
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Primary"
                        wb.psk = "a".encodeUtf8()
                    }
                    .build(),
                ChannelSettings.Builder().build(), // placeholder secondary: blank name, empty psk
                ChannelSettings.Builder()
                    .also { wb ->
                        wb.name = "Real"
                        wb.psk = "b".encodeUtf8()
                    }
                    .build(),
            )

        val selectable = selectableBeaconChannels(channelList)

        assertEquals(listOf(0, 2), selectable.map { it.first })
    }

    @Test
    fun selectableBeaconChannels_blankPrimaryKept() {
        val channelList = listOf(ChannelSettings.Builder().build())

        val selectable = selectableBeaconChannels(channelList)

        assertEquals(listOf(0), selectable.map { it.first })
    }

    @Test
    fun selectableBeaconChannels_nameOnlySecondaryKept() {
        val channelList =
            listOf(
                ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build(),
                ChannelSettings.Builder().also { wb -> wb.name = "Named" }.build(),
            )

        val selectable = selectableBeaconChannels(channelList)

        assertEquals(listOf(0, 1), selectable.map { it.first })
    }

    @Test
    fun selectableBeaconChannels_pskOnlySecondaryKept() {
        val channelList =
            listOf(
                ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build(),
                ChannelSettings.Builder().also { wb -> wb.psk = "b".encodeUtf8() }.build(),
            )

        val selectable = selectableBeaconChannels(channelList)

        assertEquals(listOf(0, 1), selectable.map { it.first })
    }

    @Test
    fun selectableBeaconChannels_oneBytePskCleartextSentinelSecondaryKept() {
        // A raw ChannelSettings.psk of size 1 (firmware's cleartext sentinel is a single 0x00 byte) is not padding:
        // isChannelPlaceholder only treats size == 0 as placeholder.
        val channelList =
            listOf(
                ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build(),
                ChannelSettings.Builder().also { wb -> wb.psk = "\u0000".encodeUtf8() }.build(),
            )

        val selectable = selectableBeaconChannels(channelList)

        assertEquals(listOf(0, 1), selectable.map { it.first })
    }

    @Test
    fun stampBeaconConfigForSave_stampsRegionAndPresetOnConfigAndTargets() {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.EU_868
                    wb.modem_preset = ModemPreset.MEDIUM_FAST
                    wb.use_preset = true
                }
                .build()
        val config =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_offer_region = RegionCode.US
                    wb.broadcast_offer_preset = ModemPreset.LONG_FAST
                    wb.broadcast_targets =
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.region = RegionCode.JP }.build(),
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.region = RegionCode.CN
                                    wb.preset = ModemPreset.SHORT_FAST
                                }
                                .build(),
                        )
                }
                .build()

        val stamped = stampBeaconConfigForSave(config, config, radioLora, channelList = emptyList())

        assertEquals(RegionCode.EU_868, stamped.broadcast_offer_region)
        assertEquals(ModemPreset.MEDIUM_FAST, stamped.broadcast_offer_preset)
        assertTrue(stamped.broadcast_targets.all { it.region == RegionCode.EU_868 })
        // Preset stamping applies to the offer, not to individual target rows: a target's own preset survives.
        assertEquals(ModemPreset.SHORT_FAST, stamped.broadcast_targets[1].preset)
    }

    @Test
    fun stampBeaconConfigForSave_defaultTargetRow_nullFieldsSurviveButRegionIsStamped() {
        // A seeded/"Default" row (null channel_index, null preset) must reach the outgoing ModuleConfig with those
        // fields still null -- that's the whole point of the sentinel, matching firmware's own "unset falls back to
        // running config" semantics (module_config.proto). Region is the one field every target always gets, per
        // save-time stamping (behavior 1), regardless of the row's own null fields.
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.EU_868
                    wb.modem_preset = ModemPreset.MEDIUM_FAST
                    wb.use_preset = true
                }
                .build()
        val config =
            MeshBeaconConfig.Builder()
                .also { wb -> wb.broadcast_targets = listOf(MeshBeaconConfig.BroadcastTarget.Builder().build()) }
                .build()

        val stamped = stampBeaconConfigForSave(config, config, radioLora, channelList = emptyList())

        val target = stamped.broadcast_targets.single()
        assertNull(target.channel_index)
        assertNull(target.preset)
        assertEquals(RegionCode.EU_868, target.region)
    }

    @Test
    fun stampBeaconConfigForSave_untouchedOfferChannel_defaultsToPrimary() {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                }
                .build()
        val primary =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Primary"
                    wb.psk = "a".encodeUtf8()
                }
                .build()
        val config = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_offer_channel = null }.build()

        val stamped = stampBeaconConfigForSave(config, config, radioLora, channelList = listOf(primary))

        assertEquals("Primary", stamped.broadcast_offer_channel?.name)
        assertEquals("a".encodeUtf8(), stamped.broadcast_offer_channel?.psk)
    }

    @Test
    fun stampBeaconConfigForSave_alreadySetOfferChannel_isKeptEvenIfStale() {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                }
                .build()
        val stale =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Stale"
                    wb.psk = "z".encodeUtf8()
                }
                .build()
        val config = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_offer_channel = stale }.build()

        val stamped =
            stampBeaconConfigForSave(
                config,
                config,
                radioLora,
                channelList = listOf(ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()),
            )

        assertEquals("Stale", stamped.broadcast_offer_channel?.name)
        assertEquals("z".encodeUtf8(), stamped.broadcast_offer_channel?.psk)
    }

    @Test
    fun stampBeaconConfigForSave_onlyNameAndPskCarryOverToOfferChannel() {
        // A beacon invites a stranger's radio to join this channel: the radio's own index/id/uplink/downlink/module
        // flags have no meaning there and must never leak onto someone else's node.
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                }
                .build()
        val fullChannel =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Primary"
                    wb.psk = "a".encodeUtf8()
                    wb.channel_num = 5
                    wb.id = 42
                    wb.uplink_enabled = true
                    wb.downlink_enabled = true
                }
                .build()
        val config = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_offer_channel = null }.build()

        val stamped = stampBeaconConfigForSave(config, config, radioLora, channelList = listOf(fullChannel))

        assertEquals(
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Primary"
                    wb.psk = "a".encodeUtf8()
                }
                .build(),
            stamped.broadcast_offer_channel,
        )
    }

    @Test
    fun stampBeaconConfigForSave_customParams_preservesStoredBroadcastFieldsVerbatim() {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = false
                }
                .build()
        val listenFlag = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value
        val broadcastFlag = MeshBeaconConfig.Flags.FLAG_BROADCAST_ENABLED.value
        val stored =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.flags = listenFlag or broadcastFlag
                    wb.broadcast_message = "Stored message"
                    wb.broadcast_interval_secs = 3600
                    wb.broadcast_offer_region = RegionCode.EU_868
                    wb.broadcast_offer_preset = ModemPreset.MEDIUM_FAST
                    wb.broadcast_offer_channel =
                        ChannelSettings.Builder()
                            .also { wb ->
                                wb.name = "Stored"
                                wb.psk = "s".encodeUtf8()
                            }
                            .build()
                    wb.broadcast_targets =
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.region = RegionCode.EU_868
                                    wb.channel_index = 1
                                }
                                .build(),
                        )
                }
                .build()
        // The form differs on every broadcast field, plus clears the BROADCAST flag (the only edit the gated UI
        // actually allows) -- none of the broadcast field edits should survive the save.
        val form =
            stored
                .newBuilder()
                .also { wb ->
                    wb.flags = listenFlag
                    wb.broadcast_message = "Edited but discarded"
                    wb.broadcast_interval_secs = 7200
                    wb.broadcast_offer_region = RegionCode.JP
                    wb.broadcast_offer_preset = ModemPreset.SHORT_FAST
                    wb.broadcast_offer_channel = ChannelSettings.Builder().also { wb -> wb.name = "Different" }.build()
                    wb.broadcast_targets = emptyList()
                }
                .build()

        val stamped =
            stampBeaconConfigForSave(
                form,
                stored,
                radioLora,
                channelList = listOf(ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build()),
            )

        assertEquals(stored.broadcast_message, stamped.broadcast_message)
        assertEquals(stored.broadcast_interval_secs, stamped.broadcast_interval_secs)
        assertEquals(stored.broadcast_offer_region, stamped.broadcast_offer_region)
        assertEquals(stored.broadcast_offer_preset, stamped.broadcast_offer_preset)
        assertEquals(stored.broadcast_offer_channel, stamped.broadcast_offer_channel)
        assertEquals(stored.broadcast_targets, stamped.broadcast_targets)
        // Flags come from the form, not the stored config: the listen/broadcast toggle edits are honored.
        assertEquals(form.flags, stamped.flags)
    }

    @Test
    fun selectBeaconTargetChannel_noPresetYet_preselectsCurrentPreset() {
        val target = MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.preset = null }.build()

        val updated = selectBeaconTargetChannel(target, channelIndex = 2, currentPreset = ModemPreset.SHORT_FAST)

        assertEquals(2, updated.channel_index)
        assertEquals(ModemPreset.SHORT_FAST, updated.preset)
    }

    @Test
    fun selectBeaconTargetChannel_presetAlreadyChosen_isNotOverwritten() {
        val target =
            MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.preset = ModemPreset.LONG_MODERATE }.build()

        val updated = selectBeaconTargetChannel(target, channelIndex = 3, currentPreset = ModemPreset.SHORT_FAST)

        assertEquals(3, updated.channel_index)
        assertEquals(ModemPreset.LONG_MODERATE, updated.preset)
    }

    @Test
    fun selectBeaconTargetChannel_defaultSentinel_clearsChannelAndLeavesPresetUntouched() {
        val target =
            MeshBeaconConfig.BroadcastTarget.Builder()
                .also { wb ->
                    wb.channel_index = 2
                    wb.preset = null
                }
                .build()

        val updated = selectBeaconTargetChannel(target, channelIndex = null, currentPreset = ModemPreset.SHORT_FAST)

        assertNull(updated.channel_index)
        // Picking "Default" is not "picking a channel" (design#140 behavior 7 only fires on a concrete channel).
        assertNull(updated.preset)
    }

    @Test
    fun selectBeaconTargetChannel_defaultSentinelWithConcretePreset_presetUnchanged() {
        // Same as the null-preset case above, but with a preset the user has already deliberately chosen -- the
        // regression this guards is "Default" silently resetting a concrete preset, not just leaving null alone.
        val target =
            MeshBeaconConfig.BroadcastTarget.Builder()
                .also { wb ->
                    wb.channel_index = 2
                    wb.preset = ModemPreset.SHORT_FAST
                }
                .build()

        val updated = selectBeaconTargetChannel(target, channelIndex = null, currentPreset = ModemPreset.LONG_FAST)

        assertNull(updated.channel_index)
        assertEquals(ModemPreset.SHORT_FAST, updated.preset)
    }

    @Test
    fun seedBeaconTargets_emptyStoredList_seedsOneDefaultRow() {
        val seeded = seedBeaconTargets(emptyList())

        assertEquals(listOf(MeshBeaconConfig.BroadcastTarget.Builder().build()), seeded)
    }

    @Test
    fun seedBeaconTargets_nonEmptyStoredList_isUnchanged() {
        val stored =
            listOf(
                MeshBeaconConfig.BroadcastTarget.Builder()
                    .also { wb ->
                        wb.channel_index = 1
                        wb.preset = ModemPreset.LONG_FAST
                    }
                    .build(),
            )

        val seeded = seedBeaconTargets(stored)

        assertEquals(stored, seeded)
    }

    @Test
    fun initialBeaconFormState_emptyStoredConfig_seedsFormTargetsThroughTheProductionPath() {
        // Calls the exact function MeshBeaconConfigScreen calls to build formState's initial value -- not
        // seedBeaconTargets directly -- so this breaks if the screen's wiring to it ever comes apart.
        val loaded =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_message = "hi"
                    wb.broadcast_targets = emptyList()
                }
                .build()

        val initial = initialBeaconFormState(loaded)

        assertEquals(listOf(MeshBeaconConfig.BroadcastTarget.Builder().build()), initial.broadcast_targets)
        assertEquals("hi", initial.broadcast_message)
    }

    @Test
    fun initialBeaconFormState_nonEmptyStoredConfig_isUnchanged() {
        val stored = listOf(MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.channel_index = 3 }.build())
        val loaded = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_targets = stored }.build()

        val initial = initialBeaconFormState(loaded)

        assertEquals(stored, initial.broadcast_targets)
    }

    @Test
    fun removeBeaconTarget_removingOneOfSeveral_dropsOnlyThatRow() {
        val targets =
            listOf(
                MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.channel_index = 0 }.build(),
                MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.channel_index = 1 }.build(),
            )

        val updated = removeBeaconTarget(targets, index = 0)

        assertEquals(
            listOf(MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.channel_index = 1 }.build()),
            updated,
        )
    }

    @Test
    fun removeBeaconTarget_removingTheOnlyRow_reseedsADefaultRowInstead() {
        val targets =
            listOf(
                MeshBeaconConfig.BroadcastTarget.Builder()
                    .also { wb ->
                        wb.channel_index = 4
                        wb.preset = ModemPreset.SHORT_FAST
                    }
                    .build(),
            )

        val updated = removeBeaconTarget(targets, index = 0)

        assertEquals(listOf(MeshBeaconConfig.BroadcastTarget.Builder().build()), updated)
    }

    // US, not EU_868: EU_868 is 869.4-869.65 MHz, a single slot, so there would be no second slot to pin to and the
    // pinned-radio case below could not be expressed at all.
    private val presetRadio =
        Config.LoRaConfig.Builder()
            .also { wb ->
                wb.region = RegionCode.US
                wb.modem_preset = ModemPreset.LONG_FAST
                wb.use_preset = true
            }
            .build()
    private val primaryChannel = ChannelSettings.Builder().also { wb -> wb.name = "HomeMesh" }.build()

    @Test
    fun stampBeaconConfigForSave_pinnedRadio_advertisesTheSlotItActuallySitsOn() {
        val plan = Channel(primaryChannel, presetRadio).frequencyPlan
        assertTrue(plan.numChannels > 1, "a one-slot region makes this vacuous")
        val derived = plan.slot!!
        val pin = if (derived == 1) 2 else 1
        val radioLora = presetRadio.newBuilder().also { wb -> wb.channel_num = pin }.build()

        val stamped =
            stampBeaconConfigForSave(
                MeshBeaconConfig.Builder().build(),
                MeshBeaconConfig.Builder().build(),
                radioLora,
                channelList = listOf(primaryChannel),
            )

        assertEquals(pin, stamped.broadcast_offer_frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_derivableSlot_advertisesNothing() {
        val stamped =
            stampBeaconConfigForSave(
                MeshBeaconConfig.Builder().build(),
                MeshBeaconConfig.Builder().build(),
                presetRadio,
                channelList = listOf(primaryChannel),
            )

        // A receiver works this slot out from the offer itself, so spending bytes on it would be waste.
        assertNull(stamped.broadcast_offer_frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_customLoraParams_preservesTheStoredSlot() {
        val radioLora = presetRadio.newBuilder().also { wb -> wb.use_preset = false }.build()
        val stored = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_offer_frequency_slot = 48 }.build()

        val stamped = stampBeaconConfigForSave(MeshBeaconConfig.Builder().build(), stored, radioLora, emptyList())

        assertEquals(48, stamped.broadcast_offer_frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_jpGridFlagControlsAdvertisedSlot() {
        val jpLongFastPinned6 =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.JP
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                    wb.channel_num = 6
                }
                .build()
        val defaultPrimary = ChannelSettings.Builder().also { wb -> wb.name = "LongFast" }.build()

        // Legacy JP derives slot 12 for LongFast so slot 6 must be advertised; ARIB derives slot 6 so it is omitted.
        val legacyStamped =
            stampBeaconConfigForSave(
                MeshBeaconConfig.Builder().build(),
                MeshBeaconConfig.Builder().build(),
                jpLongFastPinned6,
                channelList = listOf(defaultPrimary),
                jpAribGrid = false,
            )
        val aribStamped =
            stampBeaconConfigForSave(
                MeshBeaconConfig.Builder().build(),
                MeshBeaconConfig.Builder().build(),
                jpLongFastPinned6,
                channelList = listOf(defaultPrimary),
                jpAribGrid = true,
            )

        assertEquals(6, legacyStamped.broadcast_offer_frequency_slot)
        assertNull(aribStamped.broadcast_offer_frequency_slot)
    }

    @Test
    fun jpBeaconTargetSlots_followAribGridGate() {
        assertEquals(12, beaconTargetSlotCount(RegionCode.JP, ModemPreset.LONG_FAST, jpAribGrid = false))
        assertEquals(7, beaconTargetSlotCount(RegionCode.JP, ModemPreset.LONG_FAST, jpAribGrid = true))
        assertEquals(6, beaconTargetSlotCount(RegionCode.JP, ModemPreset.SHORT_TURBO, jpAribGrid = false))
        assertEquals(5, beaconTargetSlotCount(RegionCode.JP, ModemPreset.SHORT_TURBO, jpAribGrid = true))

        val slot8Target = MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.frequency_slot = 8 }.build()
        val legacySelected =
            selectBeaconTargetPreset(
                slot8Target,
                ModemPreset.LONG_FAST,
                ModemPreset.NARROW_SLOW,
                RegionCode.JP,
                jpAribGrid = false,
            )
        val aribSelected =
            selectBeaconTargetPreset(
                slot8Target,
                ModemPreset.LONG_FAST,
                ModemPreset.NARROW_SLOW,
                RegionCode.JP,
                jpAribGrid = true,
            )
        assertEquals(8, legacySelected.frequency_slot)
        assertNull(aribSelected.frequency_slot)

        val jpRadio = presetRadio.newBuilder().also { wb -> wb.region = RegionCode.JP }.build()
        val form = MeshBeaconConfig.Builder().also { wb -> wb.broadcast_targets = listOf(slot8Target) }.build()
        val legacySaved =
            stampBeaconConfigForSave(
                form,
                MeshBeaconConfig.Builder().build(),
                jpRadio,
                listOf(primaryChannel),
                jpAribGrid = false,
            )
        val aribSaved =
            stampBeaconConfigForSave(
                form,
                MeshBeaconConfig.Builder().build(),
                jpRadio,
                listOf(primaryChannel),
                jpAribGrid = true,
            )
        assertEquals(8, legacySaved.broadcast_targets.single().frequency_slot)
        assertNull(aribSaved.broadcast_targets.single().frequency_slot)
    }

    // Firmware: US is 902-928 MHz and LONG_FAST is 250 kHz wide.
    private val usLongFastSlots = 104
    private val longFastSlots = beaconTargetSlotCount(RegionCode.US, ModemPreset.LONG_FAST)
    private val shortTurboSlots = beaconTargetSlotCount(RegionCode.US, ModemPreset.SHORT_TURBO)

    @Test
    fun beaconTargetSlotCount_followsThePresetBandwidth() {
        assertEquals(usLongFastSlots, longFastSlots)
        assertTrue(shortTurboSlots in 1 until longFastSlots, "a wider preset holds fewer slots")
    }

    // Guards against over-clearing an in-range slot on preset change (paired with CannotHold_isCleared).
    @Test
    fun selectBeaconTargetPreset_slotTheNewPresetHolds_isKept() {
        val target = MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.frequency_slot = 1 }.build()

        val updated = selectBeaconTargetPreset(target, ModemPreset.SHORT_TURBO, ModemPreset.LONG_FAST, RegionCode.US)

        assertEquals(ModemPreset.SHORT_TURBO, updated.preset)
        assertEquals(1, updated.frequency_slot)
    }

    @Test
    fun selectBeaconTargetPreset_slotTheNewPresetCannotHold_isCleared() {
        val target = MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.frequency_slot = longFastSlots }.build()
        assertTrue(longFastSlots > shortTurboSlots, "the pin must be out of range for the new preset")

        val updated = selectBeaconTargetPreset(target, ModemPreset.SHORT_TURBO, ModemPreset.LONG_FAST, RegionCode.US)

        assertEquals(ModemPreset.SHORT_TURBO, updated.preset)
        assertNull(updated.frequency_slot)
    }

    @Test
    fun selectBeaconTargetPreset_defaultPreset_resolvesToTheCurrentPreset() {
        val target =
            MeshBeaconConfig.BroadcastTarget.Builder()
                .also { wb ->
                    wb.preset = ModemPreset.LONG_FAST
                    wb.frequency_slot = longFastSlots
                }
                .build()

        // Guards against over-clearing: resolves Default to LONG_FAST and keeps longFastSlots.
        val kept = selectBeaconTargetPreset(target, null, ModemPreset.LONG_FAST, RegionCode.US)
        assertNull(kept.preset)
        assertEquals(longFastSlots, kept.frequency_slot)

        // Discriminating case: resolves Default to SHORT_TURBO and clears the out-of-range pin.
        val cleared = selectBeaconTargetPreset(target, null, ModemPreset.SHORT_TURBO, RegionCode.US)
        assertNull(cleared.preset)
        assertNull(cleared.frequency_slot)
    }

    @Test
    fun beaconTargetSlotFallback_unsetOrAddressable_returnsNull() {
        assertNull(beaconTargetSlotFallback(null, longFastSlots))
        assertNull(beaconTargetSlotFallback(1, longFastSlots))
        assertNull(beaconTargetSlotFallback(longFastSlots, longFastSlots))
    }

    @Test
    fun beaconTargetSlotFallback_outOfRange_isKeptVisible() {
        assertEquals(longFastSlots, beaconTargetSlotFallback(longFastSlots, shortTurboSlots))
    }

    @Test
    fun legacySplitFlag_togglesWithoutDisturbingListenOrBroadcastBits() {
        val listen = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value
        val broadcast = MeshBeaconConfig.Flags.FLAG_BROADCAST_ENABLED.value
        val legacySplit = MeshBeaconConfig.Flags.FLAG_LEGACY_SPLIT.value

        val withSplit = (listen or broadcast).withFlag(legacySplit, true)
        assertEquals(listen or broadcast or legacySplit, withSplit)
        assertTrue(withSplit.hasFlag(legacySplit))
        assertTrue(withSplit.hasFlag(listen))
        assertTrue(withSplit.hasFlag(broadcast))

        val withoutSplit = withSplit.withFlag(legacySplit, false)
        assertEquals(listen or broadcast, withoutSplit)
    }

    @Test
    fun beaconTargetRegion_euTrioSwapsToPresetOwnerAndLeavesOtherRegionsAlone() {
        assertEquals(RegionCode.EU_N_868, beaconTargetRegion(RegionCode.EU_868, ModemPreset.NARROW_SLOW))
        assertEquals(RegionCode.EU_866, beaconTargetRegion(RegionCode.EU_868, ModemPreset.LITE_FAST))
        assertEquals(RegionCode.EU_868, beaconTargetRegion(RegionCode.EU_N_868, ModemPreset.LONG_FAST))
        assertEquals(RegionCode.EU_N_868, beaconTargetRegion(RegionCode.EU_866, ModemPreset.NARROW_FAST))
        assertEquals(RegionCode.US, beaconTargetRegion(RegionCode.US, ModemPreset.NARROW_SLOW))
        assertEquals(RegionCode.US, beaconTargetRegion(RegionCode.US, ModemPreset.LITE_FAST))
        assertEquals(RegionCode.US, beaconTargetRegion(RegionCode.US, ModemPreset.LONG_FAST))
    }

    @Test
    fun beaconTargetSlotCount_euTrioCountsInOwningSiblingRegion() {
        assertEquals(3, beaconTargetSlotCount(RegionCode.EU_868, ModemPreset.NARROW_SLOW))
        assertEquals(4, beaconTargetSlotCount(RegionCode.EU_868, ModemPreset.LITE_FAST))
        assertEquals(1, beaconTargetSlotCount(RegionCode.EU_868, ModemPreset.LONG_FAST))
        assertEquals(
            beaconTargetSlotCount(RegionCode.EU_868, ModemPreset.LONG_FAST),
            beaconTargetSlotCount(RegionCode.EU_N_868, ModemPreset.LONG_FAST),
        )
        assertEquals(usLongFastSlots, beaconTargetSlotCount(RegionCode.US, ModemPreset.LONG_FAST))
    }

    @Test
    fun selectBeaconTargetPreset_euTrioUsesSiblingSlotCount() {
        val target = MeshBeaconConfig.BroadcastTarget.Builder().also { wb -> wb.frequency_slot = 4 }.build()

        val narrow = selectBeaconTargetPreset(target, ModemPreset.NARROW_SLOW, ModemPreset.LONG_FAST, RegionCode.EU_868)
        assertEquals(ModemPreset.NARROW_SLOW, narrow.preset)
        assertNull(narrow.frequency_slot)

        val lite = selectBeaconTargetPreset(target, ModemPreset.LITE_FAST, ModemPreset.LONG_FAST, RegionCode.EU_868)
        assertEquals(ModemPreset.LITE_FAST, lite.preset)
        assertEquals(4, lite.frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_defaultPresetRow_clearsStalePinAfterRadioPresetShrinkAndKeepsInRangePin() {
        val shrunkRadio = presetRadio.newBuilder().also { wb -> wb.modem_preset = ModemPreset.SHORT_TURBO }.build()
        val form =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_targets =
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder().also { tb -> tb.frequency_slot = 60 }.build(),
                            MeshBeaconConfig.BroadcastTarget.Builder().also { tb -> tb.frequency_slot = 40 }.build(),
                        )
                }
                .build()

        val stamped =
            stampBeaconConfigForSave(form, MeshBeaconConfig.Builder().build(), shrunkRadio, listOf(primaryChannel))

        assertEquals(RegionCode.US, stamped.broadcast_targets[0].region)
        assertNull(stamped.broadcast_targets[0].frequency_slot)
        assertEquals(RegionCode.US, stamped.broadcast_targets[1].region)
        assertEquals(40, stamped.broadcast_targets[1].frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_explicitPresetRow_checksAgainstRowPresetNotRadioPreset() {
        val shrunkRadio = presetRadio.newBuilder().also { wb -> wb.modem_preset = ModemPreset.SHORT_TURBO }.build()
        val form =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_targets =
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { tb ->
                                    tb.preset = ModemPreset.LONG_FAST
                                    tb.frequency_slot = 60
                                }
                                .build(),
                        )
                }
                .build()

        val stamped =
            stampBeaconConfigForSave(form, MeshBeaconConfig.Builder().build(), shrunkRadio, listOf(primaryChannel))

        assertEquals(60, stamped.broadcast_targets.single().frequency_slot)
    }

    @Test
    fun stampBeaconConfigForSave_euTrioRow_clearsSlotOutsideOwningSiblingRegion() {
        val euRadio = presetRadio.newBuilder().also { wb -> wb.region = RegionCode.EU_868 }.build()
        val form =
            MeshBeaconConfig.Builder()
                .also { wb ->
                    wb.broadcast_targets =
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { tb ->
                                    tb.preset = ModemPreset.NARROW_SLOW
                                    tb.frequency_slot = 4
                                }
                                .build(),
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { tb ->
                                    tb.preset = ModemPreset.LITE_FAST
                                    tb.frequency_slot = 4
                                }
                                .build(),
                        )
                }
                .build()

        val stamped =
            stampBeaconConfigForSave(form, MeshBeaconConfig.Builder().build(), euRadio, listOf(primaryChannel))

        assertNull(stamped.broadcast_targets[0].frequency_slot)
        assertEquals(4, stamped.broadcast_targets[1].frequency_slot)
    }

    @Test
    fun sanitizeBeaconTargetSlot_clearsZeroAndKeepsPinWhenRegionSlotCountUnknown() {
        assertNull(sanitizeBeaconTargetSlot(0, RegionCode.US, ModemPreset.LONG_FAST))
        // UA_868 is a proto region the app has no band for, so its slot count is 0 and any pin is left alone.
        assertEquals(0, beaconTargetSlotCount(RegionCode.UA_868, ModemPreset.LONG_FAST))
        assertEquals(7, sanitizeBeaconTargetSlot(7, RegionCode.UA_868, ModemPreset.LONG_FAST))
    }
}
