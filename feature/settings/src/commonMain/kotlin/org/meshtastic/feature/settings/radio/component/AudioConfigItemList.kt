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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.Capabilities
import org.meshtastic.core.model.schemaLabelRes
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.audio
import org.meshtastic.core.resources.audio_bitrate_codec2_700
import org.meshtastic.core.resources.audio_bitrate_codec2_700b
import org.meshtastic.core.resources.audio_config
import org.meshtastic.core.resources.schema_audio_bitrate
import org.meshtastic.core.resources.schema_audio_bitrate_description
import org.meshtastic.core.resources.schema_audio_codec2_enabled
import org.meshtastic.core.resources.schema_audio_codec2_enabled_description
import org.meshtastic.core.resources.schema_audio_i2s_din
import org.meshtastic.core.resources.schema_audio_i2s_sck
import org.meshtastic.core.resources.schema_audio_i2s_sd
import org.meshtastic.core.resources.schema_audio_i2s_ws
import org.meshtastic.core.resources.schema_audio_ptt_pin
import org.meshtastic.core.resources.schema_audio_ptt_pin_description
import org.meshtastic.core.ui.component.DropDownPreference
import org.meshtastic.core.ui.component.EditTextPreference
import org.meshtastic.core.ui.component.SwitchPreference
import org.meshtastic.core.ui.component.TitledCard
import org.meshtastic.feature.settings.navigation.ModuleRoute
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.radio.RebootBehavior
import org.meshtastic.feature.settings.search.SettingsSearchCatalog
import org.meshtastic.proto.ModuleConfig

/**
 * Bitrates to offer. The firmware's codec2 library has modes 3200, 2400, 1600, 1400, 1300, 1200, 700 and 700B; 700C and
 * 450 need a newer build ([supportsNewModes]). The proto deprecates 700 and 700B, but older firmware still runs them.
 * The current [selected] value always stays so the form never drops it.
 */
internal fun audioBitrateOptions(
    supportsNewModes: Boolean,
    selected: ModuleConfig.AudioConfig.Audio_Baud,
): List<ModuleConfig.AudioConfig.Audio_Baud> = ModuleConfig.AudioConfig.Audio_Baud.entries.filter {
    it.name != "UNRECOGNIZED" &&
        (
            it == selected ||
                supportsNewModes ||
                (
                    it != ModuleConfig.AudioConfig.Audio_Baud.CODEC2_700C &&
                        it != ModuleConfig.AudioConfig.Audio_Baud.CODEC2_450
                    )
            )
}

// The schema omits labels for the proto-deprecated 700 and 700B, so those two come from strings.xml.
@Composable
private fun audioBitrateLabel(baud: ModuleConfig.AudioConfig.Audio_Baud): String = when (baud) {
    ModuleConfig.AudioConfig.Audio_Baud.CODEC2_700 -> stringResource(Res.string.audio_bitrate_codec2_700)
    ModuleConfig.AudioConfig.Audio_Baud.CODEC2_700B -> stringResource(Res.string.audio_bitrate_codec2_700b)
    else -> baud.schemaLabelRes()?.let { stringResource(it) } ?: baud.name
}

@Composable
fun AudioConfigScreen(viewModel: RadioConfigViewModel, onBack: () -> Unit) {
    val state by viewModel.radioConfigState.collectAsStateWithLifecycle()
    val audioConfig = state.moduleConfig.audio ?: ModuleConfig.AudioConfig.Builder().build()
    val formState = rememberConfigState(initialValue = audioConfig)
    val focusManager = LocalFocusManager.current
    val capabilities = remember(state.metadata?.firmware_version) { Capabilities(state.metadata?.firmware_version) }

    RadioConfigScreenList(
        rebootBehavior = RebootBehavior.ALWAYS,
        title = stringResource(Res.string.audio),
        onBack = onBack,
        configState = formState,
        enabled = state.connected,
        responseState = state.responseState,
        showConnectPrompt = state.connectPromptVisible,
        onDismissPacketResponse = viewModel::clearPacketResponse,
        onSave = {
            val config = ModuleConfig.Builder().also { wb -> wb.audio = it }.build()
            viewModel.setModuleConfig(config)
        },
    ) {
        fieldItem(SettingsSearchCatalog.fieldKeys(ModuleRoute.AUDIO.route)) {
            TitledCard(title = stringResource(Res.string.audio_config)) {
                SwitchPreference(
                    title = stringResource(Res.string.schema_audio_codec2_enabled),
                    modifier = Modifier.settingsField(Res.string.schema_audio_codec2_enabled),
                    summary = stringResource(Res.string.schema_audio_codec2_enabled_description),
                    checked = formState.value.codec2_enabled,
                    enabled = state.connected,
                    onCheckedChange = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.codec2_enabled = it }.build()
                    },
                    containerColor = CardDefaults.cardColors().containerColor,
                )
                HorizontalDivider()
                EditTextPreference(
                    title = stringResource(Res.string.schema_audio_ptt_pin),
                    modifier = Modifier.settingsField(Res.string.schema_audio_ptt_pin),
                    summary = stringResource(Res.string.schema_audio_ptt_pin_description),
                    value = formState.value.ptt_pin,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.ptt_pin = it }.build()
                    },
                )
                val bitrateItems =
                    audioBitrateOptions(capabilities.supportsCodec2Modes700cAnd450, formState.value.bitrate).map {
                        it to audioBitrateLabel(it)
                    }
                DropDownPreference(
                    title = stringResource(Res.string.schema_audio_bitrate),
                    modifier = Modifier.settingsField(Res.string.schema_audio_bitrate),
                    summary = stringResource(Res.string.schema_audio_bitrate_description),
                    enabled = state.connected,
                    items = bitrateItems,
                    selectedItem = formState.value.bitrate,
                    onItemSelected = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.bitrate = it }.build()
                    },
                )
                HorizontalDivider()
                EditTextPreference(
                    title = stringResource(Res.string.schema_audio_i2s_ws),
                    modifier = Modifier.settingsField(Res.string.schema_audio_i2s_ws),
                    value = formState.value.i2s_ws,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.i2s_ws = it }.build()
                    },
                )
                EditTextPreference(
                    title = stringResource(Res.string.schema_audio_i2s_sd),
                    modifier = Modifier.settingsField(Res.string.schema_audio_i2s_sd),
                    value = formState.value.i2s_sd,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.i2s_sd = it }.build()
                    },
                )
                EditTextPreference(
                    title = stringResource(Res.string.schema_audio_i2s_din),
                    modifier = Modifier.settingsField(Res.string.schema_audio_i2s_din),
                    value = formState.value.i2s_din,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.i2s_din = it }.build()
                    },
                )
                EditTextPreference(
                    title = stringResource(Res.string.schema_audio_i2s_sck),
                    modifier = Modifier.settingsField(Res.string.schema_audio_i2s_sck),
                    value = formState.value.i2s_sck,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.i2s_sck = it }.build()
                    },
                )
            }
        }
    }
}
