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
@file:Suppress("TooManyFunctions")

package org.meshtastic.feature.firmware

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.mikepenz.markdown.m3.Markdown
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.advanced
import org.meshtastic.core.resources.back
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.dont_show_again_for_device
import org.meshtastic.core.resources.firmware_maintenance_ble_upgrade_reinstall_text
import org.meshtastic.core.resources.firmware_maintenance_bootloader_available
import org.meshtastic.core.resources.firmware_maintenance_bootloader_installed
import org.meshtastic.core.resources.firmware_maintenance_bootloader_last_fault
import org.meshtastic.core.resources.firmware_maintenance_bootloader_latest_hint
import org.meshtastic.core.resources.firmware_maintenance_bootloader_up_to_date
import org.meshtastic.core.resources.firmware_maintenance_bootloader_up_to_date_hint
import org.meshtastic.core.resources.firmware_maintenance_upgrade_bootloader_action
import org.meshtastic.core.resources.firmware_maintenance_upgrade_confirm_text
import org.meshtastic.core.resources.firmware_maintenance_upgrade_confirm_title
import org.meshtastic.core.resources.firmware_recovery_button
import org.meshtastic.core.resources.firmware_recovery_explanation
import org.meshtastic.core.resources.firmware_update_alpha
import org.meshtastic.core.resources.firmware_update_architecture
import org.meshtastic.core.resources.firmware_update_bootloader_installed
import org.meshtastic.core.resources.firmware_update_bootloader_latest
import org.meshtastic.core.resources.firmware_update_bootloader_older_than
import org.meshtastic.core.resources.firmware_update_checking
import org.meshtastic.core.resources.firmware_update_checklist_app_open
import org.meshtastic.core.resources.firmware_update_checklist_ble_nearby
import org.meshtastic.core.resources.firmware_update_checklist_power
import org.meshtastic.core.resources.firmware_update_checklist_title
import org.meshtastic.core.resources.firmware_update_checklist_usb
import org.meshtastic.core.resources.firmware_update_checklist_wifi_network
import org.meshtastic.core.resources.firmware_update_confirm_file_button
import org.meshtastic.core.resources.firmware_update_confirm_file_message
import org.meshtastic.core.resources.firmware_update_confirm_file_title
import org.meshtastic.core.resources.firmware_update_details
import org.meshtastic.core.resources.firmware_update_device
import org.meshtastic.core.resources.firmware_update_done
import org.meshtastic.core.resources.firmware_update_keep_going
import org.meshtastic.core.resources.firmware_update_local_file
import org.meshtastic.core.resources.firmware_update_needs_pin_text
import org.meshtastic.core.resources.firmware_update_needs_pin_title
import org.meshtastic.core.resources.firmware_update_nightly
import org.meshtastic.core.resources.firmware_update_not_in_update_mode_message
import org.meshtastic.core.resources.firmware_update_not_in_update_mode_title
import org.meshtastic.core.resources.firmware_update_rak4631_bootloader_hint
import org.meshtastic.core.resources.firmware_update_reconnect_needs_selection
import org.meshtastic.core.resources.firmware_update_release_notes
import org.meshtastic.core.resources.firmware_update_reset_not_applied
import org.meshtastic.core.resources.firmware_update_restarts_note
import org.meshtastic.core.resources.firmware_update_running
import org.meshtastic.core.resources.firmware_update_select_file
import org.meshtastic.core.resources.firmware_update_slow_bootloader_hint
import org.meshtastic.core.resources.firmware_update_source_local
import org.meshtastic.core.resources.firmware_update_stable
import org.meshtastic.core.resources.firmware_update_stop
import org.meshtastic.core.resources.firmware_update_stop_text
import org.meshtastic.core.resources.firmware_update_stop_title
import org.meshtastic.core.resources.firmware_update_success_reset_not_applied
import org.meshtastic.core.resources.firmware_update_success_reset_unconfirmed
import org.meshtastic.core.resources.firmware_update_success_wiped
import org.meshtastic.core.resources.firmware_update_target
import org.meshtastic.core.resources.firmware_update_title
import org.meshtastic.core.resources.firmware_update_try_again
import org.meshtastic.core.resources.firmware_update_unsupported_in_browser
import org.meshtastic.core.resources.firmware_update_unsupported_transport
import org.meshtastic.core.resources.firmware_update_up_to_date
import org.meshtastic.core.resources.firmware_update_update
import org.meshtastic.core.resources.firmware_update_usb_bootloader_warning
import org.meshtastic.core.resources.firmware_update_verification_failed
import org.meshtastic.core.resources.firmware_update_version_available
import org.meshtastic.core.resources.firmware_update_version_older
import org.meshtastic.core.resources.firmware_update_wipe_ble_detail
import org.meshtastic.core.resources.firmware_update_wipe_confirm_button
import org.meshtastic.core.resources.firmware_update_wipe_confirm_title
import org.meshtastic.core.resources.firmware_update_wipe_confirm_warning
import org.meshtastic.core.resources.firmware_update_wipe_label
import org.meshtastic.core.resources.firmware_update_wipe_usb_detail
import org.meshtastic.core.resources.firmware_usb_choose_drive
import org.meshtastic.core.resources.firmware_usb_choose_drive_bootloader
import org.meshtastic.core.resources.firmware_usb_choose_drive_erase
import org.meshtastic.core.resources.firmware_usb_choose_drive_firmware
import org.meshtastic.core.resources.firmware_usb_drive_read
import org.meshtastic.core.resources.firmware_usb_install_bootloader
import org.meshtastic.core.resources.firmware_usb_save_firmware
import org.meshtastic.core.resources.firmware_usb_step_check_bootloader
import org.meshtastic.core.resources.firmware_usb_step_choose_drive
import org.meshtastic.core.resources.firmware_usb_step_done
import org.meshtastic.core.resources.firmware_usb_step_install_bootloader
import org.meshtastic.core.resources.firmware_usb_step_install_bootloader_body
import org.meshtastic.core.resources.firmware_usb_step_install_bootloader_pending
import org.meshtastic.core.resources.firmware_usb_step_save
import org.meshtastic.core.resources.firmware_usb_step_save_text
import org.meshtastic.core.resources.firmware_usb_step_update_mode
import org.meshtastic.core.resources.firmware_usb_step_update_mode_done
import org.meshtastic.core.resources.firmware_usb_title_bootloader
import org.meshtastic.core.resources.firmware_usb_title_erase
import org.meshtastic.core.resources.firmware_usb_title_firmware
import org.meshtastic.core.resources.learn_more
import org.meshtastic.core.resources.next
import org.meshtastic.core.resources.open_bluetooth_settings
import org.meshtastic.core.resources.skip
import org.meshtastic.core.resources.unknown
import org.meshtastic.core.ui.component.DeviceHardwareImage
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.ArrowBack
import org.meshtastic.core.ui.icon.Bluetooth
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.CheckCircle
import org.meshtastic.core.ui.icon.ExpandLess
import org.meshtastic.core.ui.icon.ExpandMore
import org.meshtastic.core.ui.icon.Folder
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Refresh
import org.meshtastic.core.ui.icon.Usb
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.core.ui.icon.Wifi
import org.meshtastic.core.ui.theme.LocalMonospaceFontFamily
import org.meshtastic.core.ui.theme.primaryText
import org.meshtastic.core.ui.util.keepScreenOnWhile
import org.meshtastic.core.ui.util.rememberOpenDocumentTreeLauncher
import org.meshtastic.core.ui.util.rememberOpenFileLauncher
import org.meshtastic.core.ui.util.rememberOpenUrl
import org.meshtastic.core.ui.util.rememberSaveFileLauncher
import org.meshtastic.feature.firmware.game.ChirpyHopDialog
import org.meshtastic.feature.firmware.game.ChirpyHopPlayButton
import org.meshtastic.feature.firmware.game.ChirpyHopUpdatePhase
import org.meshtastic.feature.firmware.game.toChirpyHopStatus

