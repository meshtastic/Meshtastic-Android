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
package org.meshtastic.feature.settings.files

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.serialization.descriptors.PrimitiveKind
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.model.profileEnumValues
import org.meshtastic.core.model.schemaLabelRes
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.add
import org.meshtastic.core.resources.allStringResources
import org.meshtastic.core.resources.apply
import org.meshtastic.core.resources.channels
import org.meshtastic.core.resources.config_files_bad_value
import org.meshtastic.core.resources.config_files_canned
import org.meshtastic.core.resources.config_files_empty
import org.meshtastic.core.resources.config_files_hidden
import org.meshtastic.core.resources.config_files_key_size
import org.meshtastic.core.resources.config_files_limit
import org.meshtastic.core.resources.config_files_number
import org.meshtastic.core.resources.config_files_pin
import org.meshtastic.core.resources.config_files_psk
import org.meshtastic.core.resources.config_files_range
import org.meshtastic.core.resources.config_files_remove
import org.meshtastic.core.resources.config_files_set
import org.meshtastic.core.resources.disabled
import org.meshtastic.core.resources.enabled
import org.meshtastic.core.resources.fixed_position
import org.meshtastic.core.resources.licensed_amateur_radio
import org.meshtastic.core.resources.long_name
import org.meshtastic.core.resources.lora
import org.meshtastic.core.resources.module_settings
import org.meshtastic.core.resources.radio_configuration
import org.meshtastic.core.resources.remove
import org.meshtastic.core.resources.ringtone
import org.meshtastic.core.resources.short_name
import org.meshtastic.core.resources.unmessageable
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.component.RegularPreference
import org.meshtastic.core.ui.icon.ChevronRight
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.Edit
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.settings.navigation.ConfigRoute
import org.meshtastic.feature.settings.navigation.ModuleRoute

@Composable
internal fun ProfileRow(
    field: ProfileField,
    parentType: String,
    enabled: Boolean,
    onNavigate: () -> Unit,
    onEdit: (ProfileField, String?) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var edit by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    val title = field.label(parentType)
    val removeText = stringResource(Res.string.config_files_remove, title)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        RegularPreference(
            title = title,
            subtitle = "",
            summary = field.summary(),
            enabled = enabled,
            modifier = Modifier.weight(1f),
            trailingIcon = if (field.isGroup) MeshtasticIcons.ChevronRight else MeshtasticIcons.Edit,
            onClick = { if (field.isGroup) onNavigate() else edit = true },
        )
        if (field.value != null) {
            IconButton(onClick = { remove = true }, enabled = enabled) {
                Icon(MeshtasticIcons.Delete, contentDescription = removeText)
            }
        }
    }
    if (edit) {
        FieldDialog(
            field = field,
            title = title,
            onDismiss = { edit = false },
            onRejected = { rejected = true },
            onApply = { input -> onEdit(field, input) },
        )
    }
    if (remove) {
        MeshtasticDialog(
            title = removeText,
            confirmTextRes = Res.string.remove,
            onConfirm = {
                remove = false
                rejected = !onEdit(field, null)
            },
            onDismiss = { remove = false },
        )
    }
    if (rejected) {
        MeshtasticDialog(
            title = title,
            messageRes = Res.string.config_files_bad_value,
            onDismiss = { rejected = false },
        )
    }
}

