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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.schemaDescriptionRes
import org.meshtastic.core.model.util.IS_DEBUG
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.accept
import org.meshtastic.core.resources.are_you_sure
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.clear_time_zone
import org.meshtastic.core.resources.config_device_ledHeartbeatEnabled_summary
import org.meshtastic.core.resources.config_device_tripleClickAsAdHocPing_summary
import org.meshtastic.core.resources.config_device_tzdef_summary
import org.meshtastic.core.resources.config_device_use_phone_tz
import org.meshtastic.core.resources.device
import org.meshtastic.core.resources.device_storage_ui_title
import org.meshtastic.core.resources.device_theme_language
import org.meshtastic.core.resources.file_entry
import org.meshtastic.core.resources.files_available
import org.meshtastic.core.resources.gpio
import org.meshtastic.core.resources.hardware
import org.meshtastic.core.resources.i_know_what_i_m_doing
import org.meshtastic.core.resources.no_files_manifested
import org.meshtastic.core.resources.options
import org.meshtastic.core.resources.router_role_confirmation_text
import org.meshtastic.core.resources.schema_device_button_gpio
import org.meshtastic.core.resources.schema_device_button_gpio_description
import org.meshtastic.core.resources.schema_device_buzzer_gpio
import org.meshtastic.core.resources.schema_device_buzzer_gpio_description
import org.meshtastic.core.resources.schema_device_disable_triple_click
import org.meshtastic.core.resources.schema_device_double_tap_as_button_press
import org.meshtastic.core.resources.schema_device_double_tap_as_button_press_description
import org.meshtastic.core.resources.schema_device_led_heartbeat_disabled
import org.meshtastic.core.resources.schema_device_node_info_broadcast_secs
import org.meshtastic.core.resources.schema_device_node_info_broadcast_secs_description
import org.meshtastic.core.resources.schema_device_rebroadcast_mode
import org.meshtastic.core.resources.schema_device_role
import org.meshtastic.core.resources.schema_device_tzdef
import org.meshtastic.core.resources.triple_click_adhoc_ping
import org.meshtastic.core.ui.component.DropDownPreference
import org.meshtastic.core.ui.component.EditTextPreference
import org.meshtastic.core.ui.component.InsetDivider
import org.meshtastic.core.ui.component.SwitchPreference
import org.meshtastic.core.ui.component.TitledCard
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.PhoneAndroid
import org.meshtastic.core.ui.icon.role
import org.meshtastic.core.ui.theme.link
import org.meshtastic.core.ui.util.annotatedStringFromHtml
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.radio.RadioConfigViewModel
import org.meshtastic.feature.settings.search.SettingsSearchCatalog
import org.meshtastic.feature.settings.util.IntervalConfiguration
import org.meshtastic.proto.Config
import org.meshtastic.proto.node_info_broadcast_secs

@Composable expect fun rememberSystemTimeZonePosixString(): String