/**
 * Flashing instructions for the OTAFIX 2.1 bootloader, which lifts the BLE DFU MTU cap (20-byte → 244-byte packets,
 * ~10× faster updates). Offered on the Success screen after a low-speed transfer — never mid-upload, where leaving the
 * app could drop the DFU link and brick the device.
 */
private const val OTAFIX_BOOTLOADER_URL =
    "https://github.com/meshtastic/nRF52_Bootloader/blob/master/changelog.md#otafix-21"

private const val BOOTLOADER_UPDATE_DOCS_URL =
    "https://meshtastic.org/docs/getting-started/flashing-firmware/nrf52/update-nrf52-bootloader/"

@Composable
@Suppress("LongMethod")
fun FirmwareUpdateScreen(
    onNavigateUp: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    viewModel: FirmwareUpdateViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedReleaseType by viewModel.selectedReleaseType.collectAsStateWithLifecycle()
    val deviceHardware by viewModel.deviceHardware.collectAsStateWithLifecycle()
    val currentVersion by viewModel.currentFirmwareVersion.collectAsStateWithLifecycle()
    val bootloaderFault by viewModel.bootloaderFault.collectAsStateWithLifecycle()
    val selectedRelease by viewModel.selectedRelease.collectAsStateWithLifecycle()
    val pendingLocalFirmwareFile by viewModel.pendingLocalFirmwareFile.collectAsStateWithLifecycle()

    var showExitConfirmation by remember { mutableStateOf(false) }
    var showChirpyHop by rememberSaveable { mutableStateOf(false) }
    val chirpyHopBestScore by viewModel.chirpyHopBestScore.collectAsStateWithLifecycle()

    val filePickerLauncher = rememberOpenFileLauncher { uri: CommonUri? ->
        uri?.let { viewModel.prepareLocalFirmwareFile(it) }
    }

    val saveFileLauncher = rememberSaveFileLauncher { uri -> viewModel.saveDfuFile(uri) }

    // USB passes pick the whole volume, not a filename, so the app can read INFO_UF2.TXT and confirm it really is the
    // device's update drive before writing anything to it.
    val volumePickerLauncher = rememberOpenDocumentTreeLauncher { uri ->
        uri?.let { viewModel.writeToVolume(it) }
    }

    val actions =
        remember(viewModel, onNavigateUp, onOpenBluetoothSettings) {
            FirmwareUpdateActions(
                onReleaseTypeSelect = viewModel::setReleaseType,
                onStartUpdate = viewModel::startUpdate,
                onPickFile = {
                    if (state is FirmwareUpdateState.Ready) {
                        filePickerLauncher("*/*")
                    }
                },
                onSaveFile =
                if (viewModel.picksUsbVolume) {
                    null
                } else {
                    { fileName -> saveFileLauncher(fileName, UF2_MIME_TYPE) }
                },
                onPickVolume = volumePickerLauncher,
                onBootloaderUpgrade = viewModel::startBootloaderUpgrade,
                onBleBootloaderUpgrade = viewModel::startBleBootloaderUpgrade,
                onConfirmBootloaderUpgrade = viewModel::confirmBootloaderUpgrade,
                onSkipBootloaderUpgrade = viewModel::skipBootloaderUpgrade,
                onConfirmLocalFile = viewModel::confirmLocalFirmwareFile,
                onDismissLocalFile = viewModel::dismissLocalFirmwareFile,
                onRetry = viewModel::checkForUpdates,
                onRetryVerification = viewModel::retryVerification,
                onCancel = { showExitConfirmation = true },
                onPlayChirpyHop = { showChirpyHop = true },
                onDone = { onNavigateUp() },
                onDismissBootloaderWarning = viewModel::dismissBootloaderWarningForCurrentDevice,
                onOpenBluetoothSettings = onOpenBluetoothSettings,
            )
        }

    val backHandlerState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = backHandlerState,
        isBackEnabled = shouldKeepFirmwareScreenOn(state),
        onBackCompleted = { showExitConfirmation = true },
    )

    if (showExitConfirmation) {
        MeshtasticDialog(
            onDismiss = { showExitConfirmation = false },
            title = stringResource(Res.string.firmware_update_stop_title),
            message = stringResource(Res.string.firmware_update_stop_text),
            confirmText = stringResource(Res.string.firmware_update_stop),
            onConfirm = {
                showExitConfirmation = false
                viewModel.cancelUpdate()
                onNavigateUp()
            },
            dismissText = stringResource(Res.string.firmware_update_keep_going),
        )
    }

    pendingLocalFirmwareFile?.let { pendingFile ->
        LocalFirmwareFileConfirmationDialog(
            pendingFile = pendingFile,
            onConfirm = actions.onConfirmLocalFile,
            onDismiss = actions.onDismissLocalFile,
        )
    }

    val chirpyHopStatus = state.toChirpyHopStatus()
    if (showChirpyHop) {
        if (chirpyHopStatus == null) {
            LaunchedEffect(Unit) { showChirpyHop = false }
        } else {
            ChirpyHopDialog(
                status = chirpyHopStatus,
                bestScore = chirpyHopBestScore,
                onScore = viewModel::recordChirpyHopScore,
                onClose = { showChirpyHop = false },
            )
        }
    }

    FirmwareUpdateScaffold(
        modifier = modifier.keepScreenOnWhile(shouldKeepFirmwareScreenOn(state)),
        onNavigateUp = onNavigateUp,
        state = state,
        selectedReleaseType = selectedReleaseType,
        actions = actions,
        deviceHardware = deviceHardware,
        currentVersion = currentVersion,
        selectedRelease = selectedRelease,
        bootloaderFault = bootloaderFault,
    )
}

