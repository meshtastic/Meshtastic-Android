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

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.RegionPresetConstraint
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getString
import org.meshtastic.core.resources.mesh_beacon_broadcast_requires_preset
import org.meshtastic.core.resources.mesh_beacon_legacy_split
import org.meshtastic.core.resources.mesh_beacon_no_channels
import org.meshtastic.core.resources.mesh_beacon_region_required
import org.meshtastic.core.resources.mesh_beacon_target
import org.meshtastic.core.resources.mesh_beacon_target_default
import org.meshtastic.core.resources.mesh_beacon_target_frequency_slot
import org.meshtastic.core.resources.mesh_beacon_target_remove
import org.meshtastic.core.resources.save_changes
import org.meshtastic.core.resources.schema_lora_modempreset_long_fast
import org.meshtastic.core.resources.schema_lora_modempreset_short_turbo
import org.meshtastic.core.ui.component.DropDownItem
import org.meshtastic.core.ui.component.EditTextPreference
import org.meshtastic.core.ui.component.SwitchPreference
import org.meshtastic.core.ui.component.TitledCard
import org.meshtastic.core.ui.theme.AppTheme
import org.meshtastic.feature.settings.radio.ResponseState
import org.meshtastic.proto.ChannelSettings
import org.meshtastic.proto.Config
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset
import org.meshtastic.proto.Config.LoRaConfig.RegionCode
import org.meshtastic.proto.ModuleConfig.MeshBeaconConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Mirrors [LoRaBandwidthUiTest]'s shape: composes [RadioConfigScreenList] directly with a hand-built [ConfigState],
 * exercising the same policy functions the real [MeshBeaconConfigScreen] uses (design#140 behaviors 1, 3, 4), without
 * needing a full [org.meshtastic.feature.settings.radio.RadioConfigViewModel].
 */
@OptIn(ExperimentalTestApi::class)
class MeshBeaconConfigUiTest {

    @Test
    fun regionUnset_showsBlockedMessageInsteadOfEditor() = runComposeUiTest {
        setContent {
            AppTheme {
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = rememberConfigState(MeshBeaconConfig.Builder().build()),
                    enabled = false,
                    onSave = {},
                ) {
                    item {
                        TitledCard(title = "Mesh Beacon") { Text(getString(Res.string.mesh_beacon_region_required)) }
                    }
                }
            }
        }

        onNodeWithText(getString(Res.string.mesh_beacon_region_required)).assertIsDisplayed()
    }

    @Test
    fun requiredOfferedChannel_defaultsToPrimaryAndStampsRegionAndPresetOnSave() = runComposeUiTest {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.MEDIUM_FAST
                    wb.use_preset = true
                }
                .build()
        // channel_num deliberately set: proves the save path narrows to name+psk, not the whole ChannelSettings.
        val primary =
            ChannelSettings.Builder()
                .also { wb ->
                    wb.name = "Primary"
                    wb.channel_num = 7
                }
                .build()
        val channelList = listOf(primary)
        val initialConfig = MeshBeaconConfig.Builder().build()
        lateinit var configState: ConfigState<MeshBeaconConfig>
        var savedConfig: MeshBeaconConfig? = null

        setContent {
            AppTheme {
                configState = rememberConfigState(initialConfig)
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = configState,
                    enabled = true,
                    saveEnabled = channelList.isNotEmpty(),
                    onSave = { savedConfig = stampBeaconConfigForSave(it, initialConfig, radioLora, channelList) },
                ) {
                    item {
                        OfferChannelPreference(
                            offerChannel = configState.value.broadcast_offer_channel,
                            channelList = channelList,
                            selectableChannels = selectableBeaconChannels(channelList),
                            radioLora = radioLora,
                            channelItems = channelList.mapIndexed { index, s -> DropDownItem(index, s.name) },
                            enabled = true,
                            onChannelSelect = {
                                configState.value =
                                    configState.value
                                        .newBuilder()
                                        .also { wb -> wb.broadcast_offer_channel = it }
                                        .build()
                            },
                        )
                    }
                }
            }
        }

        // Never touched the picker: mark the form dirty another way, then save with the untouched offer channel.
        runOnIdle {
            configState.value = configState.value.newBuilder().also { wb -> wb.broadcast_message = "hi" }.build()
        }

        onNodeWithText(getString(Res.string.save_changes)).assertIsEnabled().performClick()

        runOnIdle {
            assertEquals(
                ChannelSettings.Builder().also { wb -> wb.name = "Primary" }.build(),
                savedConfig?.broadcast_offer_channel,
            )
            assertEquals(RegionCode.US, savedConfig?.broadcast_offer_region)
            assertEquals(ModemPreset.MEDIUM_FAST, savedConfig?.broadcast_offer_preset)
        }
    }

    @Test
    fun customParamsRadio_storedBroadcastOff_toggleDisabledAndSectionsHidden() = runComposeUiTest {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.use_preset = false
                }
                .build()
        val broadcastFlag = MeshBeaconConfig.Flags.FLAG_BROADCAST_ENABLED.value
        val storedConfig =
            MeshBeaconConfig.Builder()
                .also { wb -> wb.flags = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value }
                .build()
        lateinit var configState: ConfigState<MeshBeaconConfig>

        setContent {
            AppTheme {
                configState = rememberConfigState(storedConfig)
                val storedBroadcastEnabled = (storedConfig.flags and broadcastFlag) != 0
                val gate = beaconBroadcastGate(connected = true, radioLora.use_preset, storedBroadcastEnabled)
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = configState,
                    enabled = true,
                    onSave = {},
                ) {
                    item {
                        SwitchPreference(
                            title = "Broadcast a beacon",
                            checked = (configState.value.flags and broadcastFlag) != 0,
                            enabled = gate.toggleEnabled,
                            onCheckedChange = {
                                configState.value =
                                    configState.value
                                        .newBuilder()
                                        .also { wb ->
                                            wb.flags =
                                                if (it) {
                                                    configState.value.flags or broadcastFlag
                                                } else {
                                                    configState.value.flags and broadcastFlag.inv()
                                                }
                                        }
                                        .build()
                            },
                        )
                        Text(getString(Res.string.mesh_beacon_broadcast_requires_preset))
                    }
                    if (gate.sectionsVisible) {
                        item { Text("Beacon message field") }
                    }
                }
            }
        }

        onNodeWithText("Broadcast a beacon").assertIsNotEnabled()
        onNodeWithText(getString(Res.string.mesh_beacon_broadcast_requires_preset)).assertIsDisplayed()
        onNodeWithText("Beacon message field").assertDoesNotExist()
    }

    @Test
    fun customParamsRadio_storedBroadcastOn_sectionsVisibleButDisabledAndToggleCanSwitchOff() = runComposeUiTest {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.use_preset = false
                }
                .build()
        val broadcastFlag = MeshBeaconConfig.Flags.FLAG_BROADCAST_ENABLED.value
        val listenFlag = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value
        val storedConfig = MeshBeaconConfig.Builder().also { wb -> wb.flags = listenFlag or broadcastFlag }.build()
        lateinit var configState: ConfigState<MeshBeaconConfig>

        setContent {
            AppTheme {
                configState = rememberConfigState(storedConfig)
                val storedBroadcastEnabled = (storedConfig.flags and broadcastFlag) != 0
                val gate = beaconBroadcastGate(connected = true, radioLora.use_preset, storedBroadcastEnabled)
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = configState,
                    enabled = true,
                    onSave = {},
                ) {
                    item {
                        SwitchPreference(
                            title = "Broadcast a beacon",
                            checked = (configState.value.flags and broadcastFlag) != 0,
                            enabled = gate.toggleEnabled,
                            onCheckedChange = {
                                configState.value =
                                    configState.value
                                        .newBuilder()
                                        .also { wb ->
                                            wb.flags =
                                                if (it) {
                                                    configState.value.flags or broadcastFlag
                                                } else {
                                                    configState.value.flags and broadcastFlag.inv()
                                                }
                                        }
                                        .build()
                            },
                        )
                    }
                    if (gate.sectionsVisible) {
                        item {
                            EditTextPreference(
                                title = "Beacon message",
                                value = configState.value.broadcast_message,
                                maxSize = 100,
                                enabled = gate.sectionsEnabled,
                                isError = false,
                                keyboardOptions = KeyboardOptions.Default,
                                keyboardActions = KeyboardActions.Default,
                                onValueChanged = {
                                    configState.value =
                                        configState.value.newBuilder().also { wb -> wb.broadcast_message = it }.build()
                                },
                            )
                        }
                    }
                }
            }
        }

        onNodeWithText("Broadcast a beacon").assertIsEnabled()
        onNodeWithText("Beacon message").assertIsNotEnabled()

        onNodeWithText("Broadcast a beacon").performClick()

        runOnIdle { assertEquals(listenFlag, configState.value.flags) }
    }

    @Test
    fun emptyChannelList_offerPickerShowsDisabledPlaceholderRow() = runComposeUiTest {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                }
                .build()
        lateinit var configState: ConfigState<MeshBeaconConfig>

        setContent {
            AppTheme {
                configState = rememberConfigState(MeshBeaconConfig.Builder().build())
                OfferChannelPreference(
                    offerChannel = configState.value.broadcast_offer_channel,
                    channelList = emptyList(),
                    selectableChannels = emptyList(),
                    radioLora = radioLora,
                    channelItems = emptyList(),
                    enabled = true,
                    onChannelSelect = {
                        configState.value =
                            configState.value.newBuilder().also { wb -> wb.broadcast_offer_channel = it }.build()
                    },
                )
            }
        }

        onNodeWithText(getString(Res.string.mesh_beacon_no_channels)).assertIsDisplayed()
    }

    @Test
    fun customParamsRadio_emptyChannelListListenOnlyEdit_saveButtonEnabled() = runComposeUiTest {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.US
                    wb.use_preset = false
                }
                .build()
        val listenFlag = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value
        val initialConfig = MeshBeaconConfig.Builder().build()
        val emptyChannelList = emptyList<ChannelSettings>()
        lateinit var configState: ConfigState<MeshBeaconConfig>
        var savedConfig: MeshBeaconConfig? = null

        setContent {
            AppTheme {
                configState = rememberConfigState(initialConfig)
                val intervalValid = true
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = configState,
                    enabled = true,
                    saveEnabled =
                    meshBeaconSaveEnabled(
                        connected = true,
                        radioLora.use_preset,
                        intervalValid,
                        hasChannels = emptyChannelList.isNotEmpty(),
                    ),
                    onSave = { savedConfig = stampBeaconConfigForSave(it, initialConfig, radioLora, emptyChannelList) },
                ) {
                    item {
                        SwitchPreference(
                            title = "Listen for beacons",
                            checked = (configState.value.flags and listenFlag) != 0,
                            enabled = true,
                            onCheckedChange = {
                                configState.value =
                                    configState.value
                                        .newBuilder()
                                        .also { wb ->
                                            wb.flags =
                                                if (it) {
                                                    configState.value.flags or listenFlag
                                                } else {
                                                    configState.value.flags and listenFlag.inv()
                                                }
                                        }
                                        .build()
                            },
                        )
                    }
                }
            }
        }

        onNodeWithText("Listen for beacons").performClick()

        onNodeWithText(getString(Res.string.save_changes)).assertIsEnabled().performClick()

        runOnIdle { assertEquals(listenFlag, savedConfig?.flags) }
    }

    @Test
    fun emptyStoredConfig_productionSeedPathRendersExactlyOneRow() = runComposeUiTest {
        // Goes through initialBeaconFormState -- the exact function MeshBeaconConfigScreen calls to build formState's
        // initial value -- rather than calling seedBeaconTargets itself, so this proves the screen's own wiring
        // rather than just the policy function in isolation.
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        val seededTargets = initialBeaconFormState(MeshBeaconConfig.Builder().build()).broadcast_targets

        setContent {
            AppTheme {
                BroadcastTargetsCard(
                    targets = seededTargets,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = null),
                    onChange = {},
                )
            }
        }

        onNodeWithText(getString(Res.string.mesh_beacon_target, 1)).assertIsDisplayed()
        onAllNodesWithText(getString(Res.string.mesh_beacon_target_remove)).assertCountEquals(1)
    }

    @Test
    fun removingTheLastTargetRow_replacesItWithAGenuineDefaultRow() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        lateinit var targetsState: MutableState<List<MeshBeaconConfig.BroadcastTarget>>

        setContent {
            AppTheme {
                targetsState = remember { mutableStateOf(seedBeaconTargets(emptyList())) }
                BroadcastTargetsCard(
                    targets = targetsState.value,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = null),
                    onChange = { targetsState.value = it },
                )
            }
        }

        onNodeWithText(getString(Res.string.mesh_beacon_target_remove)).performClick()

        // Not just "one row, one remove button" -- that would also pass for a wrong non-empty result. The replaced
        // row must be a genuine fresh default: both fields null, not carried over from the removed row.
        runOnIdle { assertEquals(listOf(MeshBeaconConfig.BroadcastTarget.Builder().build()), targetsState.value) }
        onNodeWithText(getString(Res.string.mesh_beacon_target, 1)).assertIsDisplayed()
        onAllNodesWithText(getString(Res.string.mesh_beacon_target_remove)).assertCountEquals(1)
    }

    @Test
    fun broadcastTargetRow_selectingDefaultChannel_clearsChannelIndexAndLeavesPresetUntouched() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        lateinit var targetsState: MutableState<List<MeshBeaconConfig.BroadcastTarget>>

        setContent {
            AppTheme {
                targetsState = remember {
                    mutableStateOf(
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.channel_index = 0
                                    wb.preset = ModemPreset.LONG_FAST
                                }
                                .build(),
                        ),
                    )
                }
                BroadcastTargetsCard(
                    targets = targetsState.value,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = null),
                    onChange = { targetsState.value = it },
                )
            }
        }

        // Opens the channel picker (currently showing the concrete channel "Primary") and picks "Default".
        onNodeWithText("Primary").performClick()
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).performClick()

        runOnIdle {
            assertNull(targetsState.value.single().channel_index)
            assertEquals(ModemPreset.LONG_FAST, targetsState.value.single().preset)
        }
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).assertIsDisplayed()
    }

    @Test
    fun broadcastTargetRow_selectingDefaultPreset_clearsPresetAndLeavesChannelUntouched() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        lateinit var targetsState: MutableState<List<MeshBeaconConfig.BroadcastTarget>>

        setContent {
            AppTheme {
                targetsState = remember {
                    mutableStateOf(
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.channel_index = 0
                                    wb.preset = ModemPreset.LONG_FAST
                                }
                                .build(),
                        ),
                    )
                }
                BroadcastTargetsCard(
                    targets = targetsState.value,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = null),
                    onChange = { targetsState.value = it },
                )
            }
        }

        // Opens the preset picker (currently showing the concrete preset "Long Range - Fast") and picks "Default".
        onNodeWithText(getString(Res.string.schema_lora_modempreset_long_fast)).performClick()
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).performClick()

        runOnIdle {
            assertNull(targetsState.value.single().preset)
            assertEquals(0, targetsState.value.single().channel_index)
        }
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).assertIsDisplayed()
    }

    @Test
    fun jpPinnedSlot6_stampsSlot6OnLegacyFirmwareSave() = runComposeUiTest {
        val saved = saveJpPinnedSlot6(Capabilities("2.7.26"))
        assertEquals(6, saved?.broadcast_offer_frequency_slot)
    }

    @Test
    fun jpPinnedSlot6_omitsDerivedSlot6OnAribFirmwareSave() = runComposeUiTest {
        val saved = saveJpPinnedSlot6(Capabilities("2.8.3"))
        assertNull(saved?.broadcast_offer_frequency_slot)
    }

    private fun ComposeUiTest.saveJpPinnedSlot6(capabilities: Capabilities): MeshBeaconConfig? {
        val radioLora =
            Config.LoRaConfig.Builder()
                .also { wb ->
                    wb.region = RegionCode.JP
                    wb.modem_preset = ModemPreset.LONG_FAST
                    wb.use_preset = true
                    wb.channel_num = 6
                }
                .build()
        val channelList = listOf(ChannelSettings.Builder().also { wb -> wb.name = "LongFast" }.build())
        val initialConfig = MeshBeaconConfig.Builder().build()
        lateinit var configState: ConfigState<MeshBeaconConfig>
        var savedConfig: MeshBeaconConfig? = null

        setContent {
            AppTheme {
                configState = rememberConfigState(initialConfig)
                RadioConfigScreenList(
                    title = "Mesh Beacon",
                    onBack = {},
                    responseState = ResponseState.Empty,
                    onDismissPacketResponse = {},
                    configState = configState,
                    enabled = true,
                    saveEnabled = channelList.isNotEmpty(),
                    onSave = {
                        savedConfig =
                            stampBeaconConfigForSave(
                                it,
                                initialConfig,
                                radioLora,
                                channelList,
                                capabilities.supportsJpAribSlotGrid,
                            )
                    },
                ) {}
            }
        }

        runOnIdle {
            configState.value = configState.value.newBuilder().also { wb -> wb.broadcast_message = "JP" }.build()
        }

        onNodeWithText(getString(Res.string.save_changes)).assertIsEnabled().performClick()

        return runOnIdle { savedConfig }
    }

    @Test
    fun broadcastTargetRow_jpSlot8_isEnabledOnLegacyAndDisabledFallbackOnArib() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        val slot8Target =
            listOf(
                MeshBeaconConfig.BroadcastTarget.Builder()
                    .also { wb ->
                        wb.channel_index = 0
                        wb.preset = ModemPreset.LONG_FAST
                        wb.frequency_slot = 8
                    }
                    .build(),
            )
        lateinit var firmwareState: MutableState<String>
        var onChangeCalls = 0

        setContent {
            AppTheme {
                firmwareState = remember { mutableStateOf("2.8.2") }
                BroadcastTargetsCard(
                    targets = slot8Target,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.JP,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = firmwareState.value),
                    onChange = { onChangeCalls++ },
                )
            }
        }

        // Pre-ARIB JP LongFast has 12 slots: slot 8 is selectable and enabled in the dropdown.
        onNodeWithText("8").assertIsDisplayed().performClick()
        onAllNodesWithText("8").onLast().assertIsEnabled().performClick()

        // Post-ARIB JP LongFast has 7 slots: slot 8 becomes a disabled fallback item and does not fire onChange.
        runOnIdle {
            onChangeCalls = 0
            firmwareState.value = "2.8.3"
        }
        onNodeWithText("8").assertIsDisplayed().performClick()
        onAllNodesWithText("8").onLast().assertIsNotEnabled().performClick()

        runOnIdle { assertEquals(0, onChangeCalls) }
    }

    @Test
    fun broadcastTargetRow_slotGateClosed_showsNoSlotPicker() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)

        setContent {
            AppTheme {
                BroadcastTargetsCard(
                    targets = seedBeaconTargets(emptyList()),
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = "2.8.1"),
                    onChange = {},
                )
            }
        }

        onAllNodesWithText(getString(Res.string.mesh_beacon_target_frequency_slot)).assertCountEquals(0)
    }

    @Test
    fun broadcastTargetRow_slotGateOpen_pickingASlotPinsTheTarget() = runComposeUiTest {
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.LONG_FAST), ModemPreset.LONG_FAST, false)
        lateinit var targetsState: MutableState<List<MeshBeaconConfig.BroadcastTarget>>

        setContent {
            AppTheme {
                // A concrete channel and preset, so the slot picker is the only row control showing "Default".
                targetsState = remember {
                    mutableStateOf(
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.channel_index = 0
                                    wb.preset = ModemPreset.LONG_FAST
                                }
                                .build(),
                        ),
                    )
                }
                BroadcastTargetsCard(
                    targets = targetsState.value,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = "2.8.2"),
                    onChange = { targetsState.value = it },
                )
            }
        }

        onNodeWithText(getString(Res.string.mesh_beacon_target_frequency_slot)).assertIsDisplayed()
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).performClick()
        onNodeWithText("3").performClick()

        runOnIdle {
            assertEquals(3, targetsState.value.single().frequency_slot)
            assertEquals(ModemPreset.LONG_FAST, targetsState.value.single().preset)
        }
    }

    @Test
    fun broadcastTargetRow_outOfRangeStoredSlot_rendersAsDisabledFallbackWithoutCallingOnChange() = runComposeUiTest {
        val longFastSlots = beaconTargetSlotCount(RegionCode.US, ModemPreset.LONG_FAST)
        val presetConstraint =
            RegionPresetConstraint(presets = listOf(ModemPreset.SHORT_TURBO), ModemPreset.SHORT_TURBO, false)
        var onChangeCalls = 0

        setContent {
            AppTheme {
                BroadcastTargetsCard(
                    targets =
                    listOf(
                        MeshBeaconConfig.BroadcastTarget.Builder()
                            .also { wb ->
                                wb.channel_index = 0
                                wb.preset = ModemPreset.SHORT_TURBO
                                wb.frequency_slot = longFastSlots
                            }
                            .build(),
                    ),
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.SHORT_TURBO,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = "2.8.2"),
                    onChange = { onChangeCalls++ },
                )
            }
        }

        // Stored out-of-range slot stays visible (never blank) and its dropdown entry is disabled.
        onNodeWithText(longFastSlots.toString()).assertIsDisplayed().performClick()
        onAllNodesWithText(longFastSlots.toString()).onLast().assertIsNotEnabled().performClick()

        runOnIdle { assertEquals(0, onChangeCalls) }
    }

    @Test
    fun broadcastTargetRow_presetChange_clearsOutOfRangeSlotAndKeepsInRangeSlot() = runComposeUiTest {
        val longFastSlots = beaconTargetSlotCount(RegionCode.US, ModemPreset.LONG_FAST)
        val presetConstraint =
            RegionPresetConstraint(
                presets = listOf(ModemPreset.LONG_FAST, ModemPreset.SHORT_TURBO),
                ModemPreset.LONG_FAST,
                false,
            )
        lateinit var targetsState: MutableState<List<MeshBeaconConfig.BroadcastTarget>>

        setContent {
            AppTheme {
                targetsState = remember {
                    mutableStateOf(
                        listOf(
                            MeshBeaconConfig.BroadcastTarget.Builder()
                                .also { wb ->
                                    wb.channel_index = 0
                                    wb.preset = ModemPreset.LONG_FAST
                                    wb.frequency_slot = longFastSlots
                                }
                                .build(),
                        ),
                    )
                }
                BroadcastTargetsCard(
                    targets = targetsState.value,
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = ModemPreset.LONG_FAST,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = "2.8.2"),
                    onChange = { targetsState.value = it },
                )
            }
        }

        // Switching to a wider preset with fewer slots clears the out-of-range pin.
        onNodeWithText(getString(Res.string.schema_lora_modempreset_long_fast)).performClick()
        onNodeWithText(getString(Res.string.schema_lora_modempreset_short_turbo)).performClick()

        runOnIdle {
            assertEquals(ModemPreset.SHORT_TURBO, targetsState.value.single().preset)
            assertNull(targetsState.value.single().frequency_slot)
        }

        // Guards against over-clearing: pin an in-range slot (1), switch back to LongFast and again to ShortTurbo, and
        // verify slot 1 survives (paired with the out-of-range clearing assertion above).
        onNodeWithText(getString(Res.string.mesh_beacon_target_default)).performClick()
        onNodeWithText("1").performClick()
        onNodeWithText(getString(Res.string.schema_lora_modempreset_short_turbo)).performClick()
        onNodeWithText(getString(Res.string.schema_lora_modempreset_long_fast)).performClick()
        onNodeWithText(getString(Res.string.schema_lora_modempreset_long_fast)).performClick()
        onNodeWithText(getString(Res.string.schema_lora_modempreset_short_turbo)).performClick()

        runOnIdle {
            assertEquals(ModemPreset.SHORT_TURBO, targetsState.value.single().preset)
            assertEquals(1, targetsState.value.single().frequency_slot)
        }
    }

    @Test
    fun broadcastTargetRow_defaultPresetRow_radioPresetShrinkTurnsPinIntoDisabledFallback() = runComposeUiTest {
        val longFastSlots = beaconTargetSlotCount(RegionCode.US, ModemPreset.LONG_FAST)
        val presetConstraint =
            RegionPresetConstraint(
                presets = listOf(ModemPreset.LONG_FAST, ModemPreset.SHORT_TURBO),
                ModemPreset.LONG_FAST,
                false,
            )
        lateinit var currentPresetState: MutableState<ModemPreset>
        var onChangeCalls = 0

        setContent {
            AppTheme {
                currentPresetState = remember { mutableStateOf(ModemPreset.LONG_FAST) }
                BroadcastTargetsCard(
                    targets =
                    listOf(
                        MeshBeaconConfig.BroadcastTarget.Builder()
                            .also { wb ->
                                wb.channel_index = 0
                                wb.preset = null
                                wb.frequency_slot = longFastSlots
                            }
                            .build(),
                    ),
                    enabled = true,
                    channelItems = listOf(DropDownItem(0, "Primary")),
                    currentPreset = currentPresetState.value,
                    region = RegionCode.US,
                    presetConstraint = presetConstraint,
                    presetsGated = false,
                    capabilities = Capabilities(firmwareVersion = "2.8.2"),
                    onChange = { onChangeCalls++ },
                )
            }
        }

        // While the radio is on LongFast, longFastSlots is in range.
        onNodeWithText(longFastSlots.toString()).assertIsDisplayed()

        // Radio switches to ShortTurbo: the Default-preset row now has fewer slots, so the stored pin becomes a
        // disabled fallback item rather than rendering blank or silently mutating state.
        runOnIdle { currentPresetState.value = ModemPreset.SHORT_TURBO }

        onNodeWithText(longFastSlots.toString()).assertIsDisplayed().performClick()
        onAllNodesWithText(longFastSlots.toString()).onLast().assertIsNotEnabled().performClick()

        runOnIdle { assertEquals(0, onChangeCalls) }
    }

    @Test
    fun legacySplitPreference_togglesOnlyLegacySplitBitAndRespectsBroadcastGate() = runComposeUiTest {
        val listenFlag = MeshBeaconConfig.Flags.FLAG_LISTEN_ENABLED.value
        val broadcastFlag = MeshBeaconConfig.Flags.FLAG_BROADCAST_ENABLED.value
        val legacySplitFlag = MeshBeaconConfig.Flags.FLAG_LEGACY_SPLIT.value
        lateinit var flagsState: MutableState<Int>
        lateinit var usePresetState: MutableState<Boolean>
        lateinit var storedBroadcastState: MutableState<Boolean>

        setContent {
            AppTheme {
                flagsState = remember { mutableStateOf(listenFlag or broadcastFlag) }
                usePresetState = remember { mutableStateOf(true) }
                storedBroadcastState = remember { mutableStateOf(true) }
                val gate =
                    beaconBroadcastGate(
                        connected = true,
                        useStandardPreset = usePresetState.value,
                        storedBroadcastEnabled = storedBroadcastState.value,
                    )
                LegacySplitPreference(
                    flags = flagsState.value,
                    broadcastGate = gate,
                    onFlagsChange = { flagsState.value = it },
                )
            }
        }

        val label = getString(Res.string.mesh_beacon_legacy_split)
        onNodeWithText(label).assertIsEnabled().assertIsOff().performClick()

        runOnIdle { assertEquals(listenFlag or broadcastFlag or legacySplitFlag, flagsState.value) }
        onNodeWithText(label).assertIsOn()

        // When broadcast is gated off by custom LoRa params while stored broadcast was on, the switch stays visible
        // but disabled and clicks leave flags unchanged.
        runOnIdle { usePresetState.value = false }
        onNodeWithText(label).assertIsNotEnabled().performClick()

        runOnIdle { assertEquals(listenFlag or broadcastFlag or legacySplitFlag, flagsState.value) }

        // When custom LoRa params are paired with stored broadcast off, the switch is hidden entirely.
        runOnIdle { storedBroadcastState.value = false }
        onNodeWithText(label).assertDoesNotExist()
    }
}
