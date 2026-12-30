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
package org.meshtastic.feature.firmware

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.state.OperationLease
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.FirmwareRelease
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.util.anonymize
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.DeviceHardwareRepository
import org.meshtastic.core.repository.FirmwareReleaseRepository
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.FirmwareUpdateStatusRepository
import org.meshtastic.core.repository.MaintenanceUf2Repository
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.NodeRestartTracker
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioOwnership
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.repository.isBle
import org.meshtastic.core.repository.isSerial
import org.meshtastic.core.repository.isTcp
import org.meshtastic.core.repository.selectedDevice
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.firmware_maintenance_cdc_unblock_failed
import org.meshtastic.core.resources.firmware_maintenance_copy_failed
import org.meshtastic.core.resources.firmware_maintenance_wrong_destination
import org.meshtastic.core.resources.firmware_recovery_ble_usb
import org.meshtastic.core.resources.firmware_update_archive_missing_target
import org.meshtastic.core.resources.firmware_update_battery_low
import org.meshtastic.core.resources.firmware_update_bootloader_already_current
import org.meshtastic.core.resources.firmware_update_context_changed
import org.meshtastic.core.resources.firmware_update_copying
import org.meshtastic.core.resources.firmware_update_extracting
import org.meshtastic.core.resources.firmware_update_failed
import org.meshtastic.core.resources.firmware_update_filename_unavailable
import org.meshtastic.core.resources.firmware_update_flashing
import org.meshtastic.core.resources.firmware_update_invalid_local_file_detail
import org.meshtastic.core.resources.firmware_update_method_ble
import org.meshtastic.core.resources.firmware_update_method_usb
import org.meshtastic.core.resources.firmware_update_method_wifi
import org.meshtastic.core.resources.firmware_update_missing_target
import org.meshtastic.core.resources.firmware_update_no_device
import org.meshtastic.core.resources.firmware_update_node_info_missing
import org.meshtastic.core.resources.firmware_update_requires_bin
import org.meshtastic.core.resources.firmware_update_requires_ota_zip
import org.meshtastic.core.resources.firmware_update_requires_uf2
import org.meshtastic.core.resources.firmware_update_retrieval_failed
import org.meshtastic.core.resources.firmware_update_stopping
import org.meshtastic.core.resources.firmware_update_unknown_error
import org.meshtastic.core.resources.firmware_update_unknown_hardware
import org.meshtastic.core.resources.firmware_update_unsupported_update_method
import org.meshtastic.core.resources.unknown
import org.meshtastic.proto.Config
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Bench measurement (Wio Tracker L1, 2 MB UF2): consume + reboot can outlast 30 s by a hair.
private val DEVICE_DETACH_TIMEOUT = 60.seconds

/** How long the post-update permission preflight waits for the updated firmware to enumerate. */
private const val USB_REATTACH_PERMISSION_WAIT = 30_000L

// A weak BLE link may need several connect attempts plus the full handshake before the node reports back.
private val VERIFY_TIMEOUT = 2.minutes

// A stock bootloader before 0.10.0 can hang after the upload until the firmware's 90 s watchdog resets the radio.
private val SLOW_BOOTLOADER_VERIFY_TIMEOUT = 4.minutes
private val VERIFY_DELAY = 2.seconds
private const val MIN_BATTERY_LEVEL = 10
private const val LOCAL_RELEASE_ID = "local"

private val BLUETOOTH_ADDRESS_REGEX = Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")

/**
 * ViewModel driving the firmware update screen. Coordinates release checking, file retrieval, transport-specific update
 * execution, and post-update device verification.
 */
