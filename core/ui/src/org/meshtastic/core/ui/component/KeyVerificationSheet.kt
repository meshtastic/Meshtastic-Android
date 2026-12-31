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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.done
import org.meshtastic.core.resources.key_verification_codes_differ
import org.meshtastic.core.resources.key_verification_codes_match
import org.meshtastic.core.resources.key_verification_compare_details
import org.meshtastic.core.resources.key_verification_compare_title
import org.meshtastic.core.resources.key_verification_continue
import org.meshtastic.core.resources.key_verification_enter_details
import org.meshtastic.core.resources.key_verification_enter_title
import org.meshtastic.core.resources.key_verification_number_hint
import org.meshtastic.core.resources.key_verification_number_label
import org.meshtastic.core.resources.key_verification_number_wrong
import org.meshtastic.core.resources.key_verification_other_node
import org.meshtastic.core.resources.key_verification_peer_claimed
import org.meshtastic.core.resources.key_verification_peer_id
import org.meshtastic.core.resources.key_verification_peer_unknown
import org.meshtastic.core.resources.key_verification_saving
import org.meshtastic.core.resources.key_verification_show_details
import org.meshtastic.core.resources.key_verification_show_title
import org.meshtastic.core.resources.key_verification_waiting
import org.meshtastic.core.resources.key_verification_waiting_details
import org.meshtastic.core.resources.retry
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import org.meshtastic.core.ui.viewmodel.KeyVerificationUiState
import org.meshtastic.core.ui.viewmodel.KeyVerificationViewModel
import org.meshtastic.sdk.KeyVerificationOutcome
import org.meshtastic.sdk.KeyVerificationPeer
import org.meshtastic.sdk.KeyVerificationState
import org.meshtastic.sdk.KeyVerifier
import org.meshtastic.sdk.NumberCheck

const val KEY_VERIFICATION_NUMBER_TAG = "key_verification_number"
const val KEY_VERIFICATION_NUMBER_FIELD_TAG = "key_verification_number_field"
const val KEY_VERIFICATION_CODE_TAG = "key_verification_code"
const val KEY_VERIFICATION_CONFIRM_TAG = "key_verification_confirm"
const val KEY_VERIFICATION_REJECT_TAG = "key_verification_reject"
const val KEY_VERIFICATION_CLOSE_TAG = "key_verification_close"

/**
 * Shows the key verification sheet over any screen, for the side that starts one and the side that is asked.
 * [suppressed] holds it back while the firmware update is open.
 */
@Composable
fun KeyVerificationHost(suppressed: Boolean, viewModel: KeyVerificationViewModel = metroViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.step is KeyVerificationState.Idle || suppressed) return
    KeyVerificationSheet(onClose = viewModel::close) {
        KeyVerificationContent(
            state = state,
            onSubmitNumber = viewModel::submitNumber,
            onConfirm = viewModel::confirm,
            onRetry = viewModel::retry,
            onClose = viewModel::close,
        )
    }
}

