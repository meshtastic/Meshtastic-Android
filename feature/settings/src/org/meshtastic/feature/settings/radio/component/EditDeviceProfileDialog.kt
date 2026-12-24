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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.channel_url
import org.meshtastic.core.resources.fixed_position
import org.meshtastic.core.resources.licensed_amateur_radio
import org.meshtastic.core.resources.long_name
import org.meshtastic.core.resources.module_settings
import org.meshtastic.core.resources.radio_configuration
import org.meshtastic.core.resources.save
import org.meshtastic.core.resources.short_name
import org.meshtastic.core.resources.unmessageable
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.component.SwitchPreference
import org.meshtastic.proto.DeviceProfile

private const val UNMESSAGABLE_TAG = 9
private const val LICENSED_TAG = 10

private enum class ProfileField(val tag: Int, val labelRes: StringResource) {
    LONG_NAME(1, Res.string.long_name),
    SHORT_NAME(2, Res.string.short_name),
    CHANNEL_URL(3, Res.string.channel_url),
    CONFIG(4, Res.string.radio_configuration),
    MODULE_CONFIG(5, Res.string.module_settings),
    FIXED_POSITION(6, Res.string.fixed_position),
    UNMESSAGABLE(UNMESSAGABLE_TAG, Res.string.unmessageable),
    LICENSED(LICENSED_TAG, Res.string.licensed_amateur_radio),
}

@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun EditDeviceProfileDialog(
    title: String,
    deviceProfile: DeviceProfile,
    onConfirm: (DeviceProfile) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = remember {
        mutableStateMapOf<ProfileField, Boolean>().apply {
            putAll(
                ProfileField.entries.associateWith { field ->
                    when (field) {
                        ProfileField.LONG_NAME -> deviceProfile.long_name != null
                        ProfileField.SHORT_NAME -> deviceProfile.short_name != null
                        ProfileField.CHANNEL_URL -> deviceProfile.channel_url != null
                        ProfileField.CONFIG -> deviceProfile.config != null
                        ProfileField.MODULE_CONFIG -> deviceProfile.module_config != null
                        ProfileField.FIXED_POSITION -> deviceProfile.fixed_position != null
                        ProfileField.UNMESSAGABLE -> deviceProfile.is_unmessagable != null
                        ProfileField.LICENSED -> deviceProfile.is_licensed != null
                    }
                },
            )
        }
    }

    MeshtasticDialog(
        title = title,
        onDismiss = onDismiss,
        dismissText = stringResource(Res.string.cancel),
        confirmText = stringResource(Res.string.save),
        onConfirm = {
            val result =
                DeviceProfile.Builder()
                    .also { wb ->
                        wb.long_name = if (state[ProfileField.LONG_NAME] == true) deviceProfile.long_name else null
                        wb.short_name = if (state[ProfileField.SHORT_NAME] == true) deviceProfile.short_name else null
                        wb.channel_url =
                            if (state[ProfileField.CHANNEL_URL] == true) deviceProfile.channel_url else null
                        wb.config = if (state[ProfileField.CONFIG] == true) deviceProfile.config else null
                        wb.module_config =
                            if (state[ProfileField.MODULE_CONFIG] == true) {
                                deviceProfile.module_config
                            } else {
                                null
                            }
                        wb.fixed_position =
                            if (state[ProfileField.FIXED_POSITION] == true) {
                                deviceProfile.fixed_position
                            } else {
                                null
                            }
                        wb.is_unmessagable =
                            if (state[ProfileField.UNMESSAGABLE] == true) deviceProfile.is_unmessagable else null
                        wb.is_licensed = if (state[ProfileField.LICENSED] == true) deviceProfile.is_licensed else null
                    }
                    .build()
            onConfirm(result)
        },
        modifier = modifier,
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                HorizontalDivider()
                ProfileField.entries.forEach { field ->
                    val isAvailable =
                        when (field) {
                            ProfileField.LONG_NAME -> deviceProfile.long_name != null
                            ProfileField.SHORT_NAME -> deviceProfile.short_name != null
                            ProfileField.CHANNEL_URL -> deviceProfile.channel_url != null
                            ProfileField.CONFIG -> deviceProfile.config != null
                            ProfileField.MODULE_CONFIG -> deviceProfile.module_config != null
                            ProfileField.FIXED_POSITION -> deviceProfile.fixed_position != null
                            ProfileField.UNMESSAGABLE -> deviceProfile.is_unmessagable != null
                            ProfileField.LICENSED -> deviceProfile.is_licensed != null
                        }
                    SwitchPreference(
                        title = stringResource(field.labelRes),
                        checked = state[field] == true,
                        enabled = isAvailable,
                        onCheckedChange = { state[field] = it },
                        padding = PaddingValues(0.dp),
                    )
                }
                HorizontalDivider()
            }
        },
    )
}
