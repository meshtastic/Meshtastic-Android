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
package org.meshtastic.feature.connections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import co.touchlab.kermit.Severity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.ble.BleDevice
import org.meshtastic.core.ble.BleScanStartException
import org.meshtastic.core.ble.BleScanStartFailureReason
import org.meshtastic.core.ble.BleScanner
import org.meshtastic.core.ble.MeshtasticBleConstants
import org.meshtastic.core.ble.NordicDfu
import org.meshtastic.core.ble.addressOnlyBleDevice
import org.meshtastic.core.common.state.LaunchOptions
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.datastore.model.PendingFirmwareRecovery
import org.meshtastic.core.datastore.model.RecentAddress
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.util.anonymize
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.bluetooth_scan_start_failed
import org.meshtastic.core.resources.bluetooth_scan_too_frequent
import org.meshtastic.core.resources.getPluralStringSuspend
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.ui.viewmodel.safeLaunch
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.connections.data.PendingFirmwareRecoverySource
import org.meshtastic.feature.connections.data.RecentAddressesSource
import org.meshtastic.feature.connections.domain.usecase.UsbScanner
import org.meshtastic.feature.connections.model.DeviceListEntry
import org.meshtastic.feature.connections.model.DiscoveredDevices
import org.meshtastic.feature.connections.model.GetDiscoveredDevicesUseCase
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.HandshakeProgress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal val BLE_SCAN_START_FAILURE_RETRY_COOLDOWN = 15.seconds

internal val STRANDED_BOOTLOADER_SCAN_TIMEOUT = 15.seconds

private val STRANDED_BOOTLOADER_SCAN_COOLDOWN = 60.seconds

private const val BLE_SCAN_START_FAILURE_MESSAGE_FALLBACK =
    "Bluetooth scan couldn't start. Try again, or toggle Bluetooth if the problem continues."

/**
 * How long to block scan restarts after a scan-start failure.
 *
 * A cooldown only helps where retrying too soon is itself the problem — Android's scan-start quota, or a registration
 * failure that needs time to settle. [BleScanStartFailureReason.BluetoothDisabled],
 * [BleScanStartFailureReason.LocationServicesDisabled] and [BleScanStartFailureReason.MissingScanPermission] instead
 * clear the moment the user flips a system toggle or answers a permission dialog, so holding the scan button dead for
 * 15s after they have fixed it would just look broken.
 *
 * MissingScanPermission sat on the wrong side of that line and defeated the whole in-context grant flow: a tap on Scan
 * armed the cooldown, the user granted the permission seconds later, and the scan they had just asked for was refused
 * by our own rate limiter with nothing on screen to say so.
 */
private fun effectiveBleScanRetryCooldown(reason: BleScanStartFailureReason, retryAfter: Duration?): Duration =
    when (reason) {
        BleScanStartFailureReason.BluetoothDisabled,
        BleScanStartFailureReason.LocationServicesDisabled,
        BleScanStartFailureReason.MissingScanPermission,
        -> retryAfter ?: Duration.ZERO

        BleScanStartFailureReason.ApplicationRegistrationFailed,
        BleScanStartFailureReason.ScanningTooFrequently,
        ->
            maxOf(BLE_SCAN_START_FAILURE_RETRY_COOLDOWN, retryAfter ?: Duration.ZERO)
    }

/**
 * Last-resort English copy used only when compose-resources cannot resolve the translated string.
 *
 * Kept in step with the `bluetooth_scan_*` resources so the degraded path still names the actual problem instead of
 * falling back to generic "scan couldn't start" advice for every reason.
 */
private fun untranslatedScanStartFailureMessage(reason: BleScanStartFailureReason, retryCooldownSeconds: Long): String =
    when (reason) {
        BleScanStartFailureReason.ScanningTooFrequently -> {
            val unit = if (retryCooldownSeconds == 1L) "second" else "seconds"
            "Bluetooth scan limit reached. Try again in $retryCooldownSeconds $unit."
        }

        BleScanStartFailureReason.BluetoothDisabled -> "Bluetooth is off. Turn it on to scan for nearby devices."

        BleScanStartFailureReason.LocationServicesDisabled ->
            "Location services are off. Turn them on to scan for nearby devices."

        BleScanStartFailureReason.ApplicationRegistrationFailed,
        BleScanStartFailureReason.MissingScanPermission,
        -> BLE_SCAN_START_FAILURE_MESSAGE_FALLBACK
    }

private fun isBleAddress(address: String?): Boolean =
    address?.firstOrNull().let { it == InterfaceId.BLUETOOTH.id || it == '!' }

private fun BleDevice.meaningfulName(): String? = name?.takeIf { it.isNotBlank() }

private data class RetainedNameBleDevice(private val delegate: BleDevice, override val name: String) :
    BleDevice by delegate {
    override fun toString(): String =
        "RetainedNameBleDevice(name=${name.anonymize}, address=${delegate.address.anonymize})"
}

private fun BleDevice.withRetainedName(retainedName: String?): BleDevice =
    if (retainedName == null || name == retainedName) this else RetainedNameBleDevice(this, retainedName)

private fun Duration.roundedUpWholeSeconds(): Long {
    val completeSeconds = inWholeSeconds
    return completeSeconds + if (this > completeSeconds.seconds) 1 else 0
}