@Composable
private fun FieldDialog(
    field: ProfileField,
    title: String,
    onDismiss: () -> Unit,
    onRejected: () -> Unit,
    onApply: (String) -> Boolean,
) {
    val choices = field.choices()
    if (choices.isNotEmpty()) {
        MeshtasticDialog(
            title = title,
            choices = choices.mapValues { (_, value) -> { if (!onApply(value)) onRejected() } },
            onDismiss = onDismiss,
        )
    } else {
        // Keep secrets out of saved instance state, including during activity recreation.
        val input = remember { TextFieldState(field.text) }
        var invalid by remember(input.text) { mutableStateOf(false) }
        val hint = field.hint()
        val supporting: @Composable () -> Unit = {
            if (invalid) {
                Text(stringResource(Res.string.config_files_bad_value))
            } else if (hint != null) {
                Text(hint)
            }
        }
        MeshtasticDialog(
            title = title,
            text = {
                if (field.privateValue) {
                    OutlinedSecureTextField(
                        state = input,
                        modifier = Modifier.fillMaxWidth(),
                        textObfuscationMode = TextObfuscationMode.Hidden,
                        isError = invalid,
                        supportingText = supporting,
                    )
                } else {
                    OutlinedTextField(
                        state = input,
                        modifier = Modifier.fillMaxWidth(),
                        isError = invalid,
                        supportingText = supporting,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    )
                }
            },
            confirmTextRes = Res.string.apply,
            onConfirm = {
                invalid = !onApply(input.text.toString())
                if (!invalid) onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ProfileField.choices(): Map<String, String> {
    if (type.kind == PrimitiveKind.BOOLEAN) {
        return mapOf(stringResource(Res.string.enabled) to "true", stringResource(Res.string.disabled) to "false")
    }
    val choices = mutableMapOf<String, String>()
    for (option in profileEnumValues(type.serialName)) {
        val label = option.schemaLabelRes()?.let { stringResource(it) }
        choices[if (label == null) option.name else "$label (${option.name})"] = option.name
    }
    return choices
}

@Composable
private fun ProfileField.hint(): String? {
    val limits = range
    val bytes = maxBytes
    return when {
        limits != null -> stringResource(Res.string.config_files_range, limits.first, limits.last)
        bytes != null -> stringResource(Res.string.config_files_limit, bytes)
        name == "fixedPin" -> stringResource(Res.string.config_files_pin)
        name == "psk" -> stringResource(Res.string.config_files_psk)
        type.serialName == "meshtastic.bytes" -> stringResource(Res.string.config_files_key_size)
        else -> null
    }
}

@Composable
private fun ProfileField.summary(): String? = when {
    value == null && name.toIntOrNull() != null -> null

    value == null -> stringResource(Res.string.config_files_empty)

    isGroup -> stringResource(Res.string.config_files_set)

    privateValue -> stringResource(Res.string.config_files_hidden)

    type.kind == PrimitiveKind.BOOLEAN ->
        stringResource(if (text == "true") Res.string.enabled else Res.string.disabled)

    else -> text
}

@Composable
internal fun ProfileField.label(parentType: String = ""): String {
    val index = name.toIntOrNull()
    if (index != null) {
        return if (value == null) {
            stringResource(Res.string.add)
        } else {
            stringResource(Res.string.config_files_number, index + 1)
        }
    }
    val resource =
        when (name) {
            "config" -> Res.string.radio_configuration

            "moduleConfig" -> Res.string.module_settings

            "longName" -> Res.string.long_name

            "shortName" -> Res.string.short_name

            "isLicensed" -> Res.string.licensed_amateur_radio

            "isUnmessagable" -> Res.string.unmessageable

            "channelUrl",
            "settings",
            -> Res.string.channels

            "fixedPosition" -> Res.string.fixed_position

            "ringtone" -> Res.string.ringtone

            "cannedMessages" -> Res.string.config_files_canned

            "loraConfig" -> Res.string.lora

            else -> schemaLabel(parentType)
        }
    return resource?.let { stringResource(it) }
        ?: name.replace(wordBoundary, "$1 $2").replaceFirstChar { it.uppercase() }
}

private val wordBoundary = Regex("([a-z0-9])([A-Z])")

private fun ProfileField.schemaLabel(parentType: String): StringResource? {
    val key = name.replace(wordBoundary, "$1_$2")
    val section = parentType.substringAfterLast('.').removeSuffix("Config").lowercase()
    return when (path.first()) {
        "config" -> ConfigRoute.entries.firstOrNull { it.name.equals(key, ignoreCase = true) }?.title
        "moduleConfig" -> ModuleRoute.entries.firstOrNull { it.name.equals(key, ignoreCase = true) }?.title
        else -> null
    } ?: Res.allStringResources["schema_${section}_${key.lowercase()}"]
}
