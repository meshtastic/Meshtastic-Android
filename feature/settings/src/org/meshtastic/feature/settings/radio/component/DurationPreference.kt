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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.apply
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.duration_custom_option
import org.meshtastic.core.resources.duration_days_short
import org.meshtastic.core.resources.duration_error_invalid_number
import org.meshtastic.core.resources.duration_hint_max
import org.meshtastic.core.resources.duration_hint_min
import org.meshtastic.core.resources.duration_hint_min_or_unset
import org.meshtastic.core.resources.duration_hint_range
import org.meshtastic.core.resources.duration_hint_range_or_unset
import org.meshtastic.core.resources.duration_hours_short
import org.meshtastic.core.resources.duration_minutes_short
import org.meshtastic.core.resources.duration_seconds_short
import org.meshtastic.core.resources.duration_value_label_milliseconds
import org.meshtastic.core.resources.duration_value_label_seconds
import org.meshtastic.core.resources.plurals_milliseconds
import org.meshtastic.core.resources.plurals_seconds
import org.meshtastic.core.ui.component.DropDownItem
import org.meshtastic.core.ui.component.DropDownPreference
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.core.ui.icon.Edit
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.feature.settings.util.DurationBounds
import org.meshtastic.feature.settings.util.DurationParseResult
import org.meshtastic.feature.settings.util.DurationUnit
import org.meshtastic.feature.settings.util.IntervalConfiguration
import org.meshtastic.feature.settings.util.decomposeDuration
import org.meshtastic.feature.settings.util.parseDurationInput
import org.meshtastic.feature.settings.util.resolveDurationBounds
import org.meshtastic.feature.settings.util.toDisplayString
import org.meshtastic.proto.FieldMetadata

/** Whether duration pickers in settings screens should offer a Custom option for free numeric entry. */
@Suppress("CompositionLocalAllowlist")
val LocalAllowCustomDurations = compositionLocalOf { false }

internal const val CUSTOM_DURATION_OPTION_TEST_TAG = "duration_custom_option"
internal const val CUSTOM_DURATION_INPUT_TEST_TAG = "duration_custom_input"

/** A preset option displayed in a [DurationPreference] dropdown. */
data class DurationPreset(val value: Int, val label: String)

private sealed interface DurationMenuOption {
    data class Value(val rawValue: Int) : DurationMenuOption

    data object Custom : DurationMenuOption
}

/** Convenience wrapper over [DurationPreference] backed by an [IntervalConfiguration] in seconds. */
@Composable
@Suppress("LongParameterList")
fun IntervalPreference(
    title: String,
    selectedValue: Int,
    configuration: IntervalConfiguration,
    metadata: FieldMetadata?,
    enabled: Boolean,
    onValueSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    maxValue: Int? = null,
    allowCustom: Boolean = LocalAllowCustomDurations.current,
    nonPresetItemEnabled: Boolean = allowCustom,
) {
    val allowed = remember(configuration) { configuration.allowedIntervals }
    val presets = allowed.map { DurationPreset(value = it.value.toInt(), label = it.toDisplayString()) }
    DurationPreference(
        title = title,
        selectedValue = selectedValue,
        presets = presets,
        enabled = enabled,
        onValueSelect = onValueSelect,
        modifier = modifier,
        summary = summary,
        unit = DurationUnit.SECONDS,
        metadata = metadata,
        allowsZero = allowed.any { it.value == 0L },
        maxValue = maxValue,
        allowCustom = allowCustom,
        nonPresetItemEnabled = nonPresetItemEnabled,
    )
}

/**
 * A duration dropdown selector that preserves non-preset stored values and optionally offers a `Custom…` dialog for
 * free numeric entry bounded by [metadata] (and optional [maxValue] cap).
 */