@Suppress("LongParameterList", "TooManyFunctions", "LargeClass")
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class FirmwareUpdateViewModel(
    private val firmwareReleaseRepository: FirmwareReleaseRepository,
    private val deviceHardwareRepository: DeviceHardwareRepository,
    private val maintenanceUf2Repository: MaintenanceUf2Repository,
    private val nodeRepository: NodeRepository,
    private val radioController: RadioController,
    private val radioPrefs: RadioPrefs,
    private val bootloaderWarningDataSource: BootloaderWarningSource,
    private val firmwareRecoveryDataSource: FirmwareRecoverySource,
    private val firmwareUpdateManager: FirmwareUpdateManager,
    private val usbManager: FirmwareUsbManager,
    private val fileHandler: FirmwareFileHandler,
    private val firmwareRetriever: FirmwareRetriever,
    private val radioOperationLock: RadioOperationLock,
    private val applicationScope: ApplicationCoroutineScope,
    private val analytics: PlatformAnalytics,
    private val nodeRestartTracker: NodeRestartTracker,
    private val bluetoothRepository: BluetoothRepository,
    private val firmwareUpdateStatusRepository: FirmwareUpdateStatusRepository,
    private val uiPrefs: UiPrefs,
    private val radioConfigRepository: RadioConfigRepository,
    private val nodeManager: NodeManager,
) : ViewModel() {

    /** The USB maintenance sequence's hold on the radio. Spans several passes, so it cannot use `withOperation`. */
    private var maintenanceLease: OperationLease? = null

    val state: StateFlow<FirmwareUpdateState>
        field: MutableStateFlow<FirmwareUpdateState> = MutableStateFlow(FirmwareUpdateState.Idle)

    val connectionState = radioController.connectionState

    val chirpyHopBestScore: StateFlow<Int> = uiPrefs.chirpyHopBestScore

    fun recordChirpyHopScore(score: Int) = uiPrefs.recordChirpyHopScore(score)

    val selectedReleaseType: StateFlow<FirmwareReleaseType>
        field: MutableStateFlow<FirmwareReleaseType> = MutableStateFlow(FirmwareReleaseType.STABLE)

    val selectedRelease: StateFlow<FirmwareRelease?>
        field: MutableStateFlow<FirmwareRelease?> = MutableStateFlow(null)

    val deviceHardware: StateFlow<DeviceHardware?>
        field: MutableStateFlow<DeviceHardware?> = MutableStateFlow(null)

    val currentFirmwareVersion: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(null)

    /**
     * The `Last-Fault:` a drive reported during the current USB maintenance sequence. The bootloader prints the record
     * once, so the first one read is kept for the rest of the sequence, past the reboot that drops it from the drive.
     */
    val bootloaderFault: StateFlow<BootloaderFault?>
        field: MutableStateFlow<BootloaderFault?> = MutableStateFlow(null)

    /**
     * True where the USB firmware pass is written by picking the device's drive, so `INFO_UF2.TXT` is read and the
     * drive vetted first. Elsewhere the image is saved through a file picker, which grants access to that file only.
     */
    val picksUsbVolume: Boolean
        get() = usbManager.supportsUf2Maintenance

    val pendingLocalFirmwareFile: StateFlow<PendingLocalFirmwareFile?>
        field: MutableStateFlow<PendingLocalFirmwareFile?> = MutableStateFlow(null)

    private var updateJob: Job? = null
    private var prepareJob: Job? = null
    private var tempFirmwareFile: FirmwareArtifact? = null
    private var pendingLocalFirmwareArtifact: FirmwareArtifact? = null
    private var originalDeviceAddress: String? = null

    /** The firmware version verification waits for, from the release being installed; null for a local file. */
    private var expectedFirmwareVersion: String? = null

    /** Set when [checkForUpdates] enters recovery mode (disconnected + a saved record); consumed by [startUpdate]. */
    private var pendingRecovery: PendingFirmwareRecovery? = null

    /** True while the running update job started on a device already stranded in its bootloader. */
    private var runStrandedBefore = false

    /** True once the running update job persisted its own recovery record, so only it may retire one. */
    private var runPersistedRecord = false

    /** Shown in place of Success once the device verifies: the firmware was put back, the bootloader check failed. */
    private var errorOnceVerified: FirmwareUpdateState.Error? = null

    /** The wait for a cancelled run to stop; a second cancel during it must not release the radio early. */
    private var stopping: Job? = null

    /** Remaining legs of an in-flight USB maintenance sequence, head first. Empty outside a maintenance flow. */
    private var pendingUsbPasses: List<UsbFileSavePass> = emptyList()

    /** Hardware the running maintenance sequence targets; needed to choose images once a volume is read. */
    private var maintenanceHardware: DeviceHardware? = null

    /**
     * The in-flight USB write to a picked drive (a maintenance pass or a plain update), which runs on its own job
     * rather than [updateJob].
     *
     * Tracked so cancellation can stop the write before the hold on the radio is handed back — releasing while the
     * write is still running would re-enable transport recovery mid-write.
     */
    private var maintenanceWriteJob: Job? = null

    /** The drive read for [FirmwareUpdateState.ReviewingBootloader], written to if the user confirms the upgrade. */
    private var reviewedVolume: CommonUri? = null

    /**
     * True once an erase or bootloader image has been written, which is the point the device stops having a working
     * application. From then on failures re-offer the pass instead of surfacing a dead end.
     */
    private var destructiveWriteDone = false

    /**
     * Set by [startUpdate] when the user opted into a wipe on a transport that cannot erase flash (BLE/WiFi). Consumed
     * by [verifyUpdateResult]: the factory reset is only sent once the updated firmware is back up and verified — a
     * device we cannot confirm updated is never wiped.
     */
    private var pendingFactoryResetAfterUpdate = false

    /**
     * The visible outcome of this update's opted-in factory reset, or null when this update did not opt in. Consumed
     * from [pendingFactoryResetAfterUpdate] at verification start and preserved across retries, so an undelivered reset
     * stays reported as not applied and a dispatched or ambiguous reset is never attempted again.
     */
    private var postUpdateFactoryResetOutcome: PostUpdateFactoryResetResult? = null

    /** Identifies the current verification attempt so a superseded attempt cannot publish state or outcome changes. */
    private var verificationAttempt = 0L

    /** The update attempt being reported to analytics; finished once its first outcome is sent. */
    private var flashAttempt: FlashAttempt? = null

    init {
        // Cleanup potential leftovers
        viewModelScope.launch {
            tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
            checkForUpdates()
        }
        // One observer of every state write, so the foreground-service notification can follow a flash the user has
        // backgrounded without any write site having to remember to publish.
        viewModelScope.launch {
            state
                .map { it.toUpdateProgress() }
                .distinctUntilChanged()
                .collect(firmwareUpdateStatusRepository::publishProgress)
        }
        viewModelScope.launch { state.collect(::recordFlashOutcome) }
    }

    /** Success and failure follow from the state; cancels are reported where the user cancels. */
    private fun recordFlashOutcome(state: FirmwareUpdateState) {
        val attempt = flashAttempt ?: return
        when (state) {
            is FirmwareUpdateState.Updating -> attempt.recordProgress(state.progressState.progress)

            // A transfer the radio confirmed, or a file the drive consumed; verification is a separate wait.
            is FirmwareUpdateState.Success,
            FirmwareUpdateState.Verifying,
            -> attempt.succeeded()

            is FirmwareUpdateState.Error ->
                if ((state.error as? UiText.Resource)?.res == Res.string.firmware_update_bootloader_already_current) {
                    attempt.notNeeded(state.error.flashErrorClass())
                } else {
                    val failure = state.reportedFailure()
                    attempt.failed(failure.flashErrorClass(), failure.flashErrorMessage())
                }

            else -> Unit
        }
    }

    private fun beginFlashAttempt(
        ready: FirmwareUpdateState.Ready,
        method: FlashMethod?,
        releaseId: String?,
        channel: FirmwareReleaseType = selectedReleaseType.value,
        cleanInstall: Boolean = false,
    ) {
        flashAttempt?.cancelled()
        flashAttempt = method?.let {
            FlashAttempt.start(analytics, it, ready.deviceHardware, releaseId, channel, cleanInstall)
        }
    }

    /**
     * Opens a new attempt when the user retries a USB write whose last try was already reported as failed. A retry of
     * the firmware pass after an erase or bootloader image landed only reinstalls the firmware, so it reports as `uf2`.
     */
    private fun retryFlashAttemptIfFinished(step: UsbFileSaveStep = UsbFileSaveStep.Firmware) {
        val method = if (step == UsbFileSaveStep.Firmware) FlashMethod.Uf2 else null
        flashAttempt = flashAttempt?.let { if (it.isFinished) it.next(method ?: it.method) else it }
    }

    @OptIn(DelicateCoroutinesApi::class)
    override fun onCleared() {
        super.onCleared()
        prepareJob?.cancel()
        prepareJob = null
        // A maintenance sequence's lock must not outlive this ViewModel: the user may abandon the flow between
        // passes (e.g. navigating away after the erase leg but before picking the firmware save location), and a
        // leaked lock would permanently suppress the radio transport's auto-reconnect for the rest of the app
        // session — see startUsbMaintenance/advancePastPass. A no-op if no sequence was in flight.
        releaseMaintenanceLease()
        flashAttempt?.cancelled()
        firmwareUpdateStatusRepository.publishProgress(null)
        // viewModelScope is already cancelled when onCleared() runs, so launch cleanup on the
        // application-wide scope (SupervisorJob + ioDispatcher). ATOMIC start + NonCancellable
        // context keeps cleanup running even if something tries to cancel it mid-flight.
        val pendingArtifact = pendingLocalFirmwareArtifact
        pendingLocalFirmwareArtifact = null
        applicationScope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
                if (pendingArtifact != null && pendingArtifact != tempFirmwareFile) {
                    cleanupTemporaryFiles(fileHandler, pendingArtifact)
                }
                safeCatching { fileHandler.cleanupAllTemporaryFiles() }
                    .onFailure { Logger.w(it) { "Failed to cleanup remaining temp files" } }
            }
        }
    }

    fun setReleaseType(type: FirmwareReleaseType) {
        selectedReleaseType.value = type
        checkForUpdates()
    }

    fun cancelUpdate() {
        if (stopping?.isActive == true) return
        resetPostUpdateFactoryResetForNewAttempt()
        // First, so a handler that unwinds into Error as it is cancelled cannot report the cancel as a failure.
        flashAttempt?.cancelled()
        // Still downloading means the device never left its application, so no recovery record is owed.
        val retireRecord = !runStrandedBefore && runPersistedRecord && state.value is FirmwareUpdateState.Downloading
        val running = updateJob?.takeIf { !it.isCompleted }
        updateJob?.cancel()
        // This function finishes the cancel, so the cancelled job leaves the shared state alone.
        updateJob = null
        if (retireRecord) viewModelScope.launch { retireRecoveryRecord() }
        val write = maintenanceWriteJob
        if (write?.isActive == true) {
            // A pass is mid-write on its own job, which updateJob?.cancel() does not reach. Cancelling it is what
            // stops the write; its own cleanup releases the hold. Releasing here would re-enable transport recovery
            // while the USB write is still going.
            write.cancel()
        } else {
            // Nothing is writing — typically parked at AwaitingFileSave, where the job has already completed, so
            // cancelling it releases nothing and the hold would otherwise survive until onCleared().
            endMaintenanceSequence()
        }
        clearPendingLocalFirmwareFile()
        bootloaderFault.value = null
        if (running == null) {
            state.value = FirmwareUpdateState.Idle
            checkForUpdates()
            return
        }
        // A BLE DFU run cancelled in the bootloader sends a RESET first; nothing else may reach the radio until then.
        state.value =
            FirmwareUpdateState.Processing(
                ProgressState(UiText.Resource(Res.string.firmware_update_stopping)),
                FirmwareUpdateStage.Stopping,
            )
        stopping = viewModelScope.launch {
            running.join()
            if (updateJob == null) {
                state.value = FirmwareUpdateState.Idle
                checkForUpdates()
            }
        }
    }

    /**
     * Holds the screen at "Stopping" while a cancelled flash still has the radio, as a BLE run resetting the bootloader
     * does. Stop leaves the screen, so that run can belong to a view model already gone.
     */
    private suspend fun awaitFlashStopped() {
        val flashing = { holders: Map<Long, RadioOperation> -> RadioOperation.FirmwareUpdate in holders.values }
        if (!flashing(radioOperationLock.holders.value)) return
        state.value =
            FirmwareUpdateState.Processing(
                ProgressState(UiText.Resource(Res.string.firmware_update_stopping)),
                FirmwareUpdateStage.Stopping,
            )
        radioOperationLock.holders.first { !flashing(it) }
    }

    /** Drops a USB maintenance sequence and the hold it owns. Idempotent. */
    private fun endMaintenanceSequence() {
        maintenanceWriteJob = null
        pendingUsbPasses = emptyList()
        reviewedVolume = null
        destructiveWriteDone = false
        maintenanceHardware = null
        releaseMaintenanceLease()
    }

    @Suppress("LongMethod")
    fun checkForUpdates() {
        flashAttempt?.cancelled()
        resetPostUpdateFactoryResetForNewAttempt()
        updateJob?.cancel()
        clearPendingLocalFirmwareFile()
        updateJob = viewModelScope.launch {
            awaitFlashStopped()
            state.value = FirmwareUpdateState.Checking
            safeCatching {
                val ourNode = nodeRepository.myNodeInfo.value
                val address = radioPrefs.selectedDevice?.identity
                if (address == null || ourNode == null) {
                    // Not connected: offer to re-flash a device stranded in bootloader mode if we saved a
                    // recovery record when its (now-interrupted) update was triggered. Otherwise, no device.
                    enterRecoveryModeOrError()
                    return@launch
                }
                val deviceHardware = getDeviceHardware(ourNode) ?: return@launch
                this@FirmwareUpdateViewModel.deviceHardware.value = deviceHardware
                currentFirmwareVersion.value = ourNode.firmwareVersion
                // Best-effort, once per check — not per release-flow emission below. A failed fetch, or one
                // carrying no images at all, leaves the cache/seed untouched, so this never regresses the
                // maintenance gate.
                maintenanceUf2Repository.reconcile()
                val maintenanceUf2Manifest = maintenanceUf2Repository.getSnapshot()
                // Metadata is persisted after the handshake, so the first read can still be the previous session's.
                val bootloaderVersionFlow =
                    nodeRepository.ourNodeInfo.map { it?.metadata?.bootloader_version ?: 0 }.distinctUntilChanged()

                val selectedType = selectedReleaseType.value
                val releaseFlow =
                    if (selectedType == FirmwareReleaseType.LOCAL) {
                        flowOf(null)
                    } else {
                        firmwareReleaseRepository.getReleaseFlow(selectedType)
                    }
                // A BLE bootloader upgrade puts back the running release from whichever channel lists it. The nightly
                // flow is read only when selected: locked users never fetch from the nightly host.
                val offersBleBootloader = deviceHardware.isNrf52Arc && radioPrefs.isBle()
                fun otherChannel(type: FirmwareReleaseType): Flow<FirmwareRelease?> =
                    if (!offersBleBootloader || type == selectedType) {
                        flowOf(null)
                    } else {
                        firmwareReleaseRepository.getReleaseFlow(type).catch { emit(null) }
                    }
                // nRF52 firmware puts its DFU service behind MITM in every pairing mode, so a No PIN bond can't
                // trigger a BLE update. An unset or unknown mode doesn't block.
                val pairingNeedsPinFlow =
                    if (offersBleBootloader) {
                        radioConfigRepository.localConfigFlow
                            .map { it.bluetooth?.mode == Config.BluetoothConfig.PairingMode.NO_PIN }
                            .distinctUntilChanged()
                    } else {
                        flowOf(false)
                    }
                combine(
                    releaseFlow,
                    bootloaderVersionFlow,
                    otherChannel(FirmwareReleaseType.STABLE),
                    otherChannel(FirmwareReleaseType.ALPHA),
                    pairingNeedsPinFlow,
                ) { release, bootloaderVersion, stable, alpha, pairingNeedsPin ->
                    fun channel(type: FirmwareReleaseType, other: FirmwareRelease?) =
                        if (type == selectedType) release else other
                    val reinstall =
                        bleBootloaderReinstall(
                            running = ourNode.firmwareVersion,
                            stable = channel(FirmwareReleaseType.STABLE, stable),
                            alpha = channel(FirmwareReleaseType.ALPHA, alpha),
                            nightly = release.takeIf { selectedType == FirmwareReleaseType.NIGHTLY },
                        )
                    ReleaseInputs(release, bootloaderVersion, reinstall, pairingNeedsPin)
                }
                    .collectLatest { inputs ->
                        val (release, bootloaderVersion, reinstall) = inputs
                        val pairingNeedsPin = inputs.blePairingNeedsPin
                        selectedRelease.value = release
                        val bootloader = bootloaderStatus(bootloaderVersion, maintenanceUf2Manifest)

                        val dismissed = bootloaderWarningDataSource.isDismissed(address)
                        val firmwareUpdateMethod =
                            when {
                                radioPrefs.isSerial() -> {
                                    // Serial OTA is not yet supported for ESP32 — only nRF52/RP2040 UF2.
                                    if (deviceHardware.isEsp32Arc) {
                                        FirmwareUpdateMethod.Unknown
                                    } else {
                                        FirmwareUpdateMethod.Usb
                                    }
                                }

                                // A saved BLE address restored onto hardware with no Bluetooth LE has no BLE path.
                                radioPrefs.isBle() -> {
                                    if (bluetoothRepository.isSupported && bluetoothFirmwareUpdateSupported) {
                                        FirmwareUpdateMethod.Ble
                                    } else {
                                        FirmwareUpdateMethod.Unknown
                                    }
                                }

                                radioPrefs.isTcp() -> {
                                    // WiFi OTA is ESP32-only; nRF52/RP2040 have no TCP update path.
                                    if (deviceHardware.isEsp32Arc) {
                                        FirmwareUpdateMethod.Wifi
                                    } else {
                                        FirmwareUpdateMethod.Unknown
                                    }
                                }

                                else -> FirmwareUpdateMethod.Unknown
                            }
                        state.value =
                            FirmwareUpdateState.Ready(
                                release = release,
                                deviceHardware = deviceHardware,
                                address = address,
                                showBootloaderWarning =
                                deviceHardware.requiresBootloaderUpgradeForOta == true &&
                                    !dismissed &&
                                    radioPrefs.isBle() &&
                                    bootloader?.isCurrent != true,
                                updateMethod = firmwareUpdateMethod,
                                currentFirmwareVersion = ourNode.firmwareVersion,
                                maintenance =
                                usbMaintenanceGate(
                                    manifest = maintenanceUf2Manifest,
                                    hardware = deviceHardware,
                                    updateMethod = firmwareUpdateMethod,
                                    hasRelease = release != null,
                                    platformSupportsMaintenance = usbManager.supportsUf2Maintenance,
                                    bootloader = bootloader,
                                ),
                                bootloader = bootloader,
                                bleBootloaderUpgrade =
                                bleBootloaderUpgradeFor(
                                    manifest = maintenanceUf2Manifest,
                                    hardware = deviceHardware,
                                    updateMethod = firmwareUpdateMethod,
                                    reinstall = reinstall,
                                    bootloader = bootloader,
                                )
                                    .takeUnless { pairingNeedsPin },
                                blePairingNeedsPin = pairingNeedsPin,
                                bleBootloaderAdvice =
                                bleBootloaderAdviceFor(
                                    manifest = maintenanceUf2Manifest,
                                    hardware = deviceHardware,
                                    updateMethod = firmwareUpdateMethod,
                                    bootloader = bootloader,
                                ),
                            )
                    }
            }
                .onFailure { e ->
                    Logger.e(e) { "Error checking for updates" }
                    val unknownError = UiText.Resource(Res.string.firmware_update_unknown_error)
                    state.value =
                        FirmwareUpdateState.Error(unknownError, details = e.message?.let { UiText.DynamicString(it) })
                }
        }
    }

    /**
     * Disconnected entry point: if a firmware update was interrupted and left a device stranded in bootloader mode,
     * rebuild a recovery-flavored [FirmwareUpdateState.Ready] from the saved record so the user can re-flash it without
     * first reconnecting (the bootloader exposes no mesh service to connect to). No record ⇒ the usual "no device".
     */
    private suspend fun enterRecoveryModeOrError() {
        // Recovery re-flashes over BLE only; without Bluetooth LE the record is kept but not offered.
        val recovery = firmwareRecoveryDataSource.pending.first()?.takeIf { bluetoothRepository.isSupported }
        if (recovery == null) {
            clearDeviceMetadata()
            state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_no_device))
            return
        }
        pendingRecovery = recovery
        val hardware =
            deviceHardwareRepository.getDeviceHardwareByModel(recovery.hwModel, recovery.pioEnv).getOrElse {
                clearDeviceMetadata()
                state.value =
                    FirmwareUpdateState.Error(
                        UiText.Resource(Res.string.firmware_update_unknown_hardware, recovery.hwModel),
                    )
                null
            } ?: return

        deviceHardware.value = hardware
        currentFirmwareVersion.value = null
        val type = runCatching {
            FirmwareReleaseType.valueOf(recovery.releaseType)
        }
            .getOrDefault(FirmwareReleaseType.STABLE)
        selectedReleaseType.value = type

        firmwareReleaseRepository.getReleaseFlow(type).collectLatest { release ->
            selectedRelease.value = release
            state.value =
                FirmwareUpdateState.Ready(
                    release = release,
                    deviceHardware = hardware,
                    address = recovery.fullAddress.drop(1),
                    showBootloaderWarning = false,
                    updateMethod = FirmwareUpdateMethod.Ble,
                    currentFirmwareVersion = null,
                    isRecovery = true,
                )
        }
    }

    /**
     * Emitted from every path that begins a flash, so the RUM action counts local-file sideloads alongside release
     * updates. The method label is mapped explicitly because [FirmwareUpdateMethod] is obfuscated in release builds.
     */
    private fun trackUpdateStart(state: FirmwareUpdateState.Ready, releaseId: String, wipeDevice: Boolean = false) {
        val updateMethod =
            when (state.updateMethod) {
                FirmwareUpdateMethod.Usb -> "usb"
                FirmwareUpdateMethod.Ble -> "ble"
                FirmwareUpdateMethod.Wifi -> "wifi"
                FirmwareUpdateMethod.Unknown -> "unknown"
            }
        analytics.trackAction(
            "firmware_update_start",
            mapOf(
                "update_method" to updateMethod,
                "is_recovery" to state.isRecovery,
                "release_version" to releaseId,
                "wipe_device" to wipeDevice,
            ),
        )
    }

    fun startUpdate(wipeDevice: Boolean = false) {
        val currentState = (state.value as? FirmwareUpdateState.Ready)?.takeUnless { it.blePairingNeedsPin } ?: return
        val release = currentState.release ?: return
        // Every update starts from a clean slate: an opt-in from an earlier, failed attempt must not carry over.
        resetPostUpdateFactoryResetForNewAttempt()
        bootloaderFault.value = null
        trackUpdateStart(currentState, release.id, wipeDevice)
        val method =
            when {
                currentState.isRecovery -> FlashMethod.NrfDfu

                wipeDevice && currentState.updateMethod is FirmwareUpdateMethod.Usb ->
                    currentState.deviceHardware.factoryEraseMethod()

                else -> currentState.flashMethod()
            }
        beginFlashAttempt(currentState, method, release.id, cleanInstall = wipeDevice)
        when {
            currentState.isRecovery -> startRecoveryUpdate(currentState, release)

            // Over USB a wipe is a physical flash erase: route into the maintenance sequence, which
            // erases via the UF2 image and then installs this release as its terminal pass.
            wipeDevice && currentState.updateMethod is FirmwareUpdateMethod.Usb ->
                startUsbMaintenance(UsbMaintenanceRequest.FactoryErase)

            // BLE/WiFi cannot touch flash directly; the equivalent is a factory reset issued once the
            // updated firmware is back up and verified.
            wipeDevice -> {
                pendingFactoryResetAfterUpdate = true
                startNormalUpdate(currentState, release)
            }

            else -> startNormalUpdate(currentState, release)
        }
    }

    /** Upgrades the bootloader over BLE with the Ready state's offer, then puts back the offer's release. */
    fun startBleBootloaderUpgrade() {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        val offer = currentState.bleBootloaderUpgrade ?: return
        val release = offer.reinstall
        resetPostUpdateFactoryResetForNewAttempt()
        bootloaderFault.value = null
        trackUpdateStart(currentState, release.id, wipeDevice = false)
        beginFlashAttempt(currentState, FlashMethod.NrfDfuBootloader, release.id, channel = release.releaseType)
        startNormalUpdate(currentState, release, recoveryChannel = release.releaseType) { authorization ->
            firmwareUpdateManager.upgradeBootloaderOverBle(
                release = release,
                hardware = currentState.deviceHardware,
                address = currentState.address,
                bootloader = offer.asset,
                updateState = { state.value = it },
                authorization = authorization,
            )
        }
    }

    private fun startNormalUpdate(
        currentState: FirmwareUpdateState.Ready,
        release: FirmwareRelease,
        recoveryChannel: FirmwareReleaseType = selectedReleaseType.value,
        runUpdate: suspend (FirmwareUpdateAuthorization?) -> FirmwareArtifact? = { authorization ->
            firmwareUpdateManager.startUpdate(
                release = release,
                hardware = currentState.deviceHardware,
                address = currentState.address,
                updateState = { state.value = it },
                authorization = authorization,
            )
        },
    ) {
        originalDeviceAddress = radioPrefs.devAddr.value
        expectedFirmwareVersion = release.reportedVersion()
        viewModelScope.launch {
            if (!checkBatteryLevel()) return@launch
            launchUpdateJob(mapError = currentState::withBootloaderAdvice) { authorization ->
                // Persist a recovery record before flashing so a stranded bootloader (interrupted upload, app closed,
                // missed reconnect) can be re-flashed later while disconnected.
                runPersistedRecord = maybeRecordRecovery(currentState, recoveryChannel)
                runUpdate(authorization)
            }
        }
    }

    /**
     * Runs [runUpdate] as the update job, then carries on from the state the handler ended in: verify a flashed device,
     * wait at a USB save, or show the error.
     *
     * @param mapError Rewrites a handler's error, for flows whose guidance differs (recovery).
     * @param strandedBefore True when the device was already in its bootloader before this run, so an error that wrote
     *   nothing still leaves it stranded and its recovery record must stay.
     */
    @Suppress("SuspendFunSwallowedCancellation") // cancellation resets the UI state, then is rethrown
    private fun launchUpdateJob(
        mapError: (FirmwareUpdateState.Error) -> FirmwareUpdateState.Error = { it },
        strandedBefore: Boolean = false,
        runUpdate: suspend (FirmwareUpdateAuthorization?) -> FirmwareArtifact?,
    ) {
        updateJob?.cancel()
        runStrandedBefore = strandedBefore
        runPersistedRecord = false
        errorOnceVerified = null
        updateJob = viewModelScope.launch {
            var authorization: FirmwareUpdateAuthorization? = null
            val failed = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_failed))
            val endFailed: suspend (FirmwareUpdateState.Error) -> Unit = {
                endFailedUpdate(mapError(it), strandedBefore, authorization)
            }
            try {
                authorization =
                    originalDeviceAddress?.takeUnless(::isSerialInterfaceAddress)?.let {
                        radioController.beginFirmwareUpdate(it)
                    }
                tempFirmwareFile = runUpdate(authorization)
                when (val finalState = state.value) {
                    is FirmwareUpdateState.Success ->
                        verifyUpdateResult(originalDeviceAddress, finalState.wasLowSpeedTransfer, authorization)

                    // The USB path pauses for the user to pick a save location; saveDfuFile() resumes it.
                    is FirmwareUpdateState.AwaitingFileSave -> Unit

                    is FirmwareUpdateState.Error ->
                        if (finalState.firmwareReinstalled) {
                            verifyThenShow(finalState, authorization)
                        } else {
                            endFailed(finalState)
                        }

                    else -> {
                        Logger.w { "Firmware update returned without terminal state: $finalState" }
                        endFailed(failed)
                    }
                }
            } catch (e: CancellationException) {
                Logger.w(e) { "Firmware update cancelled" }
                // A run that a newer one replaced must not touch the shared state or the newer run's record.
                val self = coroutineContext[Job]
                if (updateJob === self) {
                    if (!strandedBefore && runPersistedRecord && state.value is FirmwareUpdateState.Downloading) {
                        withContext(NonCancellable) { retireRecoveryRecord() }
                    }
                    // Retiring the record suspends, so ownership is checked again before the shared-state writes.
                    if (updateJob === self) {
                        state.value = FirmwareUpdateState.Idle
                        checkForUpdates()
                    }
                }
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "Firmware update failed" }
                endFailed(failed)
            }
        }
    }

    /**
     * Shows [error] and drops the update's files. A device that was never written to, and was running its application
     * before ([strandedBefore] false), boots it as before, so its recovery record is retired and the radio is bound to
     * it again.
     */
    private suspend fun endFailedUpdate(
        error: FirmwareUpdateState.Error,
        strandedBefore: Boolean,
        authorization: FirmwareUpdateAuthorization?,
    ) {
        val errorWithResetOutcome = error.copy(factoryResetNotApplied = consumePostUpdateFactoryResetOnFailure())
        state.value = errorWithResetOutcome
        tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
        if (!errorWithResetOutcome.nothingWritten || strandedBefore) return
        // Only a record this run wrote is its own to retire; another device's record stays.
        if (runPersistedRecord) retireRecoveryRecord()
        originalDeviceAddress?.let { target ->
            if (!radioController.restoreAfterFirmwareUpdate(target, authorization, refreshGattCache = false)) {
                Logger.w { "Post-update cleanup left a newer radio selection in place" }
            }
        }
    }

    /**
     * The firmware was put back and only the bootloader check failed: verify the device like a completed update, which
     * retires the recovery record and binds the radio again, then show [error]. A device that does not come back stays
     * at [FirmwareUpdateState.VerificationFailed] with its record.
     */
    private suspend fun verifyThenShow(error: FirmwareUpdateState.Error, authorization: FirmwareUpdateAuthorization?) {
        tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
        currentCoroutineContext().ensureActive()
        errorOnceVerified = error
        verifyUpdateResult(originalDeviceAddress, authorization = authorization)
    }

    private suspend fun retireRecoveryRecord() {
        pendingRecovery = null
        firmwareRecoveryDataSource.clear()
    }

    /** Waits again for a flashed device to come back after [FirmwareUpdateState.VerificationFailed]. */
    fun retryVerification() {
        if (state.value !is FirmwareUpdateState.VerificationFailed) return
        updateJob?.cancel()
        updateJob = viewModelScope.launch { verifyUpdateResult(originalDeviceAddress) }
    }

    /**
     * Persist a [PendingFirmwareRecovery] for the current BLE nRF-DFU update, so an interrupted flash that strands the
     * device in bootloader mode can be recovered later. Scoped to BLE + non-ESP32 + a re-fetchable release channel
     * (STABLE/ALPHA/NIGHTLY); ESP32 OTA and local-file flashes are intentionally not recoverable in this flow. A
     * NIGHTLY record re-asserts the hidden-features unlock on recovery (see [enterRecoveryModeOrError]).
     *
     * @return True when a record was persisted.
     */
    private suspend fun maybeRecordRecovery(
        state: FirmwareUpdateState.Ready,
        type: FirmwareReleaseType = selectedReleaseType.value,
    ): Boolean {
        val recoverable =
            state.updateMethod is FirmwareUpdateMethod.Ble &&
                !state.deviceHardware.isEsp32Arc &&
                type != FirmwareReleaseType.LOCAL
        val fullAddress = radioPrefs.devAddr.value
        val pioEnv = nodeRepository.myNodeInfo.value?.pioEnv
        if (!recoverable || fullAddress == null || pioEnv == null) return false
        firmwareRecoveryDataSource.set(
            PendingFirmwareRecovery(
                fullAddress = fullAddress,
                hwModel = state.deviceHardware.hwModel,
                pioEnv = pioEnv,
                releaseType = type.name,
                deviceName = radioPrefs.devName.value ?: state.deviceHardware.displayName,
            ),
        )
        return true
    }

    /**
     * Re-flash a device stranded in bootloader mode. Routes straight to BLE DFU (the device is disconnected, so the
     * connection-type dispatch can't run) and reuses the same verify/cleanup tail as a normal update.
     */
    private fun startRecoveryUpdate(currentState: FirmwareUpdateState.Ready, release: FirmwareRelease) {
        originalDeviceAddress = pendingRecovery?.fullAddress
        expectedFirmwareVersion = release.reportedVersion()
        // A failed BLE re-flash of a stranded device points at USB serial-DFU recovery instead of the low-level
        // error; an error that wrote nothing keeps its own message.
        launchUpdateJob(
            mapError = {
                if (it.nothingWritten && !it.rawFailure) {
                    it
                } else {
                    FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_recovery_ble_usb))
                }
            },
            strandedBefore = true,
        ) { authorization ->
            firmwareUpdateManager.recoverDfuDevice(
                release = release,
                hardware = currentState.deviceHardware,
                address = currentState.address,
                updateState = { state.value = it },
                authorization = authorization,
            )
        }
    }

    // ── USB maintenance (factory erase / bootloader upgrade) ────────────────────────────────────────
    // Factory erase has no standalone entry point: it is reached through startUpdate(wipeDevice = true)
    // on the USB path, so a wipe always ends with this release installed.

    fun startBootloaderUpgrade() {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        val release = currentState.release ?: return
        beginFlashAttempt(currentState, FlashMethod.NrfBootloader, release.id)
        startUsbMaintenance(UsbMaintenanceRequest.BootloaderUpgrade)
    }

    @Suppress("ReturnCount") // preconditions; each missing one must abort before the device is rebooted
    private fun startUsbMaintenance(request: UsbMaintenanceRequest) {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        val release = currentState.release ?: return

        // Defence in depth: the screen already disables a refused erase and hides an unmapped bootloader upgrade,
        // but never reboot a device into DFU for a request the gate would not have offered — that costs the user a
        // pointless reboot cycle before the write-time check in chooseMaintenanceImage refuses it anyway.
        val gate = currentState.maintenance
        // A hidden gate carries no refusal (show=false, eraseRefusal=null), so the per-request checks below
        // would sail past it — refuse outright before anything can reboot the device.
        if (!gate.show) {
            state.value =
                FirmwareUpdateState.Error(usbMaintenanceRefusalMessage(UsbMaintenanceRefusal.UnsupportedArchitecture))
            return
        }
        when (request) {
            UsbMaintenanceRequest.FactoryErase ->
                gate.eraseRefusal?.let {
                    state.value = FirmwareUpdateState.Error(usbMaintenanceRefusalMessage(it))
                    return
                }

            UsbMaintenanceRequest.BootloaderUpgrade ->
                if (!gate.showBootloaderUpgrade) {
                    state.value =
                        FirmwareUpdateState.Error(usbMaintenanceRefusalMessage(UsbMaintenanceRefusal.UnknownBoardId))
                    return
                }
        }

        originalDeviceAddress = radioPrefs.devAddr.value
        expectedFirmwareVersion = release.reportedVersion()
        maintenanceHardware = currentState.deviceHardware
        destructiveWriteDone = false
        // A maintenance run is a new flow: it owns no record, whatever an earlier run left in these flags.
        runStrandedBefore = false
        runPersistedRecord = false
        resetPostUpdateFactoryResetForNewAttempt()
        bootloaderFault.value = null

        viewModelScope.launch {
            // Battery check comes first: an abort here has touched nothing, and acquiring before it would leak
            // the lock (nothing on this path releases it), suppressing transport recovery until the screen closes.
            if (!checkBatteryLevel()) return@launch
            // Held until the sequence finishes or fails. Without it the environmental-recovery listeners restart
            // the radio transport mid-sequence and bind it to the erase firmware's bare CDC port.
            maintenanceLease = radioOperationLock.acquire(RadioOperation.FirmwareMaintenance)
            updateJob?.cancel()
            updateJob = viewModelScope.launch {
                try {
                    pendingUsbPasses =
                        performUsbMaintenance(
                            request = request,
                            release = release,
                            hardware = currentState.deviceHardware,
                            radioController = radioController,
                            nodeRepository = nodeRepository,
                            updateState = { state.value = it },
                            retrieveUsbFirmware = firmwareRetriever::retrieveUsbFirmware,
                        )
                    // The firmware image is the last pass, so it is also what must be cleaned up if the flow dies.
                    tempFirmwareFile =
                        pendingUsbPasses.filterIsInstance<UsbFileSavePass.Prepared>().lastOrNull()?.artifact
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    Logger.e(e) { "USB maintenance preparation failed" }
                    state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_failed))
                } finally {
                    // Preparation that produced no passes never reached the device; hand the transport back.
                    if (pendingUsbPasses.isEmpty()) releaseMaintenanceLease()
                }
            }
        }
    }

    /** Writes the pending USB pass to the drive the user picked: the next maintenance pass, or a plain update. */
    fun writeToVolume(treeUri: CommonUri) {
        val currentState = state.value as? FirmwareUpdateState.AwaitingFileSave ?: return
        if (pendingUsbPasses.isEmpty()) writeFirmwareToVolume(currentState, treeUri) else writeMaintenancePass(treeUri)
    }

    /**
     * The plain single-pass USB update, written through [UsbPassWriter] so the drive is vetted and its `INFO_UF2.TXT`
     * read before anything is copied. Nothing destructive has happened yet, so a refused drive re-offers the pick.
     */
    @Suppress("ReturnCount") // preconditions guarding a write to the device
    private fun writeFirmwareToVolume(currentState: FirmwareUpdateState.AwaitingFileSave, treeUri: CommonUri) {
        val artifact = currentState.uf2Artifact ?: return
        val hardware = deviceHardware.value ?: return
        val pass = UsbFileSavePass.Prepared(UsbFileSaveStep.Firmware, artifact, currentState.fileName ?: "firmware.uf2")
        retryFlashAttemptIfFinished()

        // Tracked so cancelUpdate() stops the write; the hold is released only once it has.
        maintenanceWriteJob = viewModelScope.launch {
            // The same hold saveDfuFile takes: the copy, the flash and the detach wait need the foreground service.
            radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
                try {
                    val result =
                        usbPassWriter(portsBefore = emptySet()).write(pass, treeUri, hardware) {
                            state.value = it
                        }
                    val failure = result.failureMessage()
                    if (failure != null) {
                        flashAttempt?.failed(failure.flashErrorClass())
                        state.value = currentState.copy(retryMessage = failure)
                        return@withOperation
                    }
                    verifyUpdateResult(originalDeviceAddress)
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    Logger.e(e) { "Writing the firmware to the update drive failed" }
                    state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_failed))
                } finally {
                    // A re-offered pick still needs the firmware; any other end, cancellation included, does not.
                    if (state.value !is FirmwareUpdateState.AwaitingFileSave) {
                        withContext(NonCancellable) {
                            tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
                        }
                    }
                }
            }
        }
    }

    /**
     * Resumes a maintenance sequence once the user has pointed at the device's UF2 volume.
     *
     * Distinct from [saveDfuFile] because the URI kinds differ: this takes a *tree* URI, which grants the sibling
     * access needed to read `INFO_UF2.TXT` and vet the volume before writing. Each pass re-picks, because the device
     * re-enumerates between passes and the previous grant no longer refers to the mounted volume.
     */
    @Suppress("ReturnCount") // preconditions guarding a destructive write
    fun writeMaintenancePass(treeUri: CommonUri) {
        val currentState = state.value as? FirmwareUpdateState.AwaitingFileSave ?: return
        val pass = pendingUsbPasses.firstOrNull() ?: return
        if (pass.step != currentState.step) return
        val hardware = maintenanceHardware ?: return
        retryFlashAttemptIfFinished(pass.step)

        if (pass.step == UsbFileSaveStep.BootloaderUpgrade) {
            reviewBootloaderPass(pass, treeUri)
        } else {
            launchPassWrite(pass, treeUri, hardware)
        }
    }

    /** Writes the reviewed bootloader upgrade to the drive the review read. */
    @Suppress("ReturnCount") // preconditions guarding a destructive write
    fun confirmBootloaderUpgrade() {
        if (state.value !is FirmwareUpdateState.ReviewingBootloader) return
        val pass = pendingUsbPasses.firstOrNull()?.takeIf { it.step == UsbFileSaveStep.BootloaderUpgrade } ?: return
        val treeUri = reviewedVolume ?: return
        val hardware = maintenanceHardware ?: return
        reviewedVolume = null
        launchPassWrite(pass, treeUri, hardware)
    }

    /** Moves on to reinstalling the firmware without writing the bootloader, so nothing destructive has happened. */
    fun skipBootloaderUpgrade() {
        if (state.value !is FirmwareUpdateState.ReviewingBootloader) return
        val pass = pendingUsbPasses.firstOrNull()?.takeIf { it.step == UsbFileSaveStep.BootloaderUpgrade } ?: return
        reviewedVolume = null
        // The bootloader install is abandoned; what follows only reinstalls the firmware.
        flashAttempt?.let {
            it.cancelled()
            flashAttempt = it.next(FlashMethod.Uf2)
        }
        viewModelScope.launch { advancePastPass(pass, written = false) }
    }

    @Suppress("SuspendFunSwallowedCancellation") // cancellation hands the device back, then is rethrown
    private fun reviewBootloaderPass(pass: UsbFileSavePass, treeUri: CommonUri) {
        maintenanceWriteJob = viewModelScope.launch {
            try {
                when (val review = usbPassWriter(portsBefore = emptySet()).review(treeUri)) {
                    is BootloaderReview.Refused -> reofferOrFail(pass, usbMaintenanceRefusalMessage(review.reason))

                    is BootloaderReview.Ready -> {
                        flashAttempt?.addDetail(KEY_BOOTLOADER_VERSION, review.versions.available)
                        reviewedVolume = treeUri
                        state.value = FirmwareUpdateState.ReviewingBootloader(review.versions)
                    }
                }
            } catch (e: CancellationException) {
                endMaintenanceSequence()
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.w(e) { "Reading the bootloader drive failed" }
                reofferOrFail(pass, UiText.Resource(Res.string.firmware_update_failed))
            }
        }
    }

    @Suppress("SuspendFunSwallowedCancellation") // cancellation hands the device back, then is rethrown
    private fun launchPassWrite(pass: UsbFileSavePass, treeUri: CommonUri, hardware: DeviceHardware) {
        maintenanceWriteJob = viewModelScope.launch {
            try {
                // Capture the ports present before the write so the erase image's port can be told from
                // pre-existing
                // ones.
                val portsBefore = usbManager.serialPortKeys()
                val result = usbPassWriter(portsBefore).write(pass, treeUri, hardware) { state.value = it }
                handlePassResult(pass, result)
            } catch (e: CancellationException) {
                // The write has stopped, so the device can be handed back. Doing this here rather than in
                // cancelUpdate() is the point: the sequence keeps the radio until the write actually ends.
                endMaintenanceSequence()
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Logger.e(e) { "Writing ${pass.step} failed" }
                reofferOrFail(pass, UiText.Resource(Res.string.firmware_update_failed))
            }
        }
    }

    private suspend fun handlePassResult(pass: UsbFileSavePass, result: UsbPassResult) {
        val failure = result.failureMessage()
        if (failure == null) advancePastPass(pass) else reofferOrFail(pass, failure)
    }

    private suspend fun advancePastPass(pass: UsbFileSavePass, written: Boolean = true) {
        if (written && pass.step.isDestructive) destructiveWriteDone = true
        pendingUsbPasses = pendingUsbPasses.drop(1)

        val next = pendingUsbPasses.firstOrNull()
        if (next == null) {
            // Sequence complete: hand the device back before verifying, so the normal reconnect can run.
            releaseMaintenanceLease()
            maintenanceHardware = null
            verifyUpdateResult(originalDeviceAddress)
            tempFirmwareFile = cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
        } else {
            state.value = next.toAwaitingFileSave()
        }
    }

    /**
     * Re-offers the same pass with an explanation, or fails outright when nothing destructive has happened yet.
     *
     * Once an erase or bootloader image has been written the device may have no application (a bootloader-driven erase
     * keeps it, the SoftDevice sketch and OTAFIX do not), so dropping the user on an error screen is the worst
     * available outcome — the flow keeps offering the pass until it succeeds or they leave deliberately.
     */
    private fun reofferOrFail(pass: UsbFileSavePass, message: UiText) {
        if (destructiveWriteDone) {
            // Still mid-sequence — hold the lock, the user is being asked to retry this pass.
            flashAttempt?.failed(message.flashErrorClass())
            state.value = pass.toAwaitingFileSave(retryMessage = message)
        } else {
            releaseMaintenanceLease()
            state.value = FirmwareUpdateState.Error(message)
        }
    }

    private fun usbPassWriter(portsBefore: Set<String>) = UsbPassWriter(
        fileHandler = fileHandler,
        maintenanceUf2Repository = maintenanceUf2Repository,
        retrieveMaintenanceUf2 = { asset, onProgress ->
            firmwareRetriever.retrieveMaintenanceUf2(asset, onProgress)
        },
        awaitDeviceDetach = { timeout ->
            withTimeoutOrNull(timeout) { usbManager.deviceDetachFlow().first() } != null
        },
        unblockCdc = { wait, hold -> usbManager.unblockCdcPort(portsBefore, wait, hold) },
        onVolumeRead = ::onUpdateVolumeRead,
        onImageChosen = { flashAttempt?.addDetail(KEY_UF2_FILE, it.fileName) },
    )

    private fun onUpdateVolumeRead(volume: MaintenanceVolume) {
        flashAttempt?.addDetail(KEY_BOARD_ID, volume.boardId)
        latchBootloaderFault(volume)
        bootloaderFault.value?.let { flashAttempt?.addDetail(KEY_BOOTLOADER_FAULT, it.toString()) }
    }

    private fun latchBootloaderFault(volume: MaintenanceVolume) {
        val fault = volume.lastFault ?: return
        if (bootloaderFault.value != null) return
        bootloaderFault.value = fault
        Logger.w { "Bootloader ${volume.bootloaderVersion} on ${volume.boardId} reported Last-Fault: $fault" }
    }

    fun saveDfuFile(uri: CommonUri) {
        val currentState = state.value as? FirmwareUpdateState.AwaitingFileSave ?: return
        // A maintenance pass carries no artifact — it goes through writeMaintenancePass with a tree URI instead.
        val firmwareArtifact = currentState.uf2Artifact ?: return

        // Tracked so cancelUpdate() stops the copy and the detach wait instead of letting them overwrite Idle.
        maintenanceWriteJob = viewModelScope.launch {
            // The plain single-pass USB write happens here, not in FirmwareUpdateManager.startUpdate — that returned
            // at AwaitingFileSave so the UI could open the file picker, releasing its lease. Without a hold of its own
            // the copy, the flash and the detach wait run with no foreground service and no wake lock.
            radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
                try {
                    state.value =
                        FirmwareUpdateState.Processing(
                            ProgressState(UiText.Resource(Res.string.firmware_update_copying)),
                            FirmwareUpdateStage.Sending,
                        )
                    fileHandler.copyToUri(firmwareArtifact, uri)

                    state.value =
                        FirmwareUpdateState.Processing(
                            ProgressState(UiText.Resource(Res.string.firmware_update_flashing)),
                            FirmwareUpdateStage.Restarting,
                        )
                    withTimeoutOrNull(DEVICE_DETACH_TIMEOUT) { usbManager.deviceDetachFlow().first() }
                        ?: Logger.w { "Timed out waiting for device to detach, assuming success" }

                    // All writes are done once the device detached. Release before verifying: for serial,
                    // verification relies on the radio's link reopening, which is exactly what the lock
                    // suppresses. (The release in finally is a no-op then.)
                    releaseMaintenanceLease()
                    verifyUpdateResult(originalDeviceAddress)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.e(e) { "Error saving DFU file" }
                    state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_failed))
                } finally {
                    cleanupTemporaryFiles(fileHandler, tempFirmwareFile)
                    // This is also the terminal pass of a USB maintenance sequence when the FromVolume leg has already
                    // completed: the Prepared firmware artifact is saved through this pre-existing single-pass path
                    // rather than writeMaintenancePass/advancePastPass, so releasing here is the only place that
                    // sequence's lock gets freed. A no-op for a plain single-pass update, which never acquires the
                    // lock.
                    releaseMaintenanceLease()
                    pendingUsbPasses = emptyList()
                    maintenanceHardware = null
                }
            }
        }
    }

    fun prepareLocalFirmwareFile(uri: CommonUri) {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        clearPendingLocalFirmwareFile()
        prepareJob = viewModelScope.launch {
            try {
                val fileName = safeCatching {
                    fileHandler.getDisplayName(uri)?.takeIf { it.isNotBlank() }
                }
                    .getOrElse { e ->
                        Logger.w(e) { "Failed to resolve local firmware filename" }
                        null
                    }

                // State may have changed during the suspend call (e.g. cancelUpdate, checkForUpdates).
                // Do not write errors or reopen the confirmation dialog for a stale selection.
                when {
                    state.value != currentState -> Unit

                    fileName == null ->
                        state.value =
                            FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_filename_unavailable))

                    else -> {
                        val resolution = resolveLocalFirmwareFile(uri, fileName, currentState)
                        if (state.value != currentState) {
                            cleanupResolvedLocalFirmwareFile(resolution)
                        } else {
                            applyLocalFirmwareResolution(resolution, currentState)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "Error preparing local firmware file" }
                if (state.value == currentState) {
                    state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_failed))
                }
            }
        }
    }

    fun confirmLocalFirmwareFile() {
        val pendingSelection = pendingLocalFirmwareFile.value ?: return
        val pendingArtifact = pendingLocalFirmwareArtifact
        pendingLocalFirmwareFile.value = null
        pendingLocalFirmwareArtifact = null
        // The pairing mode can turn No PIN while the confirmation is open.
        val currentState = (state.value as? FirmwareUpdateState.Ready)?.takeUnless { it.blePairingNeedsPin }
        if (currentState != null) {
            val validation = validatePendingLocalFirmwareFile(pendingSelection, currentState)
            if (validation is LocalFirmwareFileValidation.Invalid) {
                state.value =
                    FirmwareUpdateState.Error(
                        localFirmwareValidationError(validation.reason, pendingSelection.fileName, currentState),
                    )
                cleanupPendingLocalFirmwareArtifact(pendingArtifact)
            } else {
                startUpdateFromFile(pendingSelection.uri, pendingArtifact)
            }
        } else {
            cleanupPendingLocalFirmwareArtifact(pendingArtifact)
        }
    }

    fun dismissLocalFirmwareFile() {
        clearPendingLocalFirmwareFile()
    }

    private suspend fun resolveLocalFirmwareFile(
        uri: CommonUri,
        fileName: String,
        state: FirmwareUpdateState.Ready,
    ): LocalFirmwareResolution {
        val validation = validateLocalFirmwareFileName(fileName, state.deviceHardware, state.updateMethod)
        return when (validation) {
            LocalFirmwareFileValidation.Valid -> LocalFirmwareResolution.Resolved(uri = uri, fileName = fileName)

            is LocalFirmwareFileValidation.Invalid ->
                if (shouldTryLocalFirmwareBundle(fileName, validation.reason)) {
                    resolveLocalFirmwareBundle(uri, fileName, state, validation.reason)
                } else {
                    LocalFirmwareResolution.Invalid(reason = validation.reason, fileName = fileName)
                }
        }
    }

    private suspend fun resolveLocalFirmwareBundle(
        uri: CommonUri,
        fileName: String,
        state: FirmwareUpdateState.Ready,
        fallbackReason: LocalFirmwareFileValidationReason,
    ): LocalFirmwareResolution {
        val payloadExtension = localFirmwarePayloadExtension(state.deviceHardware, state.updateMethod)
        return if (payloadExtension == null) {
            LocalFirmwareResolution.Invalid(reason = fallbackReason, fileName = fileName)
        } else {
            val extractingState =
                FirmwareUpdateState.Processing(
                    ProgressState(UiText.Resource(Res.string.firmware_update_extracting)),
                    FirmwareUpdateStage.CheckingFile,
                    beforeConfirmation = true,
                )
            this.state.value = extractingState
            try {
                val extractedArtifact = extractLocalFirmwareArchive(uri, fileName, state, payloadExtension)
                if (extractedArtifact == null) {
                    LocalFirmwareResolution.Invalid(
                        reason = LocalFirmwareFileValidationReason.MissingArchiveFirmware,
                        fileName = fileName,
                    )
                } else {
                    validateExtractedLocalFirmware(extractedArtifact, fileName, state)
                }
            } finally {
                if (this.state.value == extractingState) {
                    this.state.value = state
                }
            }
        }
    }

    private suspend fun extractLocalFirmwareArchive(
        uri: CommonUri,
        fileName: String,
        state: FirmwareUpdateState.Ready,
        payloadExtension: String,
    ): FirmwareArtifact? {
        val preferredFilenames =
            preferredLocalFirmwareArchiveFilenames(fileName, state.deviceHardware, state.updateMethod)
        for (preferredFilename in preferredFilenames) {
            safeCatching { fileHandler.extractFirmware(uri, state.deviceHardware, payloadExtension, preferredFilename) }
                .onFailure { e -> Logger.w(e) { "Failed to extract preferred local firmware $preferredFilename" } }
                .getOrNull()
                ?.let {
                    return it
                }
        }
        return safeCatching { fileHandler.extractFirmware(uri, state.deviceHardware, payloadExtension) }
            .getOrElse { e ->
                Logger.w(e) { "Failed to extract local firmware archive" }
                null
            }
    }

    private fun validateExtractedLocalFirmware(
        extractedArtifact: FirmwareArtifact,
        fallbackFileName: String,
        state: FirmwareUpdateState.Ready,
    ): LocalFirmwareResolution {
        val extractedFileName = extractedArtifact.fileName
        val extractedValidation =
            extractedFileName?.let { validateLocalFirmwareFileName(it, state.deviceHardware, state.updateMethod) }
                ?: LocalFirmwareFileValidation.Invalid(LocalFirmwareFileValidationReason.MissingArchiveFirmware)
        return if (extractedValidation == LocalFirmwareFileValidation.Valid && extractedFileName != null) {
            LocalFirmwareResolution.Resolved(
                uri = extractedArtifact.uri,
                fileName = extractedFileName,
                temporaryArtifact = extractedArtifact.takeIf { it.isTemporary },
            )
        } else {
            cleanupPendingLocalFirmwareArtifact(extractedArtifact)
            LocalFirmwareResolution.Invalid(
                reason = (extractedValidation as LocalFirmwareFileValidation.Invalid).reason,
                fileName = extractedFileName ?: fallbackFileName,
            )
        }
    }

    private fun applyLocalFirmwareResolution(resolution: LocalFirmwareResolution, state: FirmwareUpdateState.Ready) {
        when (resolution) {
            is LocalFirmwareResolution.Invalid ->
                this.state.value =
                    FirmwareUpdateState.Error(
                        localFirmwareValidationError(resolution.reason, resolution.fileName, state),
                    )

            is LocalFirmwareResolution.Resolved -> {
                pendingLocalFirmwareArtifact = resolution.temporaryArtifact
                pendingLocalFirmwareFile.value =
                    PendingLocalFirmwareFile(
                        uri = resolution.uri,
                        fileName = resolution.fileName,
                        deviceName = state.deviceHardware.displayName,
                        platformioTarget = state.deviceHardware.effectiveTarget,
                        updateMethod = state.updateMethod,
                        address = state.address,
                    )
            }
        }
    }

    private fun cleanupResolvedLocalFirmwareFile(resolution: LocalFirmwareResolution) {
        if (resolution is LocalFirmwareResolution.Resolved) {
            cleanupPendingLocalFirmwareArtifact(resolution.temporaryArtifact)
        }
    }

    private fun clearPendingLocalFirmwareFile() {
        prepareJob?.cancel()
        prepareJob = null
        val artifact = pendingLocalFirmwareArtifact
        pendingLocalFirmwareFile.value = null
        pendingLocalFirmwareArtifact = null
        cleanupPendingLocalFirmwareArtifact(artifact)
    }

    private fun cleanupPendingLocalFirmwareArtifact(artifact: FirmwareArtifact?) {
        artifact
            ?.takeIf { it.isTemporary }
            ?.let {
                viewModelScope.launch {
                    safeCatching { fileHandler.deleteFile(it) }
                        .onFailure { e -> Logger.w(e) { "Failed to cleanup pending local firmware file" } }
                }
            }
    }

    private fun startUpdateFromFile(uri: CommonUri, pendingArtifact: FirmwareArtifact? = null) {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        // Local-file installs never wipe; drop any opt-in and reset outcome left over from an earlier attempt.
        resetPostUpdateFactoryResetForNewAttempt()
        bootloaderFault.value = null
        if (currentState.updateMethod is FirmwareUpdateMethod.Ble && !isValidBluetoothAddress(currentState.address)) {
            state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_no_device))
            cleanupPendingLocalFirmwareArtifact(pendingArtifact)
            return
        }
        trackUpdateStart(currentState, LOCAL_RELEASE_ID)
        beginFlashAttempt(currentState, currentState.flashMethod(), releaseId = null, FirmwareReleaseType.LOCAL)
        originalDeviceAddress = radioPrefs.devAddr.value
        expectedFirmwareVersion = null

        viewModelScope.launch {
            if (!checkBatteryLevel()) {
                cleanupPendingLocalFirmwareArtifact(pendingArtifact)
                return@launch
            }
            launchUpdateJob(mapError = currentState::withBootloaderAdvice) { authorization ->
                // Owned before the handler runs, so a throw still cleans it up.
                tempFirmwareFile = pendingArtifact
                val updateArtifact =
                    firmwareUpdateManager.startUpdate(
                        release = FirmwareRelease(id = LOCAL_RELEASE_ID, zipUrl = "", releaseNotes = ""),
                        hardware = currentState.deviceHardware,
                        address = currentState.address,
                        updateState = { state.value = it },
                        firmwareUri = uri,
                        authorization = authorization,
                    )
                val kept = updateArtifact?.takeIf { it.isTemporary } ?: pendingArtifact
                // The handler made its own temp copy (e.g. ESP32 importFromUri), so the extracted bundle goes.
                if (pendingArtifact != null && pendingArtifact != kept) {
                    cleanupTemporaryFiles(fileHandler, pendingArtifact)
                }
                kept
            }
        }
    }

    private fun localFirmwareValidationError(
        reason: LocalFirmwareFileValidationReason,
        fileName: String,
        state: FirmwareUpdateState.Ready,
    ): UiText = when (reason) {
        LocalFirmwareFileValidationReason.MissingArchiveFirmware ->
            UiText.Resource(
                Res.string.firmware_update_archive_missing_target,
                fileName,
                state.deviceHardware.displayName,
                state.deviceHardware.effectiveTarget,
            )

        LocalFirmwareFileValidationReason.MissingTarget ->
            UiText.Resource(Res.string.firmware_update_missing_target)

        LocalFirmwareFileValidationReason.UnsupportedUpdateMethod ->
            UiText.Resource(Res.string.firmware_update_unsupported_update_method)

        LocalFirmwareFileValidationReason.RequiresOtaZip ->
            UiText.Resource(Res.string.firmware_update_requires_ota_zip, state.deviceHardware.displayName)

        LocalFirmwareFileValidationReason.RequiresBin ->
            UiText.Resource(Res.string.firmware_update_requires_bin, state.deviceHardware.displayName)

        LocalFirmwareFileValidationReason.RequiresUf2 ->
            UiText.Resource(Res.string.firmware_update_requires_uf2, state.deviceHardware.displayName)

        LocalFirmwareFileValidationReason.ConfirmationContextChanged ->
            UiText.Resource(Res.string.firmware_update_context_changed)

        LocalFirmwareFileValidationReason.TargetMismatch ->
            UiText.Resource(
                Res.string.firmware_update_invalid_local_file_detail,
                fileName,
                state.deviceHardware.displayName,
                state.deviceHardware.effectiveTarget,
            )
    }

    fun dismissBootloaderWarningForCurrentDevice() {
        val currentState = state.value as? FirmwareUpdateState.Ready ?: return
        viewModelScope.launch {
            bootloaderWarningDataSource.dismiss(currentState.address)
            state.value = currentState.copy(showBootloaderWarning = false)
        }
    }

    /** Ends the USB maintenance hold. Idempotent — several failure paths call it. */
    private fun releaseMaintenanceLease() {
        radioOperationLock.release(maintenanceLease)
        maintenanceLease = null
    }

    private fun resetPostUpdateFactoryResetForNewAttempt() {
        pendingFactoryResetAfterUpdate = false
        postUpdateFactoryResetOutcome = null
        errorOnceVerified = null
        verificationAttempt++
    }

    /** Consumes a still-armed wipe opt-in into a reported refusal so no later path can dispatch it. */
    private fun consumePostUpdateFactoryResetOnFailure(): Boolean {
        if (pendingFactoryResetAfterUpdate) {
            pendingFactoryResetAfterUpdate = false
            postUpdateFactoryResetOutcome = PostUpdateFactoryResetResult.NotApplied
        }
        return postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.NotApplied
    }

    private fun isCurrentVerification(attempt: Long): Boolean = attempt == verificationAttempt

    private fun verificationFailedState(restoreRefused: Boolean = false) = FirmwareUpdateState.VerificationFailed(
        restoreRefused = restoreRefused,
        factoryResetNotApplied = postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.NotApplied,
    )

    /**
     * Verifies the update, holding the radio operation for the whole wait.
     *
     * The device reboots into the new firmware here and the app waits for it to come back — over USB that is a ~20s
     * re-enumeration. It is the most fragile stretch of an update and it runs after the flash returns, so without its
     * own hold the process would lose the foreground service and wake lock exactly when the device is mid-reboot.
     */
    private suspend fun verifyUpdateResult(
        address: String?,
        wasLowSpeedTransfer: Boolean = false,
        authorization: FirmwareUpdateAuthorization? = null,
    ) {
        val attempt = ++verificationAttempt
        val pendingError = errorOnceVerified
        // Consume the wipe opt-in into a per-update outcome: whatever this verification concludes, it must never leak
        // into a later update flow or be silently re-armed by a retry, and a reset that never dispatched must remain
        // visible as not applied when verification succeeds later.
        val factoryResetAfterVerify = pendingFactoryResetAfterUpdate
        pendingFactoryResetAfterUpdate = false
        if (factoryResetAfterVerify) {
            postUpdateFactoryResetOutcome = PostUpdateFactoryResetResult.NotApplied
        }
        radioOperationLock.withOperation(RadioOperation.FirmwareUpdate) {
            if (!isCurrentVerification(attempt)) return@withOperation
            state.value = FirmwareUpdateState.Verifying
            if (address != null && !restoreSelectionAfterFlash(address, authorization)) {
                Logger.w {
                    "Post-update: the restore was refused, leaving the live selection in place; verification skipped"
                }
                if (!isCurrentVerification(attempt)) return@withOperation
                state.value = verificationFailedState(restoreRefused = true)
                return@withOperation
            }
            performUpdateVerification(attempt, address, wasLowSpeedTransfer, factoryResetAfterVerify, pendingError)
        }
    }

    /**
     * Restores the selection the firmware manager released for the flash under the controller's switch mutex. The
     * BLE/TCP arm and reselect run without cancellation so a cancel during verification cannot leave the radio
     * deselected; the serial (USB) preflight and reconnect are cancellable and are not retried on cancellation. A newer
     * live selection is left untouched and no refresh is armed for it. Returns false when the target was not selected.
     */
    private suspend fun restoreSelectionAfterFlash(
        address: String?,
        authorization: FirmwareUpdateAuthorization?,
    ): Boolean {
        if (address == null) return true
        return if (isSerialInterfaceAddress(address)) {
            restoreSerialSelectionAfterFlash(address, authorization)
        } else {
            restoreWirelessSelectionAfterFlash(address, authorization)
        }
    }

    /**
     * The serial (USB) post-flash reconnect. Unlike the BLE/TCP restore, this preflight and reconnect are cancellable:
     * a cancellation is not turned into a restore (see [restoreSelectionAfterFlash]).
     */
    private suspend fun restoreSerialSelectionAfterFlash(
        address: String,
        authorization: FirmwareUpdateAuthorization?,
    ): Boolean {
        Logger.i { "Post-update: preflighting the USB permission grant for ${address.anonymize}" }
        // The reboot gave the device a new USB identity, and Android scopes permission grants to the
        // identity, so the link cannot reopen the port without a fresh grant. Ask now, while the user is
        // still watching, then reconnect at once: the device is enumerated and the grant is held, so the
        // one-shot setDeviceAddress cannot land in the enumeration gap the bare-USB path avoids.
        if (!usbManager.ensureSerialPermission(USB_REATTACH_PERMISSION_WAIT)) {
            Logger.w { "Post-update USB permission preflight did not complete; relying on auto-recovery" }
            return true
        }
        Logger.i { "Post-update: USB permission confirmed, reconnecting explicitly to ${address.anonymize}" }
        return radioController.restoreAfterFirmwareUpdate(address, authorization, refreshGattCache = false)
    }

    /** The BLE/TCP post-flash reconnect; the only part of the restore that runs without cancellation. */
    private suspend fun restoreWirelessSelectionAfterFlash(
        address: String,
        authorization: FirmwareUpdateAuthorization?,
    ): Boolean = withContext(NonCancellable) {
        Logger.i { "Post-update: Requesting MeshService to reconnect to ${address.anonymize}" }
        // GATT cache invalidation is only needed for BLE reconnects — the device
        // reboots into a different GATT profile on the same MAC address. TCP/USB
        // don't have this problem, and leaving a stale BLE-only request around
        // could trigger an unnecessary refresh on a later BLE connection.
        radioController.restoreAfterFirmwareUpdate(
            address,
            authorization,
            refreshGattCache = isBluetoothInterfaceAddress(address),
        )
    }

    private data class VerifiedNode(val session: RadioSessionContext, val nodeNum: Int, val firmwareVersion: String?)

    /** The verified flashed session, or a terminal loss of the selected radio while waiting for it. */
    private sealed interface VerifiedWait {
        data class Verified(val node: VerifiedNode) : VerifiedWait

        data object Lost : VerifiedWait
    }

    private data class VerifiedAdmission(val verified: VerifiedNode, val ownership: RadioOwnership)

    private suspend fun performUpdateVerification(
        attempt: Long,
        address: String?,
        wasLowSpeedTransfer: Boolean,
        factoryResetAfterVerify: Boolean,
        pendingError: FirmwareUpdateState.Error?,
    ) {
        if (!isCurrentVerification(attempt)) return
        if (address == null) {
            Logger.w { "Post-update verification skipped: no target radio address" }
            state.value = verificationFailedState()
            return
        }
        performVerifiedUpdateCompletion(attempt, address, wasLowSpeedTransfer, factoryResetAfterVerify, pendingError)
    }

    /** Verifies the flashed node, binds the app to it, and reports the verified outcome or a refused reset. */
    private suspend fun performVerifiedUpdateCompletion(
        attempt: Long,
        address: String,
        wasLowSpeedTransfer: Boolean,
        factoryResetAfterVerify: Boolean,
        pendingError: FirmwareUpdateState.Error?,
    ) {
        val expected = expectedFirmwareVersion
        var admission: VerifiedAdmission? = null
        var selectionLost = false
        try {
            withTimeoutOrNull(if (wasLowSpeedTransfer) SLOW_BOOTLOADER_VERIFY_TIMEOUT else VERIFY_TIMEOUT) {
                var step = awaitVerifiedSession(address, expected)
                // Lock acquisition and the session ownership check share the single verification deadline. A
                // same-address replacement in the settle-to-admit gap loops back to reacquire and re-verify it.
                while (step is VerifiedWait.Verified && admission == null) {
                    val ownership = radioController.admitRadioOwnership(address, step.node.session.generation)
                    if (ownership != null) {
                        admission = VerifiedAdmission(step.node, ownership)
                    } else {
                        step = awaitVerifiedSession(address, expected)
                    }
                }
                selectionLost = step is VerifiedWait.Lost && admission == null
            }
            val admitted = admission
            when {
                admitted != null ->
                    completeVerifiedUpdate(
                        attempt,
                        admitted,
                        wasLowSpeedTransfer,
                        factoryResetAfterVerify,
                        pendingError,
                    )

                isCurrentVerification(attempt) -> {
                    Logger.w {
                        "Post-update verification did not confirm ${address.anonymize()} (expected=$expected, " +
                            "reported=${nodeRepository.myNodeInfo.value?.firmwareVersion})"
                    }
                    // A selection lost during the wait or the admission shows the selection instruction, not the
                    // timeout text: the deadline did not expire, the flashed radio is simply no longer the selected
                    // one. A genuine deadline expiry keeps the timeout message.
                    state.value = verificationFailedState(restoreRefused = selectionLost)
                }
            }
        } finally {
            // Covers timeout/cancellation discarding the timeout result after lease capture and cleanup failures.
            admission?.ownership?.release()
        }
    }

    /** Cleans up the verified session's recovery record, reports a refused reset, or completes the update. */
    private suspend fun completeVerifiedUpdate(
        attempt: Long,
        admitted: VerifiedAdmission,
        wasLowSpeedTransfer: Boolean,
        factoryResetAfterVerify: Boolean,
        pendingError: FirmwareUpdateState.Error?,
    ) {
        // External cancellation between admission and the first cleanup step must not start completion.
        currentCoroutineContext().ensureActive()
        if (!isCurrentVerification(attempt)) return
        // Recovery completion, node-DB clearing and the opted-in reset all use the verified session's fresh
        // handshake identity, never a DB-backed cached node number that may belong to a previous session.
        val verified = admitted.verified
        val nodeNum = verified.nodeNum
        verified.firmwareVersion?.let { currentFirmwareVersion.value = it }
        pendingRecovery = null
        firmwareRecoveryDataSource.clear()
        if (!isCurrentVerification(attempt)) return
        if (pendingError != null) {
            // A failed bootloader check after the firmware was put back is verified only to clear its recovery
            // record and bind the radio. The failed update must never dispatch the opted-in factory reset or clear
            // the node database, and its failure screen reports that the reset was not applied.
            state.value =
                pendingError.copy(
                    factoryResetNotApplied = postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.NotApplied,
                )
            if (isCurrentVerification(attempt)) errorOnceVerified = null
        } else {
            if (!factoryResetAfterVerify || dispatchPostUpdateFactoryReset(attempt, verified.session, nodeNum)) {
                state.value =
                    FirmwareUpdateState.Success(
                        wasLowSpeedTransfer,
                        deviceWasWiped = postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.Wiped,
                        verified = true,
                        factoryResetNotApplied =
                        postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.NotApplied,
                        factoryResetUnconfirmed =
                        postUpdateFactoryResetOutcome == PostUpdateFactoryResetResult.Unconfirmed,
                    )
            }
        }
    }

    private suspend fun dispatchPostUpdateFactoryReset(
        attempt: Long,
        session: RadioSessionContext,
        nodeNum: Int,
    ): Boolean {
        if (!isCurrentVerification(attempt)) return false
        // Consume the permission into an unconfirmed outcome before the dispatch so cancellation or a link loss during
        // the reset can never lead a later attempt to dispatch it again.
        postUpdateFactoryResetOutcome = PostUpdateFactoryResetResult.Unconfirmed
        val result = sendPostUpdateFactoryReset(session, nodeNum)
        if (isCurrentVerification(attempt)) postUpdateFactoryResetOutcome = result
        return isCurrentVerification(attempt)
    }

    /**
     * Waits out one flashed session's post-update handshake, returning the verified session or [VerifiedWait.Lost] when
     * the selection changes away from the flashed radio before verification completes. A dropped or replaced
     * same-address session resumes from [awaitConnectedTarget] inside the caller's single verification deadline; only a
     * selection change is terminal.
     */
    private suspend fun awaitVerifiedSession(address: String, expected: String?): VerifiedWait {
        var attempt: TargetWait = TargetWait.Reacquire
        while (attempt is TargetWait.Reacquire) {
            attempt = awaitSessionAttempt(address, expected)
        }
        return when (val value = (attempt as? TargetWait.Ready)?.value) {
            is VerifiedNode -> VerifiedWait.Verified(value)
            else -> VerifiedWait.Lost
        }
    }

    /** One settle attempt for a connected flashed session; [TargetWait.Reacquire] re-runs the whole attempt. */
    @Suppress("ReturnCount")
    private suspend fun awaitSessionAttempt(address: String, expected: String?): TargetWait {
        val connected = awaitConnectedTarget(address)
        val session =
            when (connected) {
                is TargetWait.Ready -> connected.value as RadioSessionContext
                TargetWait.Lost -> return TargetWait.Lost
                else -> return TargetWait.Reacquire
            }

        // A reconnect alone can be the old firmware still running; wait for a fresh handshake report for this exact
        // session and release, never a cached node row from the previous session.
        val identityWait =
            awaitTargetNode(address, session, nodeManager.connectionIdentity) { identity ->
                identity != null &&
                    identity.sessionGeneration == session.generation &&
                    identity.address == address &&
                    identity.nodeNum != 0 &&
                    (expected == null || identity.firmwareVersion == expected)
            }
        val identity =
            when (identityWait) {
                is TargetWait.Ready -> identityWait.value as? ConnectionIdentity ?: return TargetWait.Reacquire
                TargetWait.Lost -> return TargetWait.Lost
                else -> return TargetWait.Reacquire
            }
        // The fresh report's node number must also be the local node installed in both repository views; a cached
        // replacement identity with a matching version alone never verifies or supplies the reset target.
        val ourNode = awaitTargetNode(address, session, nodeRepository.ourNodeInfo) { it?.num == identity.nodeNum }
        if (ourNode == TargetWait.Lost) return TargetWait.Lost
        if (ourNode !is TargetWait.Ready) return TargetWait.Reacquire
        val localNode =
            awaitTargetNode(address, session, nodeRepository.myNodeInfo) {
                it?.myNodeNum == identity.nodeNum
            }
        return when {
            localNode == TargetWait.Lost -> TargetWait.Lost

            localNode !is TargetWait.Ready -> TargetWait.Reacquire

            else ->
                when (val settled = awaitTargetOwnedFor(address, session, VERIFY_DELAY)) {
                    TargetWait.Lost -> TargetWait.Lost

                    is TargetWait.Ready ->
                        TargetWait.Ready(VerifiedNode(session, identity.nodeNum, identity.firmwareVersion))

                    else -> TargetWait.Reacquire
                }
        }
    }

    /** Waits for [target] to be the selected radio and its session to be connected; loses on selection change. */
    private suspend fun awaitConnectedTarget(target: String): TargetWait = combine(
        radioController.connectionState,
        radioController.currentDeviceAddressFlow,
        radioController.activeSession,
    ) { state, selected, session ->
        when {
            selected != target -> TargetWait.Lost

            state is ConnectionState.Connected && session != null && session.address == target ->
                TargetWait.Ready(session)

            else -> TargetWait.Waiting
        }
    }
        .first { it != TargetWait.Waiting }

    /**
     * Waits for an [source] value while [target]'s [session] still owns the selection; loses on a selection change and
     * reacquires when the same-address session drops or is replaced.
     */
    private suspend fun <T> awaitTargetNode(
        target: String,
        session: RadioSessionContext,
        source: Flow<T>,
        accept: (T) -> Boolean,
    ): TargetWait = combine(
        source,
        radioController.connectionState,
        radioController.currentDeviceAddressFlow,
        radioController.activeSession,
    ) { value, state, selected, active ->
        when {
            selected != target -> TargetWait.Lost
            active != session || state !is ConnectionState.Connected -> TargetWait.Reacquire
            accept(value) -> TargetWait.Ready(value)
            else -> TargetWait.Waiting
        }
    }
        .first { it != TargetWait.Waiting }

    /**
     * Returns [TargetWait.Ready] when [target]'s [session] stays selected and connected for [duration],
     * [TargetWait.Lost] when the selection changes, and [TargetWait.Reacquire] when the session drops or is replaced.
     */
    private suspend fun awaitTargetOwnedFor(
        target: String,
        session: RadioSessionContext,
        duration: kotlin.time.Duration,
    ): TargetWait = withTimeoutOrNull(duration) {
        combine(
            radioController.currentDeviceAddressFlow,
            radioController.activeSession,
            radioController.connectionState,
        ) { selected, active, state ->
            when {
                selected != target -> TargetWait.Lost
                active != session || state !is ConnectionState.Connected -> TargetWait.Reacquire
                else -> TargetWait.Waiting
            }
        }
            .first { it != TargetWait.Waiting }
    } ?: TargetWait.Ready()

    /**
     * Outcome of the opted-in post-update factory reset.
     *
     * [Wiped] means the reset was sent and the local node database was cleared. [NotApplied] means the reset was
     * refused or rejected without being applied. [Unconfirmed] means the dispatch or local cleanup could not be
     * confirmed, so neither a wipe nor a refusal is claimed.
     */
    private enum class PostUpdateFactoryResetResult {
        Wiped,
        NotApplied,
        Unconfirmed,
    }

    /**
     * Sends the factory reset the user opted into alongside a BLE/WiFi update, once the updated firmware is verified.
     * It runs outside the verification deadline under the caller's device-switch ownership lease, so the deadline can
     * never cancel a started reset and a user cancellation still can.
     *
     * @return the dispatch and local-clear outcome; only [PostUpdateFactoryResetResult.Wiped] claims a wipe in the
     *   Success state, [PostUpdateFactoryResetResult.NotApplied] reports a requested reset that was not applied, and
     *   [PostUpdateFactoryResetResult.Unconfirmed] leaves both claims unset.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    private suspend fun sendPostUpdateFactoryReset(
        session: RadioSessionContext,
        nodeNum: Int?,
    ): PostUpdateFactoryResetResult {
        if (nodeNum == null) {
            Logger.w { "Post-update factory reset skipped: local node number unknown after reconnect" }
            return PostUpdateFactoryResetResult.NotApplied
        }
        // The reset reboots the device and drops the transport; mark it expected before the dispatch so
        // the UI shows "restarting" instead of a surprise disconnect (same treatment as the settings
        // reset). A dispatch that did not apply the reset reboots nothing, so its window closes again
        // and a later disconnect still reads as one.
        val restartWindow = nodeRestartTracker.expectRestart()
        val result =
            try {
                radioController.factoryResetOn(session, nodeNum)
            } catch (e: CancellationException) {
                // The dispatch may already have reached the device, so its reboot can still follow; leave
                // the window open over it.
                throw e
            } catch (e: Exception) {
                Logger.e(e) { "Post-update factory reset failed" }
                return PostUpdateFactoryResetResult.Unconfirmed
            }
        if (result == AdminResult.Timeout) {
            Logger.w { "Post-update factory reset outcome unconfirmed: $result" }
            return PostUpdateFactoryResetResult.Unconfirmed
        }
        if (result !is AdminResult.Success) {
            Logger.w { "Post-update factory reset was not applied: $result" }
            restartWindow.cancel()
            return PostUpdateFactoryResetResult.NotApplied
        }
        // The reset was dispatched, so the reboot's disconnect stays expected even if the clear below
        // fails.
        return try {
            // The phone-side node DB describes a configuration that no longer exists.
            nodeRepository.clearNodeDB()
            PostUpdateFactoryResetResult.Wiped
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(e) { "Post-update factory reset cleared the radio but not the local node database" }
            PostUpdateFactoryResetResult.Unconfirmed
        }
    }

    private fun checkBatteryLevel(): Boolean {
        val node = nodeRepository.ourNodeInfo.value ?: return true
        val level = node.batteryLevel ?: 1
        val isBatteryLow = level in 1..MIN_BATTERY_LEVEL

        if (isBatteryLow) {
            state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_battery_low, level))
        }
        return !isBatteryLow
    }

    private suspend fun getDeviceHardware(ourNode: MyNodeInfo): DeviceHardware? {
        val nodeInfo = nodeRepository.ourNodeInfo.value
        val hwModelInt = nodeInfo?.user?.hw_model?.value
        val target = ourNode.pioEnv

        return if (hwModelInt != null) {
            deviceHardwareRepository.getDeviceHardwareByModel(hwModelInt, target).getOrElse {
                clearDeviceMetadata()
                state.value =
                    FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_unknown_hardware, hwModelInt))
                null
            }
        } else {
            clearDeviceMetadata()
            state.value = FirmwareUpdateState.Error(UiText.Resource(Res.string.firmware_update_node_info_missing))
            null
        }
    }

    private fun clearDeviceMetadata() {
        selectedRelease.value = null
        deviceHardware.value = null
        currentFirmwareVersion.value = null
    }
}

private sealed interface TargetWait {
    data object Waiting : TargetWait

    /** The selection moved away from the target; verification is terminal. */
    data object Lost : TargetWait

    /** The same-address session dropped or was replaced; reacquire it inside the same verification timeout. */
    data object Reacquire : TargetWait

    data class Ready(val value: Any? = null) : TargetWait
}