/**
 * Platform-neutral ViewModel that drives the Connections screen: device discovery (BLE/USB/TCP), scan state, current
 * selection, and connection-progress chatter.
 *
 * Subclassed per-platform (see `AndroidScannerViewModel`, `JvmScannerViewModel`) to plug in platform-specific bonding /
 * permission flows.
 */
@Suppress("LongParameterList", "TooManyFunctions")
open class ScannerViewModel(
    protected val serviceRepository: ServiceRepository,
    private val radioController: RadioController,
    private val radioInterfaceService: RadioInterfaceService,
    private val radioPrefs: RadioPrefs,
    private val recentAddressesDataSource: RecentAddressesSource,
    getDiscoveredDevicesUseCase: GetDiscoveredDevicesUseCase,
    networkRepository: NetworkRepository,
    private val dispatchers: CoroutineDispatchers,
    private val uiPrefs: UiPrefs,
    private val firmwareRecoveryDataSource: PendingFirmwareRecoverySource,
    private val launchOptions: LaunchOptions,
    private val bleScanner: BleScanner? = null,
    /** False on hardware with no Bluetooth LE: the BLE pane is hidden and never selected or scanned. */
    private val bluetoothSupportedProvider: () -> Boolean = { true },
    /** False on hardware with no USB host: the USB pane is hidden and never selected. */
    private val usbSupportedProvider: () -> Boolean = { true },
    /** False where the transport factory cannot open TCP: the Network pane is hidden and no address is saved. */
    val networkSupported: Boolean = true,
    /** False where nothing can discover a radio on the network, as in a browser: the Network pane offers no scan. */
    val networkScanSupported: Boolean = true,
    /** Set where a USB device must be requested explicitly, as with Web Serial. */
    private val usbScanner: UsbScanner? = null,
) : ViewModel() {

    val bluetoothSupported: Boolean by lazy(bluetoothSupportedProvider)

    val usbSupported: Boolean by lazy(usbSupportedProvider)

    /** The debug launch switch that applies a `connections` deep link without asking. */
    val skipDeepLinkConfirmation: Boolean
        get() = launchOptions.skipDeepLinkConfirmation

    /** A card naming which transports this platform lacks and where to find them, or null when it needs none. */
    open val unsupportedTransportNotice: StringResource? = null

    /** The transport panes this platform can use, in selector order. Empty when none can reach a radio. */
    val availableTransports: List<DeviceType> by lazy {
        DeviceType.entries.filter {
            when (it) {
                DeviceType.BLE -> bluetoothSupported
                DeviceType.TCP -> networkSupported
                DeviceType.USB -> usbSupported
            }
        }
    }

    // ── Mock / demo transport ─────────────────────────────────────────────────────────────────

    /**
     * Whether the Demo Mode entries belong in the device list. Observed rather than sampled once: in a release build
     * the gate opens mid-session, when the user performs the hidden-features gesture in Settings.
     */
    val showMockTransport: StateFlow<Boolean> = radioInterfaceService.mockTransportEnabled

    /**
     * Whether the replay demo entry should be offered alongside [showMockTransport]. The capture asset is a locally
     * generated artifact that no clean-checkout build carries, and without it replay silently degrades to the plain
     * mock — so the entry stays hidden rather than advertising behaviour it cannot deliver.
     */
    val showReplayTransport: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    // ── BLE scanning ──────────────────────────────────────────────────────────────────────────

    /** Whether a BLE scan is currently active. */
    val isBleScanning: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** User preference that controls whether BLE scanning auto-starts when the Connections screen opens. */
    val bleAutoScan: StateFlow<Boolean> = uiPrefs.bleAutoScan

    private val scannedBleDevices = MutableStateFlow<Map<String, BleDevice>>(emptyMap())
    private val discoveryOrder = MutableStateFlow<List<String>>(emptyList())
    private var scanJob: Job? = null
    private var strandedScanJob: Job? = null
    private var lastStrandedScan: TimeMark? = null
    private var scanStartFailureCooldownJob: Job? = null
    private val scanStartFailureCooldownActive = MutableStateFlow(false)
    private var scanStartFailureCooldownGeneration = 0

    // Generation counter that owns the `isBleScanning` flag's cleanup. The scan coroutine's `finally` block may run
    // asynchronously on the IO dispatcher after a stop+restart has already kicked off a new scan; without this guard
    // the old job's finally would reset the flag on the new scan's state. Bumped on each start and each stop so that
    // only the current generation's finally may clear the flag.
    private val scanGeneration = MutableStateFlow(0)

    // ── Network scanning (NSD gating) ─────────────────────────────────────────────────────────

    /**
     * Set when the platform refused a Bluetooth operation for lack of a permission the app believes it holds — the only
     * permission failure the Connections screen cannot infer from [PermissionStatus] alone.
     *
     * Everything else (never granted, denied, adapter off, location services off) is already visible as a live,
     * actionable card on that screen, so those paths deliberately raise no message at all: a modal that repeats what
     * the screen behind it already says, and offers no way to act on it, is an interruption rather than an aid.
     */
    val blePermissionRefusal: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** Records a platform-level permission refusal. Called from the transport-specific bond/connect paths. */
    protected fun reportBlePermissionRefusal() {
        blePermissionRefusal.value = true
    }

    /** Clears the refusal once the user has been given, and acted on, a recovery affordance. */
    fun clearBlePermissionRefusal() {
        blePermissionRefusal.value = false
    }

    /** Whether an NSD network scan is currently active. */
    val isNetworkScanning: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    /** User preference that controls whether NSD network scanning auto-starts when the Connections screen opens. */
    val networkAutoScan: StateFlow<Boolean> = uiPrefs.networkAutoScan

    /**
     * Resolved NSD services flow, gated by [isNetworkScanning]. When scanning is inactive, emits `emptyList()` so
     * `NsdManager.discoverServices()` is never triggered. Android 15+ shows a system consent dialog the first time
     * `resolvedList` is subscribed, so the gate ensures NSD only runs when the user explicitly requests it.
     */
    private val gatedResolvedList = isNetworkScanning.flatMapLatest { scanning ->
        if (scanning) networkRepository.resolvedList else flowOf(emptyList())
    }

    private val discoveredDevicesFlow: StateFlow<DiscoveredDevices> =
        combine(showMockTransport, showReplayTransport, ::Pair)
            .flatMapLatest { (showMock, showReplay) ->
                getDiscoveredDevicesUseCase.invoke(showMock, showReplay, gatedResolvedList)
            }
            .stateInWhileSubscribed(initialValue = DiscoveredDevices())

    init {
        // Sampled once, unlike [showMockTransport]: whether the replay capture ships is fixed when the build is
        // assembled, so there is nothing for it to react to.
        showReplayTransport.value = radioInterfaceService.isReplayTransportAvailable
        serviceRepository.connectionState
            .onEach { state ->
                if (state is ConnectionState.Connected) {
                    stopAllScans()
                    clearRecoveryIfConnectedDeviceReturned()
                }
            }
            .launchIn(viewModelScope)
        serviceRepository.connectionState
            // A radio stuck in its bootloader never connects, so the client keeps retrying or gives up.
            .map {
                it is ConnectionState.Disconnected || it is ConnectionState.Reconnecting || it is ConnectionState.Failed
            }
            .distinctUntilChanged()
            .onEach { disconnected -> if (disconnected) lookForStrandedBootloader() }
            .launchIn(viewModelScope)
        Logger.d { "ScannerViewModel created" }
    }

    override fun onCleared() {
        super.onCleared()
        stopBleScan()
        stopNetworkScan()
        Logger.d { "ScannerViewModel cleared" }
    }

    // ── Device lists for UI ──────────────────────────────────────────────────────────────────

    /**
     * BLE devices for the UI — restricted to those currently visible via an active scan.
     *
     * Previously bonded / system-paired peripherals that aren't advertising right now are intentionally excluded so the
     * list reflects what's actually nearby. The currently-selected device is the one exception: it's always kept so the
     * active connection stays visible (a connected radio stops advertising and would otherwise drop out).
     *
     * Sorted for stability to prevent "shifting" as advertisements arrive: bonded devices appear first (sorted by
     * name), followed by unbonded scanned devices in the order they were first discovered. RSSI updates are reflected
     * on the cards but do not trigger a re-sort.
     */
    val bleDevicesForUi: StateFlow<List<DeviceListEntry>> =
        combine(
            discoveredDevicesFlow,
            scannedBleDevices,
            discoveryOrder,
            radioInterfaceService.currentDeviceAddressFlow,
        ) { discovered, scannedMap, order, selectedAddress ->
            // Surface a bonded device only when it's currently visible via scan (advertising) or it's the selected
            // device — this hides stale system-bonded peripherals that aren't nearby.
            val bonded =
                discovered.bleDevices.filterIsInstance<DeviceListEntry.Ble>().filter {
                    it.address in scannedMap || it.fullAddress == selectedAddress
                }
            val bondedAddresses = bonded.mapTo(mutableSetOf()) { it.address }

            // Scanned-but-not-bonded devices are explicitly flagged unbonded so the UI routes through
            // requestBonding() — which on Android triggers createBond() for the pairing dialog before connecting.
            // Preserves discovery order to prevent items jumping around during the scan burst.
            val unbondedScanned =
                order
                    .filter { it !in bondedAddresses }
                    .mapNotNull { address ->
                        scannedMap[address]?.let { DeviceListEntry.Ble(device = it, bonded = false) }
                    }

            // For bonded devices, attach the latest scan RSSI (if we've seen an advertisement this session) so the
            // UI can show the signal indicator, but keep them sorted by name for stability. Keep the bonded name
            // when the advertisement carries none, without discarding the latest scan data.
            val bondedForUi =
                bonded
                    .map { entry ->
                        val scanned = scannedMap[entry.address]
                        if (scanned == null) {
                            entry
                        } else {
                            val scannedName = scanned.meaningfulName()
                            if (scanned.rssi != null) {
                                val retainedName = scannedName ?: entry.device.meaningfulName()
                                entry.copy(device = scanned.withRetainedName(retainedName))
                            } else if (scannedName != null) {
                                // Keep the bonded device's known signal and state; only the label changes.
                                entry.copy(device = entry.device.withRetainedName(scannedName))
                            } else {
                                entry
                            }
                        }
                    }
                    .sortedBy { it.name }

            bondedForUi + unbondedScanned
        }
            .flowOn(dispatchers.default)
            .distinctUntilChanged()
            .stateInWhileSubscribed(initialValue = emptyList())

    val usbDevicesForUi: StateFlow<List<DeviceListEntry>> =
        discoveredDevicesFlow.map { it.usbDevices }.distinctUntilChanged().stateInWhileSubscribed(emptyList())

    /** Demo Mode entries, listed under whichever transport pane is showing. */
    val virtualDevicesForUi: StateFlow<List<DeviceListEntry>> =
        discoveredDevicesFlow.map { it.virtualDevices }.distinctUntilChanged().stateInWhileSubscribed(emptyList())

    /** Discovered (NSD) TCP devices for the Connections device list, gated by the network-scan flag. */
    val discoveredTcpDevicesForUi: StateFlow<List<DeviceListEntry>> =
        discoveredDevicesFlow.map { it.discoveredTcpDevices }.distinctUntilChanged().stateInWhileSubscribed(emptyList())

    /** Recently-used TCP addresses for the Connections device list. */
    val recentTcpDevicesForUi: StateFlow<List<DeviceListEntry>> =
        discoveredDevicesFlow.map { it.recentTcpDevices }.distinctUntilChanged().stateInWhileSubscribed(emptyList())

    /**
     * A firmware update that didn't finish, leaving a device stranded in bootloader mode. Non-null drives the recovery
     * banner on the Connections screen, whose tap deep-links into the Firmware Update screen to re-flash the device.
     */
    val pendingRecovery: StateFlow<PendingFirmwareRecovery?> =
        firmwareRecoveryDataSource.pending.distinctUntilChanged().stateInWhileSubscribed(initialValue = null)

    // ── Current selection ────────────────────────────────────────────────────────────────────

    /**
     * The currently-selected device address, or `null` when nothing is selected. A BLE address on hardware without
     * Bluetooth LE, a serial address on hardware without USB host, or a TCP address where TCP cannot open, reads as
     * `null`: the radio service keeps it saved but it can never connect.
     */
    val selectedAddressFlow: StateFlow<String?> =
        // Eager so `.value` holds the masked address without a subscriber; decisions read currentSelectedAddress().
        radioInterfaceService.currentDeviceAddressFlow
            .map { it.takeUnless(::isUnsupportedAddress) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = radioInterfaceService.currentDeviceAddressFlow.value.takeUnless(::isUnsupportedAddress),
            )

    /** The service's address right now, masked like [selectedAddressFlow] but never behind a collector hop. */
    private fun currentSelectedAddress(): String? =
        radioInterfaceService.currentDeviceAddressFlow.value.takeUnless(::isUnsupportedAddress)

    private fun isUnsupportedAddress(address: String?): Boolean = (isBleAddress(address) && !bluetoothSupported) ||
        (address?.firstOrNull() == InterfaceId.SERIAL.id && !usbSupported) ||
        (isTcpAddress(address) && !networkSupported)

    private fun isTcpAddress(address: String?): Boolean = address?.firstOrNull() == InterfaceId.TCP.id

    /** The persisted device name from the last selection, for use as a UI fallback. */
    val persistedDeviceName: StateFlow<String?> = radioPrefs.devName

    /** Non-null variant of [selectedAddressFlow] that substitutes [NO_DEVICE_SELECTED] for `null`. */
    val selectedNotNullFlow: StateFlow<String> =
        selectedAddressFlow
            .map { it ?: NO_DEVICE_SELECTED }
            .stateInWhileSubscribed(initialValue = currentSelectedAddress() ?: NO_DEVICE_SELECTED)

    /** Link admission state owned by the radio service; gates Connect until startup has prepared the selected radio. */
    val linkAdmission: StateFlow<LinkAdmissionState> = radioInterfaceService.linkAdmission

    /** What the selected radio has sent in its running handshake, null outside one. */
    val handshakeProgress: StateFlow<HandshakeProgress?> =
        radioInterfaceService.handshakeProgress.stateInWhileSubscribed(initialValue = null)

    /** The active database's published ready address; a selection without it cannot admit a link. */
    val readyAddress: StateFlow<String?> = radioController.readyAddress

    // ── Active transport pane ────────────────────────────────────────────────────────────────

    /** The single transport pane currently rendered by the Connections screen. */
    val activeTransport: StateFlow<DeviceType> by lazy {
        // The unmasked address, so a restored serial address still resolves to Network rather than the BLE default.
        combine(
            uiPrefs.selectedConnectionTransport,
            radioInterfaceService.currentDeviceAddressFlow,
            ::resolveActiveTransport,
        )
            .distinctUntilChanged()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue =
                resolveActiveTransport(
                    uiPrefs.selectedConnectionTransport.value,
                    radioInterfaceService.currentDeviceAddressFlow.value,
                ),
            )
    }

    /** Selects one Connections transport pane and stops scans that cannot belong to that pane. */
    fun selectTransport(type: DeviceType) {
        if (type !in availableTransports) return
        when (type) {
            DeviceType.BLE -> stopNetworkScan()
            DeviceType.TCP -> stopBleScan()
            DeviceType.USB -> stopAllScans()
        }
        // Compared with the preference, not the pane: a fallback pane is shown without being persisted.
        if (uiPrefs.selectedConnectionTransport.value != type) uiPrefs.setSelectedConnectionTransport(type)
    }

    // ── Scan commands ────────────────────────────────────────────────────────────────────────

    /**
     * Starts BLE scanning. Enforces mutual exclusion (cancels any active network scan first). No-op if already scanning
     * or if [bleScanner] is null.
     *
     * The `finally` that clears [isBleScanning] is guarded by a generation counter so a stale cancellation from a prior
     * scan cannot reset the flag on this new scan's state.
     */
    fun startBleScan() {
        if (isBleScanning.value || bleScanner == null || !bluetoothSupported || scanStartFailureCooldownActive.value) {
            return
        }
        // Cancel the other scan first so only one flag is ever true. Both stop methods are idempotent.
        stopNetworkScan()

        isBleScanning.value = true
        // A scan that starts is evidence the last refusal is behind us. Cleared optimistically rather than on connect:
        // the failure handler below re-sets it if the platform refuses again, and leaving it set would park an error
        // card above a device list that is visibly working.
        blePermissionRefusal.value = false
        val generation = scanGeneration.value + 1
        scanGeneration.value = generation

        scanJob =
            safeLaunch(tag = "startBleScan") {
                try {
                    bleScanner
                        .scan(timeout = Duration.INFINITE, serviceUuid = MeshtasticBleConstants.SERVICE_UUID)
                        .flowOn(dispatchers.io)
                        .collect { device ->
                            scannedBleDevices.update { current ->
                                val existing = current[device.address]
                                // Keep the last meaningful name for this address while its scan entry exists, and
                                // carry the latest scan data. Take every new nonblank name immediately, even when
                                // RSSI is unchanged; otherwise keep the same instance to avoid unnecessary work.
                                val retainedName = device.meaningfulName() ?: existing?.meaningfulName()
                                if (
                                    existing != null &&
                                    existing.rssi == device.rssi &&
                                    existing.meaningfulName() == retainedName
                                ) {
                                    current
                                } else {
                                    current + (device.address to device.withRetainedName(retainedName))
                                }
                            }
                            if (device.address !in discoveryOrder.value) {
                                discoveryOrder.update { it + device.address }
                            }
                            // A chooser pick is the selection: connect now, while the browser still has the device.
                            // Use the retained name accepted into the post-update map while delegating to this device.
                            if (bleScanner.picksDevice) {
                                val retainedName = scannedBleDevices.value[device.address]?.meaningfulName()
                                val selected = device.withRetainedName(retainedName)
                                onSelected(DeviceListEntry.Ble(device = selected, bonded = false))
                            }
                        }
                } catch (ex: BleScanStartException) {
                    handleBleScanStartFailure(ex, generation)
                } finally {
                    if (scanGeneration.value == generation) {
                        isBleScanning.value = false
                        scanJob = null
                    }
                }
            }
    }

    /**
     * Whether discovering a new USB/serial device needs an explicit request action (e.g. a button) rather than passive
     * scanning alone — true only on web (Web Serial's `requestPort()` picker), false everywhere else.
     */
    val usbNeedsExplicitDeviceRequest: Boolean
        get() = usbScanner?.needsExplicitDeviceRequest() == true

    /**
     * Triggers the platform's explicit USB/serial device-request flow, listing every serial port when [showAll], and
     * connects to the port picked, as a Bluetooth chooser pick does. No-op where [usbNeedsExplicitDeviceRequest] is
     * false. Must be called from the same event-handler chain as a user gesture (e.g. a button's onClick) — see
     * [UsbScanner.requestNewDevice]'s KDoc.
     */
    fun requestUsbDevice(showAll: Boolean = false) {
        if (usbScanner?.needsExplicitDeviceRequest() != true) return
        safeLaunch(tag = "requestUsbDevice") { usbScanner.requestNewDevice(showAll)?.let(::onSelected) }
    }

    /**
     * Starts BLE scanning for screen-entry auto-scan only when no device is already selected. Manual scan toggles call
     * [startBleScan] directly so users can still discover/switch devices while connected.
     */
    fun startBleAutoScan() {
        if (activeTransport.value != DeviceType.BLE) return
        val selectedAddress = currentSelectedAddress()
        if (selectedAddress != null && selectedAddress != NO_DEVICE_SELECTED) return
        startBleScan()
    }

    /**
     * Cancels the active BLE scan and resets the scanning flag. Idempotent.
     *
     * Bumps [scanGeneration] so any in-flight `finally` from the cancelled job cannot reset `isBleScanning` after a
     * subsequent [startBleScan] has flipped it back to `true`.
     */
    fun stopBleScan() {
        scanJob?.cancel()
        scanJob = null
        scanGeneration.value = scanGeneration.value + 1
        isBleScanning.value = false
    }

    /**
     * Toggles BLE scanning. Persists the auto-scan preference only when the scan actually activates, and clears the
     * opposite [networkAutoScan] preference to keep persisted state consistent with the runtime mutual-exclusion
     * invariant.
     */
    fun toggleBleScan() {
        if (isBleScanning.value) {
            stopBleScan()
            uiPrefs.setBleAutoScan(false)
        } else {
            startBleScan()
            // Only persist enable-intent (and clear the opposite pref) if start actually worked — e.g. not
            // blocked by a null bleScanner.
            if (isBleScanning.value) {
                uiPrefs.setBleAutoScan(true)
                uiPrefs.setNetworkAutoScan(false)
            }
        }
    }

    private suspend fun handleBleScanStartFailure(exception: BleScanStartException, generation: Int) {
        if (scanGeneration.value != generation) return

        scanGeneration.value = generation + 1
        scanJob = null
        isBleScanning.value = false
        uiPrefs.setBleAutoScan(false)
        val retryCooldown = effectiveBleScanRetryCooldown(exception.reason, exception.retryAfter)
        if (retryCooldown > Duration.ZERO) startBleScanRetryCooldown(retryCooldown)

        Logger.w(exception) {
            "BLE scan could not start: ${exception.reason.androidCode} (${exception.reason.description})"
        }
        val retryCooldownSeconds = retryCooldown.roundedUpWholeSeconds()

        // The platform can refuse a scan the app believes it is permitted to run — a partial grant, or an OEM quirk —
        // and the Connections screen's permission card, driven by the app's own view of the grant, would not appear.
        if (exception.reason == BleScanStartFailureReason.MissingScanPermission) {
            blePermissionRefusal.value = true
        }

        val errorMessage = scanFailureMessageOrNull(exception.reason, retryCooldownSeconds) ?: return
        serviceRepository.setErrorMessage(text = errorMessage, severity = Severity.Warn)
    }

    /**
     * The message to raise for a scan-start failure, or `null` for the failures the Connections screen already renders
     * as live, actionable cards.
     *
     * Missing permission, Bluetooth off and location services off each have such a card, driven by system state the UI
     * observes directly. A modal for those would interrupt the user to restate what is on screen behind the dialog —
     * and, unlike the card, hand them no way to act on it. What remains is genuinely transient and has no card to fall
     * back on, so it still gets a message.
     */
    private suspend fun scanFailureMessageOrNull(
        reason: BleScanStartFailureReason,
        retryCooldownSeconds: Long,
    ): String? = when (reason) {
        BleScanStartFailureReason.MissingScanPermission,
        BleScanStartFailureReason.BluetoothDisabled,
        BleScanStartFailureReason.LocationServicesDisabled,
        -> null

        BleScanStartFailureReason.ApplicationRegistrationFailed ->
            safeCatchingAll { getStringSuspend(Res.string.bluetooth_scan_start_failed) }
                .getOrDefault(untranslatedScanStartFailureMessage(reason, retryCooldownSeconds))

        BleScanStartFailureReason.ScanningTooFrequently ->
            safeCatchingAll {
                getPluralStringSuspend(
                    Res.plurals.bluetooth_scan_too_frequent,
                    retryCooldownSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    retryCooldownSeconds,
                )
            }
                .getOrDefault(untranslatedScanStartFailureMessage(reason, retryCooldownSeconds))
    }

    private fun startBleScanRetryCooldown(cooldown: Duration) {
        val generation = ++scanStartFailureCooldownGeneration
        scanStartFailureCooldownActive.value = true
        scanStartFailureCooldownJob?.cancel()
        scanStartFailureCooldownJob = viewModelScope.launch {
            try {
                delay(cooldown)
            } finally {
                if (scanStartFailureCooldownGeneration == generation) {
                    scanStartFailureCooldownActive.value = false
                    scanStartFailureCooldownJob = null
                }
            }
        }
    }

    /**
     * Starts NSD network scanning. Enforces the same mutual-exclusion invariant as [startBleScan]; starting Network
     * cancels any active BLE scan first.
     */
    fun startNetworkScan() {
        if (isNetworkScanning.value || !networkSupported || !networkScanSupported) return
        // Cancel the other scan first so only one flag is ever true. Both stop methods are idempotent.
        stopBleScan()
        isNetworkScanning.value = true
    }

    /** Starts NSD scanning for screen-entry auto-scan only when the Network pane is active. */
    fun startNetworkAutoScan() {
        if (activeTransport.value != DeviceType.TCP) return
        val selectedAddress = currentSelectedAddress()
        if (selectedAddress != null && selectedAddress != NO_DEVICE_SELECTED) return
        startNetworkScan()
    }

    /** Cancels the active network scan and resets the scanning flag. Idempotent. */
    fun stopNetworkScan() {
        isNetworkScanning.value = false
    }

    /** Stops both BLE and network scans. Idempotent — safe to call when neither scan is active. */
    private fun stopAllScans() {
        strandedScanJob?.cancel()
        strandedScanJob = null
        stopBleScan()
        stopNetworkScan()
    }

    /**
     * Toggles network scanning. Persists the auto-scan preference only when the scan actually activates, and clears the
     * opposite [bleAutoScan] preference to keep persisted state consistent with the runtime mutual-exclusion invariant.
     */
    fun toggleNetworkScan() {
        if (isNetworkScanning.value) {
            stopNetworkScan()
            uiPrefs.setNetworkAutoScan(false)
        } else {
            startNetworkScan()
            // Only persist enable-intent (and clear the opposite pref) if start actually worked.
            if (isNetworkScanning.value) {
                uiPrefs.setNetworkAutoScan(true)
                uiPrefs.setBleAutoScan(false)
            }
        }
    }

    /**
     * Persists the user's intent to auto-scan the network on next screen entry without flipping the active scan flag.
     * Used by the Connections screen when it must defer the actual scan start until after the system permission grant
     * dialog resolves. When [enabled] is `true`, also clears [bleAutoScan] so persisted state mirrors the runtime
     * mutual-exclusion invariant (at most one of [bleAutoScan] / [networkAutoScan] may be true).
     */
    fun persistNetworkAutoScanIntent(enabled: Boolean) {
        uiPrefs.setNetworkAutoScan(enabled)
        if (enabled) uiPrefs.setBleAutoScan(false)
    }

    /**
     * Records that the user asked for a BLE scan before the scan could legally start — the mirror of
     * [persistNetworkAutoScanIntent].
     *
     * Used when a tap on Scan resolves to a permission request instead of a scan. Without it the grant lands and
     * nothing happens: the user answered the dialog they asked for and still has to tap Scan a second time.
     */
    fun persistBleAutoScanIntent(enabled: Boolean) {
        uiPrefs.setBleAutoScan(enabled)
        if (enabled) uiPrefs.setNetworkAutoScan(false)
    }

    // ── Device selection / disconnect ───────────────────────────────────────────────────────

    /** Asynchronously tells the radio controller to connect to [address]. */
    fun changeDeviceAddress(address: String) {
        Logger.i { "Attempting to change device address to ${address.anonymize()}" }
        safeLaunch(tag = "changeDeviceAddress") { radioController.setDeviceAddress(address) }
    }

    /**
     * Persists [address] in the recent network list under [name]. No-op when [address] does not start with
     * [TCP_DEVICE_PREFIX] or [WEBSOCKET_DEVICE_PREFIX], or where no network transport can open.
     */
    fun addRecentAddress(address: String, name: String) {
        if (!networkSupported) return
        if (!address.startsWith(TCP_DEVICE_PREFIX) && !address.startsWith(WEBSOCKET_DEVICE_PREFIX)) return
        safeLaunch(tag = "addRecentAddress") { recentAddressesDataSource.add(RecentAddress(address, name)) }
    }

    /** Removes [address] from the recent network list, which TCP and WebSocket addresses share. */
    fun removeRecentAddress(address: String) {
        safeLaunch(tag = "removeRecentAddress") { recentAddressesDataSource.remove(address) }
    }

    /**
     * Connects to a manually-entered TCP or WebSocket address. Wraps the manual-entry flow with the same scan-cancel
     * invariant as [onSelected]: stops discovery before connection setup so the manual connect does not race an
     * in-progress BLE/network scan for radio resources.
     */
    fun connectToManualAddress(fullAddress: String) {
        if (!networkSupported) return
        val displayAddress = fullAddress.drop(1)
        stopAllScans()
        uiPrefs.setSelectedConnectionTransport(DeviceType.TCP)
        addRecentAddress(fullAddress, displayAddress)
        changeDeviceAddress(fullAddress)
    }

    /**
     * Connects to an [address] named by a confirmed deep link. A BLE address with a [pin] pairs first and answers the
     * pairing request with [pin] (see [blePairingPinFor]); every other address connects directly.
     */
    fun connectToLinkedAddress(address: String, pin: String?) {
        if (!networkSupported && isTcpAddress(address)) return
        val linkPin = blePairingPinFor(address, pin)
        if (linkPin == null) {
            changeDeviceAddress(canonicalDeviceAddress(address))
            return
        }
        stopAllScans()
        recordSelectedTransport(address)
        val device = addressOnlyBleDevice(address.removePrefix(BLE_DEVICE_PREFIX))
        requestBonding(DeviceListEntry.Ble(device, bonded = false), linkPin)
    }

    /**
     * Called by the UI when a device has been tapped. BLE and USB entries may still need bonding/permission — the
     * concrete return value tells the caller whether the connection was initiated immediately.
     *
     * @return `true` if the connection has been initiated; `false` if bonding/permission is pending.
     */
    fun onSelected(entry: DeviceListEntry): Boolean {
        if (entry is DeviceListEntry.Tcp && !networkSupported) return false
        // Stop discovery the moment the user picks a device, before any connection setup runs. The connect
        // attempt (BLE GATT or TCP) contends with an active BLE scan for the same radio resources during the
        // handshake; cancelling here keeps the lifecycle ordered: scan → stop → connect.
        stopAllScans()
        recordSelectedTransport(entry.fullAddress)
        radioPrefs.setDevName(entry.name)
        addRecentAddress(entry.fullAddress, entry.name)
        return when (entry) {
            is DeviceListEntry.Ble -> {
                if (entry.bonded) {
                    changeDeviceAddress(entry.fullAddress)
                    true
                } else {
                    requestBonding(entry)
                    false
                }
            }

            is DeviceListEntry.Usb -> {
                if (entry.bonded) {
                    changeDeviceAddress(entry.fullAddress)
                    true
                } else {
                    requestPermission(entry)
                    false
                }
            }

            is DeviceListEntry.Tcp -> {
                safeLaunch(tag = "onSelectedTcp") { changeDeviceAddress(entry.fullAddress) }
                true
            }

            is DeviceListEntry.Mock -> {
                changeDeviceAddress(entry.fullAddress)
                true
            }

            is DeviceListEntry.Replay -> {
                changeDeviceAddress(entry.fullAddress)
                true
            }
        }
    }

    /**
     * Initiates the bonding process and connects to the device upon success.
     *
     * The default implementation connects directly without explicit bonding, which is correct for Desktop/JVM where the
     * OS Bluetooth stack handles pairing during the GATT connection (and asks for any [pin] itself). Android overrides
     * this to call `createBond()` first, answering the pairing request with [pin] when one is given.
     */
    protected open fun requestBonding(entry: DeviceListEntry.Ble, pin: String? = null) {
        changeDeviceAddress(entry.fullAddress)
    }

    /** Platform hook for requesting USB permission before connecting; default is a no-op. */
    protected open fun requestPermission(entry: DeviceListEntry.Usb) = Unit

    /**
     * Connects the radio again after its client stopped trying, expected to still be [expectedDeviceAddress].
     *
     * The key is captured at tap as the selection's full identity, not a display address or a re-read of the
     * transport's selection or persisted preferences.
     */
    fun connect(expectedDeviceAddress: String) {
        safeLaunch(tag = "connect") { radioController.connectSelected(expectedDeviceAddress) }
    }

    /** Clears the persisted device name and tells the radio controller to disconnect. */
    fun disconnect() {
        radioPrefs.setDevName(null)
        changeDeviceAddress(NO_DEVICE_SELECTED)
    }

    /**
     * Manually retire the pending recovery record (user dismissed the banner). Needed for a device whose bootloader
     * can't be re-flashed over BLE at all — e.g. a stock nRF Legacy-DFU bootloader that never answers its control point
     * — where recovery persistently fails and would otherwise nag forever (it only auto-clears on a successful
     * reconnect or re-flash). A new record comes from the next DFU update, or from a bootloader seen at a node
     * connected since.
     */
    fun dismissRecovery() {
        safeLaunch(tag = "dismissRecovery") { firmwareRecoveryDataSource.dismiss() }
    }

    /**
     * Looks once for the last BLE node's bootloader, which advertises the legacy DFU service at the node's MAC + 1
     * while it waits for a BLE OTA, and offers recovery when it is there. This covers a node stranded by a flash this
     * app did not start, which leaves no pending record. The address is matched here rather than passed to the scanner:
     * an address filter would skip the service check, and an ESP32 in OTA mode also advertises at MAC + 1.
     */
    private fun lookForStrandedBootloader() {
        val scanner = bleScanner?.takeIf { bluetoothSupported && strandedScanMayStart() } ?: return
        strandedScanJob?.cancel()
        strandedScanJob =
            safeLaunch(tag = "strandedBootloaderScan") {
                if (firmwareRecoveryDataSource.pending.first() != null) return@safeLaunch
                val node = firmwareRecoveryDataSource.lastBleNode.first() ?: return@safeLaunch
                val bootloaderAddress = NordicDfu.bootloaderAddress(node.fullAddress.drop(1))
                lastStrandedScan = TimeSource.Monotonic.markNow()
                val seen = safeCatchingAll {
                    scanner
                        .scan(timeout = STRANDED_BOOTLOADER_SCAN_TIMEOUT, serviceUuid = NordicDfu.LEGACY_SERVICE_UUID)
                        .flowOn(dispatchers.io)
                        .firstOrNull { it.address.equals(bootloaderAddress, ignoreCase = true) }
                }
                    .onFailure { Logger.d { "Stranded-bootloader scan did not run (${it::class.simpleName})" } }
                    .getOrNull()
                if (seen != null) {
                    Logger.i { "Last BLE node's bootloader is advertising; offering recovery" }
                    firmwareRecoveryDataSource.promoteLastBleNode(node.fullAddress)
                }
            }
    }

    /**
     * Scan starts share one process-wide Android quota, so the bootloader scan never competes with the user's own scan
     * and runs at most once per cooldown however often the link flaps.
     */
    private fun strandedScanMayStart(): Boolean {
        val coolingDown = lastStrandedScan?.let { it.elapsedNow() < STRANDED_BOOTLOADER_SCAN_COOLDOWN } == true
        return !isBleScanning.value && !scanStartFailureCooldownActive.value && !coolingDown
    }

    /**
     * If the device that had a pending recovery record has since reconnected normally (e.g. its bootloader timed out
     * and booted a valid app, or a prior update actually succeeded), retire the record so the banner doesn't linger.
     */
    private fun clearRecoveryIfConnectedDeviceReturned() {
        safeLaunch(tag = "clearRecovery") {
            val recovery = firmwareRecoveryDataSource.pending.first() ?: return@safeLaunch
            if (recovery.fullAddress == radioInterfaceService.currentDeviceAddressFlow.value) {
                firmwareRecoveryDataSource.clear()
            }
        }
    }

    private fun resolveActiveTransport(preferred: DeviceType?, selectedAddress: String?): DeviceType {
        // A persisted pane or a restored address can still name a transport this platform lacks. Network is the
        // fallback where it exists; with no transport at all the screen shows no pane, so the value is moot.
        val resolved = preferred ?: selectedAddress?.let(DeviceType::fromAddress) ?: DeviceType.BLE
        return when {
            resolved in availableTransports -> resolved
            DeviceType.TCP in availableTransports -> DeviceType.TCP
            else -> availableTransports.firstOrNull() ?: resolved
        }
    }

    private fun recordSelectedTransport(fullAddress: String) {
        DeviceType.fromAddress(fullAddress)?.let(uiPrefs::setSelectedConnectionTransport)
    }
}