@Suppress("DEPRECATION", "LongMethod")
@Composable
fun DeviceConfigScreenCommon(viewModel: RadioConfigViewModel, onBack: () -> Unit) {
    val state by viewModel.radioConfigState.collectAsStateWithLifecycle()
    val deviceConfig = state.radioConfig.device ?: Config.DeviceConfig.Builder().build()
    val formState = rememberConfigState(initialValue = deviceConfig)
    var selectedRole by rememberSaveable(formState.value.role) { mutableStateOf(formState.value.role) }
    val infrastructureRoles =
        listOf(Config.DeviceConfig.Role.ROUTER, Config.DeviceConfig.Role.ROUTER_LATE, Config.DeviceConfig.Role.REPEATER)
    if (selectedRole != formState.value.role) {
        if (selectedRole in infrastructureRoles) {
            RouterRoleConfirmationDialog(
                onDismiss = { selectedRole = formState.value.role },
                onConfirm = {
                    formState.value = formState.value.newBuilder().also { wb -> wb.role = selectedRole }.build()
                },
            )
        } else {
            formState.value = formState.value.newBuilder().also { wb -> wb.role = selectedRole }.build()
        }
    }
    val focusManager = LocalFocusManager.current
    RadioConfigScreenList(
        title = stringResource(Res.string.device),
        onBack = onBack,
        configState = formState,
        enabled = state.connected,
        responseState = state.responseState,
        showConnectPrompt = state.connectPromptVisible,
        onDismissPacketResponse = viewModel::clearPacketResponse,
        onSave = {
            val config = Config.Builder().also { wb -> wb.device = it }.build()
            viewModel.setConfig(config)
        },
    ) {
        val cards =
            ArrayDeque(
                partitionFieldKeys(
                    SettingsSearchCatalog.fieldKeys(ConfigRoute.DEVICE.route),
                    "schema_device_",
                    listOf("double_tap_as_button_press", "led_heartbeat_disabled", "disable_triple_click"),
                    listOf("tzdef"),
                    listOf("button_gpio", "buzzer_gpio"),
                ),
            )
        fieldItem(cards.removeFirst()) {
            TitledCard(title = stringResource(Res.string.options)) {
                val currentRole = formState.value.role
                DropDownPreference(
                    title = stringResource(Res.string.schema_device_role),
                    modifier = Modifier.settingsField(Res.string.schema_device_role),
                    enabled = state.connected,
                    selectedItem = currentRole,
                    onItemSelected = { selectedRole = it },
                    summary = currentRole.schemaDescriptionRes()?.let { stringResource(it) },
                    itemIcon = { MeshtasticIcons.role(it) },
                )

                HorizontalDivider()

                val currentRebroadcastMode = formState.value.rebroadcast_mode
                DropDownPreference(
                    title = stringResource(Res.string.schema_device_rebroadcast_mode),
                    modifier = Modifier.settingsField(Res.string.schema_device_rebroadcast_mode),
                    enabled = state.connected,
                    selectedItem = currentRebroadcastMode,
                    onItemSelected = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.rebroadcast_mode = it }.build()
                    },
                    summary = currentRebroadcastMode.schemaDescriptionRes()?.let { stringResource(it) },
                )

                HorizontalDivider()

                IntervalPreference(
                    title = stringResource(Res.string.schema_device_node_info_broadcast_secs),
                    modifier = Modifier.settingsField(Res.string.schema_device_node_info_broadcast_secs),
                    summary = stringResource(Res.string.schema_device_node_info_broadcast_secs_description),
                    selectedValue = formState.value.node_info_broadcast_secs,
                    configuration = IntervalConfiguration.NODE_INFO_BROADCAST,
                    metadata = Config.DeviceConfig.node_info_broadcast_secs,
                    enabled = state.connected,
                    onValueSelect = {
                        formState.value =
                            formState.value.newBuilder().also { wb -> wb.node_info_broadcast_secs = it }.build()
                    },
                )
            }
        }

        fieldItem(cards.removeFirst()) {
            TitledCard(title = stringResource(Res.string.hardware)) {
                SwitchPreference(
                    title = stringResource(Res.string.schema_device_double_tap_as_button_press),
                    modifier = Modifier.settingsField(Res.string.schema_device_double_tap_as_button_press),
                    summary = stringResource(Res.string.schema_device_double_tap_as_button_press_description),
                    checked = formState.value.double_tap_as_button_press,
                    enabled = state.connected,
                    onCheckedChange = {
                        formState.value =
                            formState.value.newBuilder().also { wb -> wb.double_tap_as_button_press = it }.build()
                    },
                    containerColor = CardDefaults.cardColors().containerColor,
                )

                InsetDivider()

                SwitchPreference(
                    title = stringResource(Res.string.triple_click_adhoc_ping),
                    modifier = Modifier.settingsField(Res.string.schema_device_disable_triple_click),
                    summary = stringResource(Res.string.config_device_tripleClickAsAdHocPing_summary),
                    checked = !formState.value.disable_triple_click,
                    enabled = state.connected,
                    onCheckedChange = {
                        formState.value =
                            formState.value.newBuilder().also { wb -> wb.disable_triple_click = !it }.build()
                    },
                    containerColor = CardDefaults.cardColors().containerColor,
                )

                InsetDivider()

                LedHeartbeatPreference(
                    enabled = state.connected,
                    heartbeatDisabled = formState.value.led_heartbeat_disabled,
                    onCheckedChange = {
                        formState.value =
                            formState.value.newBuilder().also { wb -> wb.led_heartbeat_disabled = it }.build()
                    },
                )
            }
        }
        fieldItem(cards.removeFirst()) {
            TitledCard(title = stringResource(Res.string.schema_device_tzdef)) {
                val appTzPosixString = rememberSystemTimeZonePosixString()

                EditTextPreference(
                    title = "",
                    modifier = Modifier.settingsField(Res.string.schema_device_tzdef),
                    value = formState.value.tzdef,
                    summary = stringResource(Res.string.config_device_tzdef_summary),
                    maxSize = 64, // tzdef max_size:65
                    enabled = state.connected,
                    isError = false,
                    keyboardOptions =
                    KeyboardOptions.Default.copy(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.tzdef = it }.build()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                formState.value = formState.value.newBuilder().also { wb -> wb.tzdef = "" }.build()
                            },
                        ) {
                            Icon(
                                imageVector = MeshtasticIcons.Close,
                                contentDescription = stringResource(Res.string.clear_time_zone),
                            )
                        }
                    },
                )

                HorizontalDivider()

                TextButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = state.connected,
                    shape = RectangleShape,
                    onClick = {
                        formState.value =
                            formState.value.newBuilder().also { wb -> wb.tzdef = appTzPosixString }.build()
                    },
                ) {
                    Icon(imageVector = MeshtasticIcons.PhoneAndroid, contentDescription = null)

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(text = stringResource(Res.string.config_device_use_phone_tz))
                }
            }
        }

        fieldItem(cards.removeFirst()) {
            TitledCard(title = stringResource(Res.string.gpio)) {
                EditTextPreference(
                    title = stringResource(Res.string.schema_device_button_gpio),
                    modifier = Modifier.settingsField(Res.string.schema_device_button_gpio),
                    summary = stringResource(Res.string.schema_device_button_gpio_description),
                    value = formState.value.button_gpio,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.button_gpio = it }.build()
                    },
                )

                HorizontalDivider()

                EditTextPreference(
                    title = stringResource(Res.string.schema_device_buzzer_gpio),
                    modifier = Modifier.settingsField(Res.string.schema_device_buzzer_gpio),
                    summary = stringResource(Res.string.schema_device_buzzer_gpio_description),
                    value = formState.value.buzzer_gpio,
                    enabled = state.connected,
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    onValueChanged = {
                        formState.value = formState.value.newBuilder().also { wb -> wb.buzzer_gpio = it }.build()
                    },
                )
            }
        }

        if ((state.deviceUIConfig != null || state.fileManifest.isNotEmpty()) && IS_DEBUG) {
            item {
                TitledCard(title = stringResource(Res.string.device_storage_ui_title)) {
                    state.deviceUIConfig?.let { uiConfig ->
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text =
                            stringResource(
                                Res.string.device_theme_language,
                                uiConfig.theme.toString(),
                                uiConfig.language.toString(),
                            ),
                        )
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                    if (state.fileManifest.isNotEmpty()) {
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = stringResource(Res.string.files_available, state.fileManifest.size),
                        )
                        state.fileManifest.forEach { file ->
                            Text(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                text = stringResource(Res.string.file_entry, file.file_name, file.size_bytes),
                            )
                        }
                    } else {
                        Text(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            text = stringResource(Res.string.no_files_manifested),
                        )
                    }
                }
            }
        }
    }
}