private sealed interface LocalFirmwareResolution {
    data class Resolved(val uri: CommonUri, val fileName: String, val temporaryArtifact: FirmwareArtifact? = null) :
        LocalFirmwareResolution

    data class Invalid(val reason: LocalFirmwareFileValidationReason, val fileName: String) : LocalFirmwareResolution
}

private val REPORTED_VERSION = Regex("""\d+\.\d+\.\d+\.[0-9a-f]+""")

/**
 * The `firmware_version` a device reports once it runs this release (`v2.8.2.d5f1619` reports `2.8.2.d5f1619`), or null
 * when the id has no such form and verification cannot check it.
 */
internal fun FirmwareRelease.reportedVersion(): String? = id.removePrefix("v").takeIf { REPORTED_VERSION.matches(it) }

private fun shouldTryLocalFirmwareBundle(fileName: String, reason: LocalFirmwareFileValidationReason): Boolean {
    val normalizedFileName = fileName.substringAfterLast('/').substringAfterLast('\\').lowercase()
    return normalizedFileName.endsWith(".zip") &&
        when (reason) {
            LocalFirmwareFileValidationReason.RequiresOtaZip,
            LocalFirmwareFileValidationReason.RequiresBin,
            LocalFirmwareFileValidationReason.RequiresUf2,
            -> true

            LocalFirmwareFileValidationReason.MissingArchiveFirmware,
            LocalFirmwareFileValidationReason.MissingTarget,
            LocalFirmwareFileValidationReason.TargetMismatch,
            LocalFirmwareFileValidationReason.ConfirmationContextChanged,
            LocalFirmwareFileValidationReason.UnsupportedUpdateMethod,
            -> false
        }
}