/** Closing cancels the verification on both radios, so a stray swipe or a tap outside does not close it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyVerificationSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        sheetGesturesEnabled = false,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnClickOutside = false),
    ) {
        content()
    }
}

@Composable
fun KeyVerificationContent(
    state: KeyVerificationUiState,
    onSubmitNumber: (KeyVerificationState.EnterNumber, Int) -> Unit,
    onConfirm: (KeyVerificationState.Compare, Boolean) -> Unit,
    onRetry: (KeyVerificationPeer) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val name = state.peerName ?: state.peerId ?: stringResource(Res.string.key_verification_other_node)
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (val step = state.step) {
            is KeyVerificationState.Idle -> Unit

            is KeyVerificationState.WaitingForPeer -> {
                StepHeader(stringResource(Res.string.key_verification_waiting, name), state)
                Text(stringResource(Res.string.key_verification_waiting_details, name))
                Progress()
                CancelButton(onClose)
            }

            is KeyVerificationState.ShowNumber -> {
                StepHeader(stringResource(Res.string.key_verification_show_title, name), state)
                Text(stringResource(Res.string.key_verification_show_details, name))
                BigText(
                    step.formattedNumber,
                    spoken = step.formattedNumber.spelledDigits(),
                    KEY_VERIFICATION_NUMBER_TAG,
                )
                CancelButton(onClose)
            }

            is KeyVerificationState.EnterNumber -> EnterNumberStep(step, state, name, onSubmitNumber, onClose)

            is KeyVerificationState.Compare -> CompareStep(step, state, name, onConfirm, onClose)

            is KeyVerificationState.Saving -> {
                StepHeader(stringResource(Res.string.key_verification_saving), state)
                Progress()
            }

            is KeyVerificationState.Finished -> FinishedStep(step, state, name, onRetry, onClose)
        }
    }
}

@Composable
private fun StepHeader(title: String, state: KeyVerificationUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier =
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        val identity =
            when {
                state.peerId != null -> stringResource(Res.string.key_verification_peer_id, state.peerId)
                state.step is KeyVerificationState.Finished -> null
                state.peerName != null -> stringResource(Res.string.key_verification_peer_claimed)
                else -> stringResource(Res.string.key_verification_peer_unknown)
            }
        identity?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ColumnScope.EnterNumberStep(
    step: KeyVerificationState.EnterNumber,
    state: KeyVerificationUiState,
    name: String,
    onSubmitNumber: (KeyVerificationState.EnterNumber, Int) -> Unit,
    onClose: () -> Unit,
) {
    val field = rememberSaveable(step.nonce, saver = TextFieldState.Saver) { TextFieldState() }
    val digits = field.text.toString()
    var sent by rememberSaveable(step.nonce) { mutableStateOf("") }
    val checking = step.check == NumberCheck.Checking
    val wrong = step.check == NumberCheck.Wrong && digits == sent
    val ready = digits.length == NUMBER_DIGITS && digits.toInt() in KeyVerifier.SECURITY_NUMBERS && !checking
    val submit = {
        if (ready) {
            sent = digits
            onSubmitNumber(step, digits.toInt())
        }
    }

    StepHeader(stringResource(Res.string.key_verification_enter_title, name), state)
    Text(stringResource(Res.string.key_verification_enter_details, name))
    OutlinedTextField(
        state = field,
        modifier = Modifier.fillMaxWidth().testTag(KEY_VERIFICATION_NUMBER_FIELD_TAG),
        // Read-only, not disabled: disabling drops the focus and the keyboard with it.
        readOnly = checking,
        label = { Text(stringResource(Res.string.key_verification_number_label)) },
        supportingText = {
            val hint = if (wrong) Res.string.key_verification_number_wrong else Res.string.key_verification_number_hint
            Text(stringResource(hint), Modifier.semantics { if (wrong) liveRegion = LiveRegionMode.Polite })
        },
        isError = wrong,
        textStyle =
        MaterialTheme.typography.headlineMedium.copy(
            fontFamily = LocalMonospaceFontFamily.current,
            textDirection = TextDirection.Ltr,
        ),
        inputTransformation = SecurityNumberInput,
        outputTransformation = GroupedDigits,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        onKeyboardAction = { submit() },
        lineLimits = TextFieldLineLimits.SingleLine,
    )
    PrimaryButton(Res.string.key_verification_continue, enabled = ready, onClick = submit)
    CancelButton(onClose)
}

@Composable
private fun ColumnScope.CompareStep(
    step: KeyVerificationState.Compare,
    state: KeyVerificationUiState,
    name: String,
    onConfirm: (KeyVerificationState.Compare, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    StepHeader(stringResource(Res.string.key_verification_compare_title), state)
    Text(stringResource(Res.string.key_verification_compare_details, name))
    BigText(step.code, spoken = spokenCode(step.code), KEY_VERIFICATION_CODE_TAG)
    PrimaryButton(Res.string.key_verification_codes_match) { onConfirm(step, true) }
    OutlinedButton(
        onClick = { onConfirm(step, false) },
        modifier = Modifier.fillMaxWidth().testTag(KEY_VERIFICATION_REJECT_TAG),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(Res.string.key_verification_codes_differ))
    }
    CancelButton(onClose)
}

@Composable
private fun ColumnScope.FinishedStep(
    step: KeyVerificationState.Finished,
    state: KeyVerificationUiState,
    name: String,
    onRetry: (KeyVerificationPeer) -> Unit,
    onClose: () -> Unit,
) {
    val outcome = step.outcome
    val (title, details) = outcome.text()
    StepHeader(stringResource(title), state)
    Text(stringResource(details, name))
    PrimaryButton(Res.string.done, tag = KEY_VERIFICATION_CLOSE_TAG, onClick = onClose)
    val retryable =
        outcome != KeyVerificationOutcome.Verified &&
            outcome != KeyVerificationOutcome.LicensedRadio &&
            outcome != KeyVerificationOutcome.Disconnected
    if (retryable && step.peer.node != null) {
        TextButton(onClick = { onRetry(step.peer) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.retry))
        }
    }
}

@Composable
private fun BigText(text: String, spoken: String, tag: String) {
    Text(
        text = text,
        // In a right-to-left language the two groups would trade places.
        style =
        MaterialTheme.typography.displaySmall.copy(
            fontFamily = LocalMonospaceFontFamily.current,
            textDirection = TextDirection.Ltr,
        ),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { contentDescription = spoken },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Progress() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LoadingIndicator(Modifier.size(48.dp))
    }
}

@Composable
private fun PrimaryButton(
    label: StringResource,
    enabled: Boolean = true,
    tag: String = KEY_VERIFICATION_CONFIRM_TAG,
    onClick: () -> Unit,
) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Text(stringResource(label))
    }
}

@Composable
private fun CancelButton(onClose: () -> Unit) {
    TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag(KEY_VERIFICATION_CLOSE_TAG)) {
        Text(stringResource(Res.string.cancel))
    }
}