@Composable
private fun LocalFirmwareFileConfirmationDialog(
    pendingFile: PendingLocalFirmwareFile,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    MeshtasticDialog(
        onDismiss = onDismiss,
        title = stringResource(Res.string.firmware_update_confirm_file_title),
        confirmText = stringResource(Res.string.firmware_update_confirm_file_button),
        onConfirm = onConfirm,
        dismissText = stringResource(Res.string.cancel),
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(Res.string.firmware_update_confirm_file_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))
                SelectionContainer {
                    Text(
                        text = pendingFile.fileName,
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = LocalMonospaceFontFamily.current,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(Res.string.firmware_update_device, pendingFile.deviceName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(Res.string.firmware_update_target, pendingFile.platformioTarget),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

@Composable
private fun FirmwareUpdateScaffold(
    onNavigateUp: () -> Unit,
    state: FirmwareUpdateState,
    selectedReleaseType: FirmwareReleaseType,
    actions: FirmwareUpdateActions,
    deviceHardware: DeviceHardware?,
    currentVersion: String?,
    selectedRelease: FirmwareRelease?,
    bootloaderFault: BootloaderFault?,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(Res.string.firmware_update_title)) },
                navigationIcon = {
                    // The same gate as the back gesture: leaving mid-update asks first.
                    IconButton(
                        onClick = { if (shouldKeepFirmwareScreenOn(state)) actions.onCancel() else onNavigateUp() },
                    ) {
                        Icon(MeshtasticIcons.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
            Modifier.padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .animateContentSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (deviceHardware != null) {
                Spacer(Modifier.height(16.dp))
                // Recovery flashes the stored channel's current release, so the channel picker would mislead.
                val showReleaseSelector =
                    (
                        state is FirmwareUpdateState.Ready ||
                            state is FirmwareUpdateState.Idle ||
                            state is FirmwareUpdateState.Checking
                        ) &&
                        (state as? FirmwareUpdateState.Ready)?.isRecovery != true
                DeviceInfoCard(
                    deviceHardware = deviceHardware,
                    release = selectedRelease,
                    currentFirmwareVersion = currentVersion,
                    selectedReleaseType = selectedReleaseType,
                    bootloader = (state as? FirmwareUpdateState.Ready)?.bootloader,
                    // Only Ready's release is the selected channel's; a channel switch checks again first.
                    showUpdateStatus = showReleaseSelector && state is FirmwareUpdateState.Ready,
                )
                Spacer(Modifier.height(16.dp))
                AnimatedVisibility(visible = showReleaseSelector) {
                    Column {
                        ReleaseTypeSelector(selectedReleaseType, actions.onReleaseTypeSelect)
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }

            Box(contentAlignment = Alignment.TopCenter) {
                FirmwareUpdateContent(state = state, selectedReleaseType = selectedReleaseType, actions = actions)
            }
            bootloaderFault
                ?.takeUnless {
                    state is FirmwareUpdateState.Idle ||
                        state is FirmwareUpdateState.Checking ||
                        state is FirmwareUpdateState.Ready
                }
                ?.let { BootloaderFaultLine(it) }
        }
    }
}

private fun shouldKeepFirmwareScreenOn(state: FirmwareUpdateState): Boolean = when (state) {
    is FirmwareUpdateState.Downloading,
    is FirmwareUpdateState.Processing,
    is FirmwareUpdateState.Updating,
    is FirmwareUpdateState.Verifying,
    -> true

    // A maintenance pass is mid-sequence: the device may already have no application, and the pass queue lives in
    // the
    // ViewModel, so letting the screen sleep (and the ViewModel clear) would strand the device.
    is FirmwareUpdateState.AwaitingFileSave -> state.step.isDestructive || state.retryMessage != null

    // The device is sitting in update mode with the rest of the sequence queued in the ViewModel.
    is FirmwareUpdateState.ReviewingBootloader -> true

    else -> false
}

@Composable
private fun FirmwareUpdateContent(
    state: FirmwareUpdateState,
    selectedReleaseType: FirmwareReleaseType,
    actions: FirmwareUpdateActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        val onPlayChirpyHop =
            actions.onPlayChirpyHop.takeIf { state.toChirpyHopStatus()?.phase == ChirpyHopUpdatePhase.Active }
        // Held here so an opened Details stays open as the run moves on, and into the failure that ends it.
        var detailsExpanded by rememberSaveable { mutableStateOf(false) }
        val step = state.runningStep()
        if (step != null) {
            ProgressContent(
                stage = step.stage,
                progressState = step.progressState,
                onCancel = actions.onCancel.takeIf { step.progressState != null && step.stage.isUpdateStep },
                onPlayChirpyHop = onPlayChirpyHop,
                determinate = step.determinate,
                detailsExpanded = detailsExpanded,
                onDetailsExpandedChange = { detailsExpanded = it },
            )
        } else {
            OtherStateContent(
                state = state,
                selectedReleaseType = selectedReleaseType,
                actions = actions,
                detailsExpanded = detailsExpanded,
                onDetailsExpandedChange = { detailsExpanded = it },
            )
        }
    }
}

@Composable
internal fun OtherStateContent(
    state: FirmwareUpdateState,
    selectedReleaseType: FirmwareReleaseType,
    actions: FirmwareUpdateActions,
    detailsExpanded: Boolean,
    onDetailsExpandedChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        when (state) {
            is FirmwareUpdateState.Idle,
            FirmwareUpdateState.Checking,
            -> CheckingState()

            is FirmwareUpdateState.Ready ->
                ReadyState(state = state, selectedReleaseType = selectedReleaseType, actions = actions)

            is FirmwareUpdateState.Downloading,
            is FirmwareUpdateState.Processing,
            is FirmwareUpdateState.Updating,
            FirmwareUpdateState.Verifying,
            -> Unit

            is FirmwareUpdateState.VerificationFailed ->
                VerificationFailedState(
                    onRetry = actions.onRetryVerification,
                    restoreRefused = state.restoreRefused,
                    factoryResetNotApplied = state.factoryResetNotApplied,
                    onIgnore = actions.onDone,
                )

            is FirmwareUpdateState.Error ->
                ErrorState(
                    state = state,
                    onRetry = actions.onRetry,
                    detailsExpanded = detailsExpanded,
                    onDetailsExpandedChange = onDetailsExpandedChange,
                )

            is FirmwareUpdateState.Success ->
                SuccessState(
                    onDone = actions.onDone,
                    wasLowSpeedTransfer = state.wasLowSpeedTransfer,
                    deviceWasWiped = state.deviceWasWiped,
                    factoryResetNotApplied = state.factoryResetNotApplied,
                    factoryResetUnconfirmed = state.factoryResetUnconfirmed,
                )

            is FirmwareUpdateState.ReviewingBootloader ->
                BootloaderReviewState(
                    versions = state.versions,
                    onUpgrade = actions.onConfirmBootloaderUpgrade,
                    onSkip = actions.onSkipBootloaderUpgrade,
                )

            is FirmwareUpdateState.AwaitingFileSave ->
                AwaitingFileSaveState(
                    state = state,
                    onSaveFile = actions.onSaveFile,
                    onPickVolume = actions.onPickVolume,
                )
        }
    }
}

private data class RunningStep(
    val stage: FirmwareUpdateStage,
    val progressState: ProgressState?,
    val determinate: Boolean = false,
)

private fun FirmwareUpdateState.runningStep(): RunningStep? = when (this) {
    is FirmwareUpdateState.Downloading ->
        RunningStep(FirmwareUpdateStage.Preparing, progressState, determinate = true)

    is FirmwareUpdateState.Processing -> RunningStep(stage, progressState)

    is FirmwareUpdateState.Updating -> RunningStep(FirmwareUpdateStage.Sending, progressState, determinate = true)

    FirmwareUpdateState.Verifying -> RunningStep(FirmwareUpdateStage.Restarting, null)

    // A handler reports Success before the app has reconnected; the update is not final until verified.
    is FirmwareUpdateState.Success -> if (verified) null else RunningStep(FirmwareUpdateStage.Restarting, null)

    else -> null
}

/** Preparing, sending and restarting are the steps of a running update; stopping and file checks are not. */
private val FirmwareUpdateStage.isUpdateStep: Boolean
    get() =
        this == FirmwareUpdateStage.Preparing ||
            this == FirmwareUpdateStage.Sending ||
            this == FirmwareUpdateStage.Restarting

@Composable
@NonRestartableComposable
internal fun VerifyingState(onPlayChirpyHop: (() -> Unit)? = null) {
    ProgressContent(
        stage = FirmwareUpdateStage.Restarting,
        progressState = null,
        onCancel = null,
        onPlayChirpyHop = onPlayChirpyHop,
    )
}

@Composable
internal fun CheckingState() {
    CircularWavyProgressIndicator()
    Spacer(Modifier.height(24.dp))
    Text(stringResource(Res.string.firmware_update_checking), style = MaterialTheme.typography.bodyLarge)
}

@Composable
@Suppress("LongMethod")
private fun ReadyState(
    state: FirmwareUpdateState.Ready,
    selectedReleaseType: FirmwareReleaseType,
    actions: FirmwareUpdateActions,
) {
    // Unknown == no update path for this transport+device combo (e.g. ESP32 over Serial, nRF52 over TCP). Say so
    // up front instead of offering a button whose handler would only throw on press.
    if (state.updateMethod is FirmwareUpdateMethod.Unknown) {
        UnsupportedTransportState()
        return
    }
    if (state.blePairingNeedsPin) {
        PinPairingRequiredState(onOpenBluetoothSettings = actions.onOpenBluetoothSettings)
        return
    }

    var showWipeConfirmation by remember { mutableStateOf(false) }
    // Deliberately not persisted anywhere: the wipe is an explicit per-update opt-in, never sticky.
    var wipeDevice by rememberSaveable { mutableStateOf(false) }
    val device = state.deviceHardware
    val haptic = LocalHapticFeedback.current

    val wipeOffer = wipeOffer(state, selectedReleaseType)
    val wipeArmed = wipeOffer.offered && wipeDevice && wipeOffer.refusal == null
    val start = {
        if (selectedReleaseType == FirmwareReleaseType.LOCAL) actions.onPickFile() else actions.onStartUpdate(wipeArmed)
    }

    if (showWipeConfirmation) {
        WipeConfirmationDialog(
            onDismiss = { showWipeConfirmation = false },
            onConfirm = {
                showWipeConfirmation = false
                start()
            },
        )
    }

    if (state.showBootloaderWarning) {
        BootloaderWarningCard(deviceHardware = device, onDismissForDevice = actions.onDismissBootloaderWarning)
        Spacer(Modifier.height(16.dp))
    }

    if (state.maintenance.showBootloaderUpgrade) {
        BootloaderUpgradeCard(
            deviceName = device.displayName,
            latestBootloader = state.maintenance.latestBootloader,
            onBootloaderUpgrade = actions.onBootloaderUpgrade,
        )
        Spacer(Modifier.height(16.dp))
    }

    val bleOffer = state.bleBootloaderUpgrade
    if (bleOffer != null && !state.isRecovery) {
        BootloaderUpgradeCard(
            deviceName = device.displayName,
            latestBootloader = null,
            onBootloaderUpgrade = actions.onBleBootloaderUpgrade,
            confirmMessage =
            stringResource(
                Res.string.firmware_maintenance_ble_upgrade_reinstall_text,
                device.displayName,
                bleOffer.reinstall.id.removePrefix("v"),
            ),
        )
        Spacer(Modifier.height(16.dp))
    }

    if (wipeOffer.offered) {
        WipeDeviceToggle(
            updateMethod = state.updateMethod,
            refusal = wipeOffer.refusal,
            wipeDevice = wipeDevice,
            onWipeDeviceChange = { wipeDevice = it },
        )
        Spacer(Modifier.height(16.dp))
    }

    if (state.isRecovery) {
        Text(
            text = stringResource(Res.string.firmware_recovery_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
    }

    UpdateChecklist(updateMethod = state.updateMethod)

    Spacer(Modifier.height(24.dp))

    ReadyActionButton(state, selectedReleaseType) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (wipeArmed) showWipeConfirmation = true else start()
    }
}

@Composable
private fun UnsupportedTransportState() {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(16.dp))
        Icon(
            MeshtasticIcons.Warning,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(
                if (bluetoothFirmwareUpdateSupported) {
                    Res.string.firmware_update_unsupported_transport
                } else {
                    Res.string.firmware_update_unsupported_in_browser
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PinPairingRequiredState(onOpenBluetoothSettings: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(16.dp))
        Icon(
            MeshtasticIcons.Warning,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(Res.string.firmware_update_needs_pin_title),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(Res.string.firmware_update_needs_pin_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onOpenBluetoothSettings, modifier = Modifier.fillMaxWidth()) {
            Icon(MeshtasticIcons.Bluetooth, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.open_bluetooth_settings))
        }
    }
}

/** What has to stay true while the update runs; the second line depends on how the radio is connected. */
@Composable
internal fun UpdateChecklist(updateMethod: FirmwareUpdateMethod) {
    val staysConnected =
        when (updateMethod) {
            FirmwareUpdateMethod.Ble -> Res.string.firmware_update_checklist_ble_nearby
            FirmwareUpdateMethod.Wifi -> Res.string.firmware_update_checklist_wifi_network
            FirmwareUpdateMethod.Usb -> Res.string.firmware_update_checklist_usb
            FirmwareUpdateMethod.Unknown -> null
        }
    val items =
        listOfNotNull(
            Res.string.firmware_update_checklist_power,
            staysConnected,
            Res.string.firmware_update_checklist_app_open,
        )
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = spacedBy(8.dp)) {
            Text(
                text = stringResource(Res.string.firmware_update_checklist_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            items.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        MeshtasticIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(text = stringResource(item), style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(
                text = stringResource(Res.string.firmware_update_restarts_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun WipeConfirmationDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    MeshtasticDialog(
        onDismiss = onDismiss,
        title = stringResource(Res.string.firmware_update_wipe_confirm_title),
        message = stringResource(Res.string.firmware_update_wipe_confirm_warning),
        confirmText = stringResource(Res.string.firmware_update_wipe_confirm_button),
        onConfirm = onConfirm,
        dismissText = stringResource(Res.string.cancel),
    )
}

/** The Ready state's primary action: pick a local file, or start the release update over the active transport. */
@Composable
private fun ReadyActionButton(
    state: FirmwareUpdateState.Ready,
    selectedReleaseType: FirmwareReleaseType,
    onClick: () -> Unit,
) {
    if (state.updateMethod is FirmwareUpdateMethod.Unknown) return
    if (selectedReleaseType != FirmwareReleaseType.LOCAL && state.release == null) return
    Column {
        Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            if (selectedReleaseType == FirmwareReleaseType.LOCAL) {
                Icon(MeshtasticIcons.Folder, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(Res.string.firmware_update_select_file))
            } else {
                Icon(
                    imageVector =
                    when (state.updateMethod) {
                        FirmwareUpdateMethod.Ble -> MeshtasticIcons.Bluetooth
                        FirmwareUpdateMethod.Usb -> MeshtasticIcons.Usb
                        FirmwareUpdateMethod.Wifi -> MeshtasticIcons.Wifi
                    },
                    contentDescription = null,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (state.isRecovery) {
                        stringResource(Res.string.firmware_recovery_button)
                    } else {
                        stringResource(Res.string.firmware_update_update)
                    },
                )
            }
        }
        if (selectedReleaseType != FirmwareReleaseType.LOCAL && state.release != null) {
            Spacer(Modifier.height(24.dp))
            ReleaseNotesCard(state.release.releaseNotes)
        }
    }
}

/** Whether the wipe opt-in is shown for this Ready state, and the reason it is disabled when it is. */
internal data class WipeOffer(val offered: Boolean, val refusal: UsbMaintenanceRefusal? = null)

/**
 * A wipe can only be offered where a mechanism exists for it: the vetted UF2 erase sequence over USB, or a
 * post-verification factory reset over BLE/WiFi. Local files and recovery flows never wipe.
 */
internal fun wipeOffer(state: FirmwareUpdateState.Ready, selectedReleaseType: FirmwareReleaseType): WipeOffer {
    val offered =
        selectedReleaseType != FirmwareReleaseType.LOCAL &&
            state.release != null &&
            !state.isRecovery &&
            when (state.updateMethod) {
                FirmwareUpdateMethod.Usb -> state.maintenance.show

                FirmwareUpdateMethod.Ble,
                FirmwareUpdateMethod.Wifi,
                -> true

                FirmwareUpdateMethod.Unknown -> false
            }
    val refusal = state.maintenance.eraseRefusal.takeIf { state.updateMethod is FirmwareUpdateMethod.Usb }
    return WipeOffer(offered = offered, refusal = refusal)
}

/**
 * Per-update opt-in for wiping the device as part of the update — always off by default.
 *
 * Over USB this is a true flash erase (the vetted UF2 maintenance sequence, which reinstalls the selected release
 * afterwards); over BLE/WiFi it is a factory reset issued only after the update is verified. A USB erase the gate
 * refuses stays **visible but disabled with its reason shown**, because the reason is the useful part — it tells the
 * user this app can't confirm their device's SoftDevice and points them at the web flasher.
 */
@Composable
internal fun WipeDeviceToggle(
    updateMethod: FirmwareUpdateMethod,
    refusal: UsbMaintenanceRefusal?,
    wipeDevice: Boolean,
    onWipeDeviceChange: (Boolean) -> Unit,
) {
    val enabled = refusal == null
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier =
                Modifier.toggleable(
                    value = wipeDevice && enabled,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onWipeDeviceChange,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.firmware_update_wipe_label),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text =
                        when (updateMethod) {
                            FirmwareUpdateMethod.Usb -> stringResource(Res.string.firmware_update_wipe_usb_detail)
                            else -> stringResource(Res.string.firmware_update_wipe_ble_detail)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = wipeDevice && enabled,
                    onCheckedChange = null,
                    enabled = enabled,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                )
            }
            refusal?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = usbMaintenanceRefusalText(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReleaseNotesCard(releaseNotes: String) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(Res.string.firmware_update_release_notes),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Markdown(content = releaseNotes, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun DeviceInfoCard(
    deviceHardware: DeviceHardware,
    release: FirmwareRelease?,
    currentFirmwareVersion: String? = null,
    selectedReleaseType: FirmwareReleaseType = FirmwareReleaseType.STABLE,
    bootloader: BootloaderStatus? = null,
    showUpdateStatus: Boolean = true,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The card names the radio right below the picture.
            DeviceHardwareImage(deviceHardware, Modifier.size(96.dp))
            Spacer(Modifier.height(12.dp))
            Text(
                text = deviceHardware.displayName,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text =
                stringResource(
                    Res.string.firmware_update_running,
                    currentFirmwareVersion?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.unknown),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            // The running version is read before an update and not after, so the status would go stale once one starts.
            val status = radioUpdateStatus(currentFirmwareVersion, release, selectedReleaseType)
            if (showUpdateStatus && status != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text =
                    when (status) {
                        RadioUpdateStatus.UpToDate -> stringResource(Res.string.firmware_update_up_to_date)

                        is RadioUpdateStatus.Available ->
                            stringResource(Res.string.firmware_update_version_available, status.version)

                        is RadioUpdateStatus.Older ->
                            stringResource(Res.string.firmware_update_version_older, status.version)

                        RadioUpdateStatus.LocalFile -> stringResource(Res.string.firmware_update_source_local)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primaryText,
                    textAlign = TextAlign.Center,
                )
            }
            bootloader?.let { BootloaderVersionLines(it) }
            AdvancedDetails(deviceHardware)
        }
    }
}

/** PlatformIO target and architecture, closed by default: support asks for them, nobody else needs them. */
@Composable
private fun AdvancedDetails(deviceHardware: DeviceHardware) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier =
            Modifier.align(Alignment.CenterHorizontally).semantics {
                if (expanded) {
                    collapse {
                        expanded = false
                        true
                    }
                } else {
                    expand {
                        expanded = true
                        true
                    }
                }
            },
        ) {
            Text(stringResource(Res.string.advanced))
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) MeshtasticIcons.ExpandLess else MeshtasticIcons.ExpandMore,
                contentDescription = null,
            )
        }
        AnimatedVisibility(visible = expanded) {
            SelectionContainer {
                Column(modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        Res.string.firmware_update_target to deviceHardware.platformioTarget,
                        Res.string.firmware_update_architecture to deviceHardware.architecture,
                    )
                        .filter { (_, value) -> value.isNotBlank() }
                        .forEach { (label, value) ->
                            Text(
                                text = stringResource(label, value),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                }
            }
        }
    }
}

/** Installed bootloader against the latest release, as the running device reports it in its metadata. */
@Composable
private fun BootloaderVersionLines(bootloader: BootloaderStatus) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            modifier = Modifier.fillMaxWidth(),
            text =
            when (val installed = bootloader.installed) {
                is InstalledBootloader.Known ->
                    stringResource(Res.string.firmware_update_bootloader_installed, installed.version.toString())

                InstalledBootloader.OlderThanFirstNumbered ->
                    stringResource(
                        Res.string.firmware_update_bootloader_older_than,
                        FIRST_NUMBERED_BOOTLOADER.toString(),
                    )
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        bootloader.latest?.let {
            Text(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(Res.string.firmware_update_bootloader_latest, it.toString()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Offers the OTAFIX bootloader upgrade where an image exists for the device's Board-ID.
 *
 * Destructive, so it sits behind a confirmation and is rendered as a low-emphasis text button rather than anything that
 * competes with the primary update action — the same treatment [BootloaderWarningCard] uses. Factory erase is not
 * offered here: it lives on the update action itself as the [WipeDeviceToggle] opt-in, so an erase always ends with a
 * release installed. A missing bootloader image hides the card — that is a coverage gap, not something a user can act
 * on.
 */
@Composable
internal fun BootloaderUpgradeCard(
    deviceName: String,
    latestBootloader: String?,
    onBootloaderUpgrade: () -> Unit,
    confirmMessage: String = stringResource(Res.string.firmware_maintenance_upgrade_confirm_text, deviceName),
) {
    var showUpgradeConfirmation by rememberSaveable { mutableStateOf(false) }

    if (showUpgradeConfirmation) {
        MeshtasticDialog(
            onDismiss = { showUpgradeConfirmation = false },
            title = stringResource(Res.string.firmware_maintenance_upgrade_confirm_title),
            message = confirmMessage,
            confirmText = stringResource(Res.string.firmware_maintenance_upgrade_bootloader_action),
            onConfirm = {
                showUpgradeConfirmation = false
                onBootloaderUpgrade()
            },
            dismissText = stringResource(Res.string.cancel),
        )
    }

    Card(modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Column(modifier = Modifier.padding(16.dp)) {
            TextButton(onClick = { showUpgradeConfirmation = true }) {
                Text(stringResource(Res.string.firmware_maintenance_upgrade_bootloader_action))
            }
            latestBootloader?.let {
                Text(
                    text = stringResource(Res.string.firmware_maintenance_bootloader_latest_hint, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        }
    }
}

/** The `Last-Fault:` line a USB maintenance drive reported, in the bootloader's own format so it can be quoted. */
@Composable
internal fun BootloaderFaultLine(fault: BootloaderFault) {
    Text(
        stringResource(Res.string.firmware_maintenance_bootloader_last_fault, fault.toString()),
        modifier = Modifier.padding(top = 16.dp),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = LocalMonospaceFontFamily.current,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
}

/**
 * Installed against latest bootloader, read from the drive before an upgrade is written. The drive's full tag tells
 * pre-2.6.0 builds apart, which the running firmware's packed `bootloader_version` cannot.
 */
@Composable
internal fun BootloaderReviewState(versions: BootloaderVersions, onUpgrade: () -> Unit, onSkip: () -> Unit) {
    val title =
        if (versions.isCurrent) {
            Res.string.firmware_maintenance_bootloader_up_to_date
        } else {
            UsbFileSaveStep.BootloaderUpgrade.title()
        }
    UsbStepsLayout(title = stringResource(title)) {
        UpdateModeStep()
        UsbStepCard(
            number = 2,
            title = stringResource(Res.string.firmware_usb_step_choose_drive),
            text = stringResource(Res.string.firmware_usb_drive_read),
            done = true,
        )
        UsbStepCard(
            number = 3,
            done = versions.isCurrent,
            title =
            stringResource(
                if (versions.isCurrent) {
                    Res.string.firmware_usb_step_check_bootloader
                } else {
                    Res.string.firmware_usb_step_install_bootloader
                },
            ),
            text =
            stringResource(
                if (versions.isCurrent) {
                    Res.string.firmware_maintenance_bootloader_up_to_date_hint
                } else {
                    Res.string.firmware_usb_step_install_bootloader_body
                },
            ),
        ) {
            Text(
                stringResource(
                    Res.string.firmware_maintenance_bootloader_installed,
                    versions.installed ?: stringResource(Res.string.unknown),
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = LocalMonospaceFontFamily.current,
            )
            Text(
                stringResource(Res.string.firmware_maintenance_bootloader_available, versions.available),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = LocalMonospaceFontFamily.current,
            )
            if (versions.isCurrent) {
                Button(onClick = onSkip) { Text(stringResource(Res.string.next)) }
            } else {
                // Stacked: the step column is narrow, and a translated label must not squeeze the primary action.
                Button(onClick = onUpgrade, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.firmware_usb_install_bootloader))
                }
                OutlinedButton(onClick = onSkip, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(Res.string.skip))
                }
            }
        }
    }
}

/** A USB pass: its title, a retry explanation when the last attempt at this pass failed, then its numbered steps. */
@Composable
private fun UsbStepsLayout(title: String, retryMessage: UiText? = null, steps: @Composable ColumnScope.() -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = spacedBy(12.dp)) {
        Icon(
            MeshtasticIcons.Usb,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        retryMessage?.let {
            Text(
                it.asString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        steps()
    }
}

/** One numbered step: a check once it is done, otherwise its number, and the action it needs, if any. */
@Composable
private fun UsbStepCard(
    number: Int,
    title: String,
    text: String,
    done: Boolean = false,
    action: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp), horizontalArrangement = spacedBy(12.dp)) {
            Box(
                modifier =
                Modifier.size(28.dp)
                    .background(if (done) colors.primary else colors.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (done) {
                    Icon(
                        MeshtasticIcons.Check,
                        contentDescription = stringResource(Res.string.firmware_usb_step_done),
                        tint = colors.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                } else {
                    Text("$number", style = MaterialTheme.typography.labelLarge, color = colors.onSecondaryContainer)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = spacedBy(8.dp)) {
                Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                action?.invoke(this)
            }
        }
    }
}

/** The app restarts the radio into update mode before any USB pass asks for its drive. */
@Composable
private fun UpdateModeStep() {
    UsbStepCard(
        number = 1,
        title = stringResource(Res.string.firmware_usb_step_update_mode),
        text = stringResource(Res.string.firmware_usb_step_update_mode_done),
        done = true,
    )
}

private fun UsbFileSaveStep.title(): StringResource = when (this) {
    UsbFileSaveStep.Firmware -> Res.string.firmware_usb_title_firmware
    UsbFileSaveStep.FactoryErase -> Res.string.firmware_usb_title_erase
    UsbFileSaveStep.BootloaderUpgrade -> Res.string.firmware_usb_title_bootloader
}

/** What picking the drive does on this pass; only a bootloader pass stops to show versions before writing. */
private fun UsbFileSaveStep.chooseDriveText(): StringResource = when (this) {
    UsbFileSaveStep.Firmware -> Res.string.firmware_usb_choose_drive_firmware
    UsbFileSaveStep.FactoryErase -> Res.string.firmware_usb_choose_drive_erase
    UsbFileSaveStep.BootloaderUpgrade -> Res.string.firmware_usb_choose_drive_bootloader
}

/**
 * Copy for a pre-flight refusal shown inline next to the disabled button.
 *
 * Resolves the same [usbMaintenanceRefusalMessage] mapping the ViewModel uses for a refusal raised mid-flow, so the two
 * call sites can never drift out of sync with each other.
 */
@Composable
private fun usbMaintenanceRefusalText(refusal: UsbMaintenanceRefusal): String =
    usbMaintenanceRefusalMessage(refusal).asString()

@Composable
private fun BootloaderWarningCard(deviceHardware: DeviceHardware, onDismissForDevice: () -> Unit) {
    val openUrl = rememberOpenUrl()

    ElevatedCard(
        modifier = Modifier.fillMaxWidth().animateContentSize(),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = MeshtasticIcons.Warning, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text =
                    stringResource(Res.string.firmware_update_usb_bootloader_warning, deviceHardware.displayName),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            val slug = deviceHardware.hwModelSlug
            if (slug.equals("RAK4631", ignoreCase = true)) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.firmware_update_rak4631_bootloader_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            val infoUrl = deviceHardware.bootloaderInfoUrl
            if (!infoUrl.isNullOrEmpty()) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { openUrl(infoUrl) }) { Text(text = stringResource(Res.string.learn_more)) }
            }

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onDismissForDevice) {
                Text(text = stringResource(Res.string.dont_show_again_for_device))
            }
        }
    }
}

@Composable
private fun ReleaseTypeSelector(
    selectedReleaseType: FirmwareReleaseType,
    onReleaseTypeSelect: (FirmwareReleaseType) -> Unit,
) {
    val types =
        listOf(
            FirmwareReleaseType.STABLE to Res.string.firmware_update_stable,
            FirmwareReleaseType.ALPHA to Res.string.firmware_update_alpha,
            FirmwareReleaseType.NIGHTLY to Res.string.firmware_update_nightly,
            FirmwareReleaseType.LOCAL to Res.string.firmware_update_local_file,
        )
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        types.forEachIndexed { index, (type, label) ->
            SegmentedButton(
                selected = selectedReleaseType == type,
                onClick = { onReleaseTypeSelect(type) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = types.size),
            ) {
                Text(stringResource(label))
            }
        }
    }
}

/**
 * One step of a running update: the plain stage title and message over a bar, with the transport's own phase text kept
 * under Details.
 *
 * @param determinate True where [ProgressState.progress] measures something (downloading, sending); waits get an
 *   indeterminate bar, since a still bar reads as stalled.
 */
@Composable
internal fun ProgressContent(
    stage: FirmwareUpdateStage,
    progressState: ProgressState?,
    onCancel: (() -> Unit)?,
    onPlayChirpyHop: (() -> Unit)?,
    determinate: Boolean = false,
    detailsExpanded: Boolean = false,
    onDetailsExpandedChange: (Boolean) -> Unit = {},
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            stage.title().asString(),
            modifier =
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        stage.message()?.let { message ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = message.asString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(24.dp))
        val barModifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
        if (determinate && progressState != null) {
            LinearWavyProgressIndicator(progress = { progressState.progress }, modifier = barModifier)
        } else {
            LinearWavyProgressIndicator(modifier = barModifier)
        }

        progressState?.details?.let { details ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = details.asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        progressState?.hint?.let { hint ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = hint.asString(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primaryText,
                textAlign = TextAlign.Center,
            )
        }

        // A stop or a file check has no transport behind it, so its phase text only repeats the title.
        val phase = progressState?.message?.asString().orEmpty()
        if (phase.isNotEmpty() && stage.isUpdateStep) {
            Spacer(Modifier.height(8.dp))
            DetailsSection(phase, expanded = detailsExpanded, onExpandedChange = onDetailsExpandedChange)
        }

        if (onPlayChirpyHop != null) {
            Spacer(Modifier.height(16.dp))
            ChirpyHopPlayButton(onClick = onPlayChirpyHop)
        }
        if (onCancel != null) {
            Spacer(Modifier.height(24.dp))
            OutlinedButton(onClick = onCancel) { Text(stringResource(Res.string.cancel)) }
        }
    }
}

/** Technical text most people never need, collapsed until asked for. */
@Composable
private fun DetailsSection(text: String, expanded: Boolean, onExpandedChange: (Boolean) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(
            onClick = { onExpandedChange(!expanded) },
            modifier =
            Modifier.semantics {
                if (expanded) {
                    collapse {
                        onExpandedChange(false)
                        true
                    }
                } else {
                    expand {
                        onExpandedChange(true)
                        true
                    }
                }
            },
        ) {
            Text(stringResource(Res.string.firmware_update_details))
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) MeshtasticIcons.ExpandLess else MeshtasticIcons.ExpandMore,
                contentDescription = null,
            )
        }
        AnimatedVisibility(visible = expanded) {
            SelectionContainer {
                Text(
                    text = text,
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * One USB pass as numbered steps. The radio is already in update mode, so the first step is done and the drive is the
 * step the person acts on; a bootloader pass shows versions on its own third step before anything is written.
 */
@Composable
internal fun AwaitingFileSaveState(
    state: FirmwareUpdateState.AwaitingFileSave,
    onSaveFile: ((String) -> Unit)?,
    onPickVolume: () -> Unit,
) {
    // A maintenance pass has no artifact yet: the image is chosen from what the volume reports, so the user points at
    // the drive and the app names the file. Where the platform picks drives (no onSaveFile), firmware does the same.
    val fileName = state.fileName
    UsbStepsLayout(title = stringResource(state.step.title()), retryMessage = state.retryMessage) {
        UpdateModeStep()
        if (fileName != null && onSaveFile != null) {
            UsbStepCard(
                number = 2,
                title = stringResource(Res.string.firmware_usb_step_save),
                text = stringResource(Res.string.firmware_usb_step_save_text),
            ) {
                Button(onClick = { onSaveFile(fileName) }) {
                    Text(stringResource(Res.string.firmware_usb_save_firmware))
                }
            }
        } else {
            UsbStepCard(
                number = 2,
                title = stringResource(Res.string.firmware_usb_step_choose_drive),
                text = stringResource(state.step.chooseDriveText()),
            ) {
                Button(onClick = onPickVolume) { Text(stringResource(Res.string.firmware_usb_choose_drive)) }
            }
        }
        if (state.step == UsbFileSaveStep.BootloaderUpgrade) {
            UsbStepCard(
                number = 3,
                title = stringResource(Res.string.firmware_usb_step_install_bootloader),
                text = stringResource(Res.string.firmware_usb_step_install_bootloader_pending),
            )
        }
    }
}

@Composable
private fun VerificationFailedState(
    onRetry: () -> Unit,
    restoreRefused: Boolean = false,
    factoryResetNotApplied: Boolean = false,
    onIgnore: () -> Unit,
) {
    Icon(
        MeshtasticIcons.Warning,
        contentDescription = null,
        modifier = Modifier.size(64.dp),
        tint = MaterialTheme.colorScheme.error,
    )
    Spacer(Modifier.height(24.dp))
    // A restore refused while another radio stayed selected is not a timeout: the image is written, but the updated
    // radio is not the selected one, so the selection instruction is the whole message and the timeout text never
    // shows for a refused restore.
    Text(
        stringResource(
            if (restoreRefused) {
                Res.string.firmware_update_reconnect_needs_selection
            } else {
                Res.string.firmware_update_verification_failed
            },
        ),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
    if (factoryResetNotApplied) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.firmware_update_reset_not_applied),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    Spacer(Modifier.height(32.dp))
    Row(horizontalArrangement = spacedBy(16.dp)) {
        OutlinedButton(onClick = onRetry) {
            Icon(MeshtasticIcons.Refresh, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.firmware_update_try_again))
        }
        Button(onClick = onIgnore) { Text(stringResource(Res.string.firmware_update_done)) }
    }
}

@Composable
internal fun ErrorState(
    state: FirmwareUpdateState.Error,
    onRetry: () -> Unit,
    detailsExpanded: Boolean = false,
    onDetailsExpandedChange: (Boolean) -> Unit = {},
) {
    val openUrl = rememberOpenUrl()
    val advice = state.bootloaderAdvice
    Icon(
        MeshtasticIcons.Warning,
        contentDescription = null,
        modifier = Modifier.size(64.dp),
        tint = MaterialTheme.colorScheme.error,
    )
    Spacer(Modifier.height(24.dp))
    Text(
        if (advice) {
            stringResource(Res.string.firmware_update_not_in_update_mode_title)
        } else {
            FirmwareUpdateStage.Failed.title().asString()
        },
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        if (advice) stringResource(Res.string.firmware_update_not_in_update_mode_message) else state.error.asString(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    if (advice) {
        TextButton(onClick = { openUrl(BOOTLOADER_UPDATE_DOCS_URL) }) { Text(stringResource(Res.string.learn_more)) }
    }
    if (state.factoryResetNotApplied) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(Res.string.firmware_update_reset_not_applied),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    // The advice replaces the failure's own text, which then moves under Details.
    (if (advice) state.details ?: state.error else state.details)?.let { details ->
        Spacer(Modifier.height(8.dp))
        DetailsSection(details.asString(), expanded = detailsExpanded, onExpandedChange = onDetailsExpandedChange)
    }
    Spacer(Modifier.height(32.dp))
    Button(onClick = onRetry) {
        Icon(MeshtasticIcons.Refresh, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.firmware_update_try_again))
    }
}

@Composable
internal fun SuccessState(
    wasLowSpeedTransfer: Boolean = false,
    deviceWasWiped: Boolean = false,
    factoryResetNotApplied: Boolean = false,
    factoryResetUnconfirmed: Boolean = false,
    onDone: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val openUrl = rememberOpenUrl()
    LaunchedEffect(Unit) { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(
            MeshtasticIcons.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(100.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            FirmwareUpdateStage.Done.title().asString(),
            color = MaterialTheme.colorScheme.primaryText,
            style = MaterialTheme.typography.headlineLarge,
            textAlign = TextAlign.Center,
        )
        if (deviceWasWiped) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.firmware_update_success_wiped),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else if (factoryResetNotApplied) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.firmware_update_success_reset_not_applied),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        } else if (factoryResetUnconfirmed) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.firmware_update_success_reset_unconfirmed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        // The just-finished transfer was MTU-capped (stock bootloader). Now that the device is back and it's safe to
        // leave the app, offer a one-time OTAFIX upgrade tip for faster future updates.
        if (wasLowSpeedTransfer) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(Res.string.firmware_update_slow_bootloader_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = { openUrl(OTAFIX_BOOTLOADER_URL) }) { Text(stringResource(Res.string.learn_more)) }
        }
        Spacer(Modifier.height(32.dp))
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.firmware_update_done))
        }
    }
}