/** Why a USB pass did not write, for the re-offered pick; `null` when it did. */
private fun UsbPassResult.failureMessage(): UiText? = when (this) {
    UsbPassResult.Written -> null
    is UsbPassResult.Refused -> usbMaintenanceRefusalMessage(reason)
    UsbPassResult.ImageDownloadFailed -> UiText.Resource(Res.string.firmware_update_retrieval_failed)
    UsbPassResult.CopyFailed -> UiText.Resource(Res.string.firmware_maintenance_copy_failed)
    UsbPassResult.WriteDidNotLand -> UiText.Resource(Res.string.firmware_maintenance_wrong_destination)
    UsbPassResult.CdcUnblockFailed -> UiText.Resource(Res.string.firmware_maintenance_cdc_unblock_failed)
}

private suspend fun cleanupTemporaryFiles(
    fileHandler: FirmwareFileHandler,
    tempFirmwareFile: FirmwareArtifact?,
): FirmwareArtifact? {
    safeCatching { tempFirmwareFile?.takeIf { it.isTemporary }?.let { fileHandler.deleteFile(it) } }
        .onFailure { e -> Logger.w(e) { "Failed to cleanup temp files" } }
    return null
}

private fun isValidBluetoothAddress(address: String?): Boolean =
    address != null && BLUETOOTH_ADDRESS_REGEX.matches(address)