internal const val LED_HEARTBEAT_SWITCH_TEST_TAG = "led_heartbeat_switch"

@Composable
internal fun LedHeartbeatPreference(enabled: Boolean, heartbeatDisabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchPreference(
        title = stringResource(Res.string.schema_device_led_heartbeat_disabled),
        modifier =
        Modifier.settingsField(Res.string.schema_device_led_heartbeat_disabled)
            .testTag(LED_HEARTBEAT_SWITCH_TEST_TAG),
        summary = stringResource(Res.string.config_device_ledHeartbeatEnabled_summary),
        checked = heartbeatDisabled,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        containerColor = CardDefaults.cardColors().containerColor,
    )
}

@Composable
fun RouterRoleConfirmationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val dialogTitle = stringResource(Res.string.are_you_sure)
    val annotatedDialogText =
        annotatedStringFromHtml(
            html = stringResource(Res.string.router_role_confirmation_text),
            linkStyles = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.link)),
        )

    var confirmed by rememberSaveable { mutableStateOf(false) }

    AlertDialog(
        title = { Text(text = dialogTitle) },
        text = {
            Column {
                Text(text = annotatedDialogText)
                Row(
                    modifier =
                    Modifier.fillMaxWidth()
                        .toggleable(
                            value = confirmed,
                            role = Role.Checkbox,
                            onValueChange = { confirmed = it },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = confirmed,
                        onCheckedChange = null,
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                    Text(stringResource(Res.string.i_know_what_i_m_doing))
                }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmed) { Text(stringResource(Res.string.accept)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