@Composable
@Suppress("LongParameterList", "LongMethod")
fun DurationPreference(
    title: String,
    selectedValue: Int,
    presets: List<DurationPreset>,
    enabled: Boolean,
    onValueSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    unit: DurationUnit = DurationUnit.SECONDS,
    metadata: FieldMetadata? = null,
    allowsZero: Boolean = presets.any { it.value == 0 },
    maxValue: Int? = null,
    allowCustom: Boolean = LocalAllowCustomDurations.current,
    nonPresetItemEnabled: Boolean = allowCustom,
) {
    val bounds =
        remember(metadata, allowsZero, maxValue) {
            resolveDurationBounds(metadata, allowsZero, maxOverride = maxValue)
        }
    val hasMatchingPreset = remember(presets, selectedValue) { presets.any { it.value == selectedValue } }
    val customOptionLabel = stringResource(Res.string.duration_custom_option)
    val customIcon = if (allowCustom) MeshtasticIcons.Edit else null
    val fallbackLabel = if (!hasMatchingPreset) formatRawDuration(selectedValue, unit) else null

    val menuItems =
        buildList<DropDownItem<DurationMenuOption>> {
            presets.forEach { preset ->
                add(DropDownItem(value = DurationMenuOption.Value(preset.value), label = preset.label))
            }
            if (fallbackLabel != null) {
                add(
                    DropDownItem(
                        value = DurationMenuOption.Value(selectedValue),
                        label = fallbackLabel,
                        enabled = nonPresetItemEnabled,
                    ),
                )
            }
            if (allowCustom) {
                add(
                    DropDownItem(
                        value = DurationMenuOption.Custom,
                        label = customOptionLabel,
                        icon = customIcon,
                        testTag = CUSTOM_DURATION_OPTION_TEST_TAG,
                    ),
                )
            }
        }

    var showCustomDialog by rememberSaveable { mutableStateOf(false) }
    var draftInput by rememberSaveable { mutableStateOf("") }

    DropDownPreference<DurationMenuOption>(
        title = title,
        enabled = enabled,
        items = menuItems,
        selectedItem = DurationMenuOption.Value(selectedValue),
        onItemSelected = { option: DurationMenuOption ->
            when (option) {
                is DurationMenuOption.Value -> onValueSelect(option.rawValue)

                DurationMenuOption.Custom -> {
                    draftInput = selectedValue.toString()
                    showCustomDialog = true
                }
            }
        },
        modifier = modifier,
        summary = summary,
    )

    if (showCustomDialog) {
        CustomDurationDialog(
            title = title,
            draftInput = draftInput,
            unit = unit,
            bounds = bounds,
            enabled = enabled,
            onDraftChange = { draftInput = it },
            onApply = { value ->
                showCustomDialog = false
                if (enabled) onValueSelect(value)
            },
            onDismiss = { showCustomDialog = false },
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun CustomDurationDialog(
    title: String,
    draftInput: String,
    unit: DurationUnit,
    bounds: DurationBounds,
    enabled: Boolean,
    onDraftChange: (String) -> Unit,
    onApply: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val parseResult = remember(draftInput, bounds) { parseDurationInput(draftInput, bounds) }
    val unitLabel =
        stringResource(
            if (unit == DurationUnit.MILLISECONDS) {
                Res.string.duration_value_label_milliseconds
            } else {
                Res.string.duration_value_label_seconds
            },
        )
    val supportingMessage = formatSupportingMessage(parseResult, bounds, unit)

    MeshtasticAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = draftInput,
                    onValueChange = onDraftChange,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth().testTag(CUSTOM_DURATION_INPUT_TEST_TAG),
                    singleLine = true,
                    label = { Text(text = unitLabel) },
                    isError = parseResult !is DurationParseResult.Valid,
                    supportingText = supportingMessage?.let { msg -> { Text(text = msg) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions =
                    KeyboardActions(
                        onDone = {
                            if (enabled && parseResult is DurationParseResult.Valid) {
                                onApply(parseResult.value)
                            }
                        },
                    ),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = enabled && parseResult is DurationParseResult.Valid,
                onClick = {
                    if (enabled && parseResult is DurationParseResult.Valid) {
                        onApply(parseResult.value)
                    }
                },
            ) {
                Text(text = stringResource(Res.string.apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun formatDurationPreview(seconds: Int): String? {
    val parts = decomposeDuration(seconds) ?: return null
    return buildList {
        if (parts.days > 0) add(stringResource(Res.string.duration_days_short, parts.days))
        if (parts.hours > 0) add(stringResource(Res.string.duration_hours_short, parts.hours))
        if (parts.minutes > 0) add(stringResource(Res.string.duration_minutes_short, parts.minutes))
        if (parts.seconds > 0) add(stringResource(Res.string.duration_seconds_short, parts.seconds))
    }
        .joinToString(" ")
}

@Composable
private fun formatSupportingMessage(
    parseResult: DurationParseResult,
    bounds: DurationBounds,
    unit: DurationUnit,
): String? {
    val boundsText = formatBoundsHint(bounds, unit)
    val invalidNumberText = stringResource(Res.string.duration_error_invalid_number, Int.MAX_VALUE)
    return when (parseResult) {
        is DurationParseResult.Valid -> {
            val preview = if (unit == DurationUnit.SECONDS) formatDurationPreview(parseResult.value) else null
            when {
                preview != null && boundsText != null -> "$preview · $boundsText"
                preview != null -> preview
                else -> boundsText
            }
        }

        DurationParseResult.InvalidFormat,
        is DurationParseResult.OutOfRange,
        -> boundsText ?: invalidNumberText
    }
}

@Composable
private fun formatRawDuration(value: Int, unit: DurationUnit): String = when (unit) {
    DurationUnit.SECONDS -> pluralStringResource(Res.plurals.plurals_seconds, value, value)
    DurationUnit.MILLISECONDS -> pluralStringResource(Res.plurals.plurals_milliseconds, value, value)
}

@Composable
private fun formatBoundsHint(bounds: DurationBounds, unit: DurationUnit): String? {
    if (!bounds.hasSchemaMin && !bounds.hasSchemaMax) return null
    val allowsZeroWithMin = bounds.allowsZero && bounds.min > 0
    return when {
        bounds.hasSchemaMin && bounds.hasSchemaMax -> {
            val minStr = formatRawDuration(bounds.min, unit)
            val maxStr = formatRawDuration(bounds.max, unit)
            if (allowsZeroWithMin) {
                stringResource(Res.string.duration_hint_range_or_unset, minStr, maxStr)
            } else {
                stringResource(Res.string.duration_hint_range, minStr, maxStr)
            }
        }

        bounds.hasSchemaMin -> {
            val minStr = formatRawDuration(bounds.min, unit)
            if (allowsZeroWithMin) {
                stringResource(Res.string.duration_hint_min_or_unset, minStr)
            } else {
                stringResource(Res.string.duration_hint_min, minStr)
            }
        }

        else -> stringResource(Res.string.duration_hint_max, formatRawDuration(bounds.max, unit))
    }
}