private fun isBluetoothInterfaceAddress(address: String): Boolean =
    DeviceAddress.parse(address)?.interfaceId == InterfaceId.BLUETOOTH

private fun isSerialInterfaceAddress(address: String): Boolean =
    DeviceAddress.parse(address)?.interfaceId == InterfaceId.SERIAL

private fun FirmwareReleaseRepository.getReleaseFlow(type: FirmwareReleaseType): Flow<FirmwareRelease?> = when (type) {
    FirmwareReleaseType.STABLE -> stableRelease
    FirmwareReleaseType.ALPHA -> alphaRelease
    FirmwareReleaseType.NIGHTLY -> nightlyRelease
    FirmwareReleaseType.LOCAL -> flowOf(null)
}

/** The transport mechanism used to deliver firmware to the device, determined by the active radio connection. */
sealed class FirmwareUpdateMethod(val description: StringResource) {
    data object Usb : FirmwareUpdateMethod(Res.string.firmware_update_method_usb)

    data object Ble : FirmwareUpdateMethod(Res.string.firmware_update_method_ble)

    data object Wifi : FirmwareUpdateMethod(Res.string.firmware_update_method_wifi)

    data object Unknown : FirmwareUpdateMethod(Res.string.unknown)
}

private data class ReleaseInputs(
    val release: FirmwareRelease?,
    val bootloaderVersion: Int,
    val reinstall: FirmwareRelease?,
    val blePairingNeedsPin: Boolean,
)
