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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.common.util.isValidDeviceAddress
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.isBluetoothAddress
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.AdminEditScope
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.DeviceSelectionOperations
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.MeshDataHandler
import org.meshtastic.core.repository.MeshLocationManager
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshPrefs
import org.meshtastic.core.repository.MessagingController
import org.meshtastic.core.repository.NeighborInfoHandler
import org.meshtastic.core.repository.NodeController
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.QueryController
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioOwnership
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.TracerouteHandler
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.repository.isReadyFor
import org.meshtastic.core.repository.runInSession
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import org.meshtastic.sdk.ConnectionState

private data class AssociationSnapshot(
    val identity: ConnectionIdentity?,
    val selectedAddress: String?,
    val sessionGeneration: Long,
    val activeSession: RadioSessionContext?,
)

internal suspend fun restoreLocalConfigurationIfOwned(
    expectedDeviceAddress: String?,
    currentDeviceAddress: String?,
    config: Config,
    primaryChannel: Channel?,
    editLocalSettings: suspend (suspend AdminEditScope.() -> Unit) -> Unit,
): Boolean {
    if (expectedDeviceAddress == null || currentDeviceAddress != expectedDeviceAddress) return false
    editLocalSettings {
        primaryChannel?.let { setChannel(it) }
        setConfig(config)
    }
    return true
}

/**
 * Platform-agnostic [RadioController] composition root for any target where the service runs in-process (Desktop, iOS,
 * or Android in single-process mode).
 *
 * Rather than implementing every command itself, this class **assembles** four focused collaborators — one per
 * sub-interface — and delegates to them via Kotlin interface delegation, mirroring the SDK's layered API design
 * ([AdminController] → `AdminApi`, [MessagingController] → `RadioClient.send*`, [NodeController]/[QueryController] →
 * `AdminApi`/`TelemetryApi`/`RoutingApi`). Each collaborator is a thin adapter over the session's SDK client, and this
 * class is the seam where they are wired together.
 *
 * Only the cross-cutting concerns that don't belong to any single sub-interface live here directly: connection-state
 * surfacing, packet-id generation, location provisioning, and device-address switching.
 */
@Suppress("LongParameterList")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<RadioController>())
@ContributesBinding(AppScope::class, binding = binding<AdminController>())
@ContributesBinding(AppScope::class, binding = binding<MessagingController>())
@ContributesBinding(AppScope::class, binding = binding<NodeController>())
@ContributesBinding(AppScope::class, binding = binding<QueryController>())
class RadioControllerImpl(
    private val serviceRepository: ServiceRepository,
    nodeRepository: NodeRepository,
    private val packetHandler: PacketHandler,
    tracerouteHandler: TracerouteHandler,
    neighborInfoHandler: NeighborInfoHandler,
    private val nodeManager: NodeManager,
    private val radioInterfaceService: RadioInterfaceService,
    sessionAdmin: SessionAdmin,
    private val locationManager: MeshLocationManager,
    packetRepository: Lazy<PacketRepository>,
    dataHandler: Lazy<MeshDataHandler>,
    analytics: PlatformAnalytics,
    private val meshPrefs: MeshPrefs,
    uiPrefs: UiPrefs,
    private val databaseManager: DatabaseManager,
    private val serviceNotifications: MeshNotificationManager,
    radioOperationLock: RadioOperationLock,
    radioConfigRepository: RadioConfigRepository,
    scope: ServiceScope,
    private val deviceAddressChangeHook: DeviceAddressChangeHook,
    deviceSwitchLock: DeviceSwitchMutex,
) : RadioController,
    DeviceSelectionOperations by RadioSelectionDelegate(
        deviceSwitchLock = deviceSwitchLock,
        radioInterfaceService = radioInterfaceService,
        nodeManager = nodeManager,
        databaseManager = databaseManager,
        serviceNotifications = serviceNotifications,
        meshPrefs = meshPrefs,
        deviceAddressChangeHook = deviceAddressChangeHook,
    ),
    AdminController by AdminControllerImpl(
        nodeManager = nodeManager,
        radio = radioInterfaceService,
        sessionAdmin = sessionAdmin,
        heardOnCurrentLoraRefresher =
        HeardOnCurrentLoraRefresher(
            nodeManager = nodeManager,
            radioInterfaceService = radioInterfaceService,
            serviceRepository = serviceRepository,
            radioConfigRepository = radioConfigRepository,
            radioOperationLock = radioOperationLock,
            scope = scope,
        ),
    ),
    MessagingController by MessagingControllerImpl(
        packetHandler,
        sessionAdmin,
        nodeManager,
        nodeRepository,
        dataHandler,
        analytics,
        packetRepository,
    ),
    NodeController by NodeControllerImpl(
        sessionAdmin,
        nodeManager,
        nodeRepository,
        serviceNotifications,
        packetRepository,
        scope,
    ),
    QueryController by QueryControllerImpl(
        radioInterfaceService,
        serviceRepository,
        tracerouteHandler,
        neighborInfoHandler,
        nodeManager,
        uiPrefs,
        scope,
    ) {

    // The device-activation serialization shared with the service startup and database sync (see [DeviceSwitchMutex]).
    private val deviceSwitchMutex = deviceSwitchLock.mutex

    override val sessionGeneration: StateFlow<Long> = radioInterfaceService.sessionGeneration

    override val readyAddress: StateFlow<String?> = databaseManager.readyAddress

    override val currentDeviceAddressFlow: StateFlow<String?> = radioInterfaceService.currentDeviceAddressFlow

    override val activeSession: StateFlow<RadioSessionContext?> = radioInterfaceService.activeSession

    init {
        // Reconcile the connection-session identity at every radio-session boundary (stop/start cycle), not only
        // when the selected address changes. Without this, a same-address same-device reconnect can retain the old
        // ConnectionIdentity. Capture the initial generation before subscribing instead of blindly dropping the first
        // emission: if a transport starts between capture and collector subscription, the collector's first replay is
        // the real boundary. The generation-aware atomic clear removes the old identity without erasing a fresh one
        // that the new session may already have published while this collector was awaiting dispatch.
        val initialSessionGeneration = radioInterfaceService.sessionGeneration.value
        radioInterfaceService.sessionGeneration
            .onEach { generation ->
                if (generation == initialSessionGeneration) return@onEach
                Logger.d { "[DeviceAssociation] reconciling identity at session-generation boundary gen=$generation" }
                nodeManager.clearStaleConnectionIdentity(generation)
            }
            .launchIn(scope)

        // Unify per-device databases across transports. When a fresh connection-handshake identity
        // arrives (nodeNum + deviceId from the same MyNodeInfo), tell the DatabaseManager to claim
        // (or merge into) that device's canonical DB, so the same device reached over BLE, TCP, or
        // USB shares one stored history. The hardware device id (when reported) is the durable claim
        // key — firmware 2.8 renumbers devices (num = crc32(public_key)) on upgrade/erase/re-key —
        // with the node number as fallback. Keyed on (address, identity) so a second transport for
        // the same device re-fires even though the identity itself is unchanged.
        //
        // Uses the dedicated connectionIdentity source (not the general myNodeNum/myDeviceId flows)
        // so that a stale cached identity from a previous transport cannot associate the new address
        // with the old node number. Each identity carries the address selected for its handshake, so correctness does
        // not depend on delivery order between independent StateFlows. The selected address is checked again at the
        // point of association to discard a session that became stale while queued for collection.
        //
        // Collect the nullable identity together with both active-session coordinates. Association runs in the
        // session's scope: teardown joins it, and its predicate stays true until that join, so session rollover cannot
        // overlap a destination commit. collectLatest still cancels work whose identity or selected address changes
        // independently.
        // CancellationException preserves structured cancellation; recoverable Exceptions are logged, and fatal
        // Errors propagate.
        @Suppress("TooGenericExceptionCaught")
        scope.launch {
            combine(
                nodeManager.connectionIdentity,
                meshPrefs.deviceAddress,
                radioInterfaceService.sessionGeneration,
                radioInterfaceService.activeSession,
            ) { identity, selectedAddress, sessionGeneration, activeSession ->
                AssociationSnapshot(identity, selectedAddress, sessionGeneration, activeSession)
            }
                .distinctUntilChanged()
                .collectLatest { snapshot ->
                    val identity = snapshot.identity ?: return@collectLatest
                    val authorizingSession =
                        RadioSessionContext(generation = identity.sessionGeneration, address = identity.address)
                    if (
                        snapshot.selectedAddress != identity.address ||
                        snapshot.sessionGeneration != identity.sessionGeneration ||
                        snapshot.activeSession != authorizingSession
                    ) {
                        Logger.d { "[DeviceAssociation] skip stale-session node=${identity.nodeNum}" }
                        return@collectLatest
                    }
                    Logger.d {
                        "[DeviceAssociation] associate address=... node=${identity.nodeNum}" +
                            " deviceIdPresent=${identity.deviceId != null}"
                    }
                    try {
                        val admitted =
                            radioInterfaceService.runInSession(authorizingSession) {
                                databaseManager.associateDevice(
                                    identity.address,
                                    identity.nodeNum,
                                    identity.deviceId,
                                ) {
                                    radioInterfaceService.activeSession.value == authorizingSession
                                }
                            }
                        if (!admitted) {
                            Logger.d { "[DeviceAssociation] skip revoked-session node=${identity.nodeNum}" }
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Exception) {
                        Logger.w(failure) { "Device association failed for current radio session" }
                    }
                }
        }
    }

    // ── Connection State ────────────────────────────────────────────────────

    override val connectionState: StateFlow<ConnectionState>
        get() = serviceRepository.connectionState

    override val connectPending: StateFlow<Boolean>
        get() = serviceRepository.connectPending

    override val clientNotification: StateFlow<ClientNotification?>
        get() = serviceRepository.clientNotification

    override fun clearClientNotification() {
        serviceRepository.clearClientNotification()
    }

    // ── Packet ID & Location ────────────────────────────────────────────────

    override fun generatePacketId(): Int = packetHandler.generatePacketId()

    override suspend fun restoreLocalConfiguration(
        expectedDeviceAddress: String?,
        config: Config,
        primaryChannel: Channel?,
    ): Boolean = deviceSwitchMutex.withLock {
        restoreLocalConfigurationIfOwned(
            expectedDeviceAddress = expectedDeviceAddress,
            currentDeviceAddress = radioInterfaceService.getDeviceAddress(),
            config = config,
            primaryChannel = primaryChannel,
            editLocalSettings = { block -> editLocalSettings(block) },
        )
    }

    override fun startProvideLocation() {
        locationManager.restart()
    }

    override fun stopProvideLocation() {
        locationManager.stop()
    }

    // ── Device Address ──────────────────────────────────────────────────────

    override suspend fun connectSelected(expectedDeviceAddress: String) {
        // Reject rather than queue behind an in-flight switch or activation; the checks and any reopen stay atomic
        // with it.
        if (!deviceSwitchMutex.tryLock()) return
        var startStoppedService = false
        try {
            if (radioInterfaceService.getDeviceAddress() == expectedDeviceAddress) {
                val admission = radioInterfaceService.linkAdmission.value
                if (admission == LinkAdmissionState.Stopped) {
                    startStoppedService = true
                } else if (
                    admission.isReadyFor(expectedDeviceAddress) &&
                    databaseManager.readyAddress.value == expectedDeviceAddress
                ) {
                    radioInterfaceService.connectSelected(expectedDeviceAddress)
                }
            }
        } finally {
            deviceSwitchMutex.unlock()
        }
        // As on reselect, start the platform service outside the switch lock. Its cold start owns admission.
        if (startStoppedService) {
            deviceAddressChangeHook.onDeviceAddressChanged()
        }
    }
}

private class RadioSelectionDelegate(
    deviceSwitchLock: DeviceSwitchMutex,
    private val radioInterfaceService: RadioInterfaceService,
    nodeManager: NodeManager,
    private val databaseManager: DatabaseManager,
    serviceNotifications: MeshNotificationManager,
    private val meshPrefs: MeshPrefs,
    private val deviceAddressChangeHook: DeviceAddressChangeHook,
) : DeviceSelectionOperations {
    private val deviceSwitchMutex = deviceSwitchLock.mutex
    private val deviceSwitchTransaction =
        DeviceSwitchTransaction(
            radioInterfaceService = radioInterfaceService,
            nodeManager = nodeManager,
            databaseManager = databaseManager,
            serviceNotifications = serviceNotifications,
            meshPrefs = meshPrefs,
        )

    /**
     * The one flash whose temporary release may restore a deselected wireless radio; guarded by [deviceSwitchMutex].
     */
    private var firmwareRestoreGrant: FirmwareRestoreGrant? = null
    private var nextFirmwareUpdateAuthorization = 0L

    /**
     * Counts ordinary [setDeviceAddress] writes, so a restore can tell a selection untouched since the flash began from
     * one the user moved during it; guarded by [deviceSwitchMutex]. The flash's own release and restore writes go
     * through [applyDeviceAddressLocked] and do not count — only user intent does.
     */
    private var userSelectionWrites = 0L

    /**
     * The one flash whose restore is authorized, with the selection snapshot [beginFirmwareUpdate] took. The restore
     * may reselect the flash target over this snapshot's selection only while both the address and the write count
     * still match, i.e. nobody changed the selection during the flash. [released] marks a stale-release downgrade: the
     * flash's release found another radio live and deselected nothing, so it keeps the untouched-selection replace path
     * but loses the deselected-restore path, which belongs to a release that deselected the radio itself.
     */
    private data class FirmwareRestoreGrant(
        val address: String,
        val authorization: FirmwareUpdateAuthorization,
        val preFlashSelection: String?,
        val preFlashSelectionWrites: Long,
        val released: Boolean = false,
    )

    override suspend fun setDeviceAddress(address: String) {
        deviceSwitchMutex.withLock {
            // Every ordinary address write is user intent, including an explicit disconnect already on the sentinel:
            // it ends any flash's right to restore a radio the user put away.
            firmwareRestoreGrant = null
            userSelectionWrites++
            applyDeviceAddressLocked(address)
        }
        // Keep callbacks outside the transition mutex so observers cannot deadlock by scheduling another selection.
        deviceAddressChangeHook.onDeviceAddressChanged()
    }

    /** The address write body, run under [deviceSwitchMutex] by user selection and the flash's own release. */
    private suspend fun applyDeviceAddressLocked(address: String) {
        // The transport service updates its selected-address flow synchronously, while MeshPrefs persists on an
        // asynchronous DataStore scope. Prefer the transport snapshot so back-to-back selections cannot roll back to a
        // stale preference value; fall back to MeshPrefs during startup before the transport has a selection.
        val transportAddress = radioInterfaceService.getDeviceAddress()
        val previousAddress = transportAddress ?: meshPrefs.deviceAddress.value
        if (address == previousAddress && !needsActivationRerun(address)) {
            // This is intentionally more than a preference no-op: when the selected transport is disconnected,
            // setDeviceAddress() cycles it as a repair attempt; when it is already connected, the transport reports a
            // no-op and the postcondition below confirms that the requested address remains selected.
            val accepted = radioInterfaceService.setDeviceAddress(address)
            // SharedRadioInterfaceService reports an already-connected no-op as false; confirm that postcondition
            // without allowing a genuine rejection to persist preferences or publish a success callback.
            check(accepted || radioInterfaceService.getDeviceAddress() == address) {
                "Transport rejected the existing device address"
            }
            meshPrefs.setDeviceAddress(address)
        } else {
            // The firmware arms the refresh before it asks for the reconnect, while this switch stops the old link;
            // the shared switch path carries that target across the stop and re-arms it before the selection publishes,
            // so the opened link takes it before its first connect. Capturing the lifecycle stop generation before the
            // switch lets a lifecycle stop that lands before the re-arm reject earlier work.
            deviceSwitchTransaction.switchSelectionTo(
                address = address,
                previousAddress = previousAddress,
                armGattRefresh = false,
                stopAtStart = radioInterfaceService.lifecycleStopGeneration,
            )
        }
    }

    /**
     * True when reselecting [address] must rerun activation instead of cycling the transport in place: admission for
     * the radio failed, or the database publishes no ready address for it. Cycling the transport alone recovers neither
     * — refused admission never re-claims and a missing ready address never republishes — so such a reselect runs the
     * same switch path a fresh selection takes. A healthy selection, a stopped service, and a startup still preparing
     * keep the transport-only path.
     */
    private fun needsActivationRerun(address: String): Boolean =
        when (val admission = radioInterfaceService.linkAdmission.value) {
            is LinkAdmissionState.Failed -> admission.address == address

            is LinkAdmissionState.Ready -> databaseManager.readyAddress.value != address

            LinkAdmissionState.Stopped,
            is LinkAdmissionState.Pending,
            -> false
        }

    override suspend fun requestGattCacheInvalidationOnNextConnect(address: String) {
        radioInterfaceService.requestGattCacheInvalidationOnNextConnect(address)
    }

    override suspend fun beginFirmwareUpdate(address: String): FirmwareUpdateAuthorization =
        deviceSwitchMutex.withLock {
            val authorization = FirmwareUpdateAuthorization(generation = ++nextFirmwareUpdateAuthorization)
            firmwareRestoreGrant =
                FirmwareRestoreGrant(
                    address = address,
                    authorization = authorization,
                    // Snapshot the selection the flash starts from: an explicit recovery choice can target a saved
                    // radio while another address the user chose earlier remains selected, and the restore may replace
                    // that selection — but never one the user moved during the flash.
                    preFlashSelection = radioInterfaceService.getDeviceAddress(),
                    preFlashSelectionWrites = userSelectionWrites,
                )
            authorization
        }

    override suspend fun releaseForFirmwareUpdate(authorization: FirmwareUpdateAuthorization) {
        var deselected = false
        deviceSwitchMutex.withLock {
            val grant = firmwareRestoreGrant ?: return@withLock
            // A delayed release from an earlier flash must never spend a newer flash's grant.
            if (grant.authorization != authorization) return@withLock
            val liveSelection = radioInterfaceService.getDeviceAddress()
            if (liveSelection != grant.address && !isDeselected(liveSelection)) {
                // A stale release must not pull down a radio left selected after this flash armed, and it deselected
                // nothing, so it downgrades: the untouched pre-flash-selection replace path survives, while the
                // deselected-restore path stays owned by a release that deselected the radio itself.
                firmwareRestoreGrant = grant.copy(released = true)
                return@withLock
            }
            applyDeviceAddressLocked(NO_DEVICE_SELECTED)
            deselected = true
        }
        if (deselected) deviceAddressChangeHook.onDeviceAddressChanged()
    }

    override suspend fun restoreAfterFirmwareUpdate(
        address: String,
        authorization: FirmwareUpdateAuthorization?,
        refreshGattCache: Boolean,
    ): Boolean {
        val expectedLifecycleStopGeneration = radioInterfaceService.lifecycleStopGeneration
        val restored = deviceSwitchMutex.withLock {
            val liveSelection = radioInterfaceService.getDeviceAddress()
            val deselected = isDeselected(liveSelection)
            if (
                !deselected &&
                liveSelection != address &&
                !replacesUntouchedPreFlashSelection(liveSelection, address, authorization)
            ) {
                return@withLock false
            }
            if (deselected && !isSerialAddress(address)) {
                val grant = firmwareRestoreGrant
                if (
                    grant == null || grant.released || grant.address != address || grant.authorization != authorization
                ) {
                    return@withLock false
                }
            }
            val armGattRefresh = refreshGattCache && address.isBluetoothAddress
            if (liveSelection == address && !needsActivationRerun(address)) {
                if (armGattRefresh) {
                    radioInterfaceService.requestGattCacheInvalidationOnNextConnect(
                        address = address,
                        expectedLifecycleStopGeneration = expectedLifecycleStopGeneration,
                    )
                }
                val accepted = radioInterfaceService.setDeviceAddress(address)
                check(accepted || radioInterfaceService.getDeviceAddress() == address) {
                    "Transport rejected the post-update device address"
                }
                meshPrefs.setDeviceAddress(address)
            } else {
                deviceSwitchTransaction.switchSelectionTo(
                    address = address,
                    previousAddress = liveSelection,
                    armGattRefresh = armGattRefresh,
                    stopAtStart = expectedLifecycleStopGeneration,
                )
            }
            val grant = firmwareRestoreGrant
            if (grant != null && grant.address == address && grant.authorization == authorization) {
                firmwareRestoreGrant = null
            }
            true
        }
        if (restored) deviceAddressChangeHook.onDeviceAddressChanged()
        return restored
    }

    /**
     * True when the live selection is exactly the selection this flash began under and no ordinary [setDeviceAddress]
     * write happened since [beginFirmwareUpdate] snapshotted it: a disconnected recovery screen offers a saved target
     * while another address stays selected, the user explicitly chooses that target, and the restore then reselects it
     * as an ordinary selection would. A different address or a disconnect during the flash bumped [userSelectionWrites]
     * and cleared the grant, so a restore that would replace that moved selection refuses exactly as before; a reselect
     * of the restore target itself never reaches this helper — the live-selection match above already restores it.
     */
    private fun replacesUntouchedPreFlashSelection(
        liveSelection: String?,
        address: String,
        authorization: FirmwareUpdateAuthorization?,
    ): Boolean {
        val grant = firmwareRestoreGrant
        return grant != null &&
            grant.address == address &&
            grant.authorization == authorization &&
            !isDeselected(grant.preFlashSelection) &&
            grant.preFlashSelection == liveSelection &&
            grant.preFlashSelectionWrites == userSelectionWrites
    }

    override suspend fun admitRadioOwnership(
        expectedAddress: String,
        expectedSessionGeneration: Long?,
    ): RadioOwnership? {
        deviceSwitchMutex.lock()
        var handedOff = false
        try {
            if (!isOwned(expectedAddress, expectedSessionGeneration)) return null
            handedOff = true
            return object : RadioOwnership {
                private val released = atomic(false)

                override fun release() {
                    // A concurrent repeat must not unlock a selection that acquired the mutex after the first release.
                    if (released.compareAndSet(false, true)) deviceSwitchMutex.unlock()
                }
            }
        } finally {
            if (!handedOff) deviceSwitchMutex.unlock()
        }
    }

    private fun isOwned(expectedAddress: String, expectedSessionGeneration: Long?): Boolean {
        val session = radioInterfaceService.activeSession.value
        val ownedSelection = radioInterfaceService.getDeviceAddress() == expectedAddress
        val ownedSession =
            if (expectedSessionGeneration == null) {
                true
            } else {
                session != null &&
                    session.address == expectedAddress &&
                    session.generation == expectedSessionGeneration &&
                    radioInterfaceService.isSessionActive(session)
            }
        return ownedSelection && ownedSession
    }
}

private fun isDeselected(address: String?): Boolean = address.isNullOrBlank() || address == NO_DEVICE_SELECTED

private fun isSerialAddress(address: String): Boolean = DeviceAddress.parse(address)?.interfaceId == InterfaceId.SERIAL

/**
 * One lock-held device-switch transaction — an ordinary selection change or a deselected firmware restore — and its
 * rollback. It owns no lock of its own: every entry runs from [RadioControllerImpl] while it holds the shared
 * device-switch mutex, keeping stop and selection, database ownership, reset and rollback serialized with startup and
 * persistence.
 */
private class DeviceSwitchTransaction(
    private val radioInterfaceService: RadioInterfaceService,
    private val nodeManager: NodeManager,
    private val databaseManager: DatabaseManager,
    private val serviceNotifications: MeshNotificationManager,
    private val meshPrefs: MeshPrefs,
) {
    /**
     * Takes the pending refresh the stop returns for the incoming radio, with the transfer budget it stopped with,
     * revokes the old radio session, activates the radio's database, completes its admission so the gate cannot refuse
     * the radio this switch deliberately targets, re-arms the refresh after activation and before the transport
     * publishes the selection, and rolls the switch back — admission included — on failure. The re-arm carries
     * [stopAtStart], the lifecycle stop generation captured before the switch, so a lifecycle stop that lands during
     * activation, after the admission claim, or while the arm is publishing rejects earlier work; a stop after
     * publication clears the pending refresh in the service. A fresh explicit arm starts with its own single transfer;
     * a carried request re-arms with the budget it stopped with, so a same-address reactivation never grants a
     * replacement link a second handoff. A same-selection activation that fails before replacing admission keeps the
     * selection and closes a Ready admission that no longer matches the database. Never admits a radio other than
     * [address]. Every call enters from [RadioControllerImpl] under its device-switch mutex.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun switchSelectionTo(
        address: String,
        previousAddress: String?,
        armGattRefresh: Boolean,
        stopAtStart: Long,
    ) {
        // Revoke the old radio session before switching or re-running the database. Otherwise a session replaced by
        // the switch can deliver one last frame after switchDevice() has moved currentDb, writing stale-session data
        // into the database that switch installs. The stop also takes any request still eligible after the old link
        // has closed, so a connection or admission landing before the stop cannot resurrect a spent refresh.
        val stoppedGattRefresh = radioInterfaceService.disconnect()
        val carriedGattRefresh = stoppedGattRefresh?.takeIf { it.address == address }
        var writtenAdmission: LinkAdmissionState? = null
        var replacedAdmission: LinkAdmissionState? = null
        val admissionBefore = radioInterfaceService.linkAdmission.value
        try {
            switchDevice(address)
            val tentativeAdmission =
                if (isValidDeviceAddress(address)) {
                    LinkAdmissionState.Ready(address)
                } else {
                    LinkAdmissionState.Pending(null)
                }
            val replaced = radioInterfaceService.claimLinkAdmission(tentativeAdmission)
            if (replaced != null) {
                replacedAdmission = replaced
                writtenAdmission = tentativeAdmission
            }
            if (armGattRefresh) {
                radioInterfaceService.requestGattCacheInvalidationOnNextConnect(
                    address = address,
                    expectedLifecycleStopGeneration = stopAtStart,
                )
            } else if (carriedGattRefresh != null) {
                radioInterfaceService.requestGattCacheInvalidationOnNextConnect(
                    address = carriedGattRefresh.address,
                    expectedLifecycleStopGeneration = stopAtStart,
                    reOffered = carriedGattRefresh.reOffered,
                )
            }
            check(radioInterfaceService.setDeviceAddress(address)) {
                "Transport rejected the new device address"
            }
        } catch (failure: Exception) {
            val expectedWritten = writtenAdmission
            val restored = replacedAdmission
            val ownedAdmission =
                if (expectedWritten != null && restored != null) {
                    if (radioInterfaceService.transitionLinkAdmission(expectedWritten, restored)) {
                        restored
                    } else {
                        null
                    }
                } else {
                    null
                }
            // A same-selection activation that fails before any admission was replaced has not moved the
            // active database: rollback would re-run the identical activation, and a fault persisting across
            // both attempts would take rollback's fail-closed path and erase a selection the user never
            // changed. Retain the selection and the non-admitted state; the closed link and the rerun gate
            // keep a later reselect or a restart retrying.
            if (replacedAdmission != null || previousAddress != address) {
                withContext(NonCancellable) { rollbackDeviceSwitch(previousAddress, failure) }
            } else if (admissionBefore.isReadyFor(address)) {
                // A Ready admission whose activation just failed marks a database that did not activate as
                // ready to admit a link. Close it through the compare-and-set so a stop or a replacement
                // owner that landed meanwhile is never overwritten.
                radioInterfaceService.transitionLinkAdmission(
                    admissionBefore,
                    LinkAdmissionState.Failed(address),
                )
            }
            if (
                ownedAdmission != null &&
                ownedAdmission != LinkAdmissionState.Stopped &&
                radioInterfaceService.getDeviceAddress() != previousAddress
            ) {
                radioInterfaceService.transitionLinkAdmission(ownedAdmission, LinkAdmissionState.Pending(null))
            }
            throw failure
        }
    }

    private suspend fun switchDevice(deviceAddr: String) {
        Logger.i { "Device address changed, switching database and clearing node DB" }
        // Revoke identity and persistence before publishing the new database. A node write already admitted against
        // the old pool drains through DatabaseManager; a queued write rechecks allowNodeDbWrites and cannot start on
        // the new pool with the old node snapshot.
        nodeManager.clearConnectionIdentity()
        nodeManager.setAllowNodeDbWrites(false)
        Logger.d { "[DeviceAssociation] session-cleared before address switch" }
        databaseManager.switchActiveDatabase(deviceAddr)
        nodeManager.clear()
        serviceNotifications.clearNotifications()
        nodeManager.loadCachedNodeDB()
        // Commit the persisted selection last. MeshPrefs writes asynchronously, so the transport's synchronous
        // selected-address snapshot remains the rollback authority for a rapid subsequent selection.
        meshPrefs.setDeviceAddress(deviceAddr)
    }

    // Only called under NonCancellable, so no cancellation of its own reaches attemptRollback's catch.
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun rollbackDeviceSwitch(previousAddress: String?, originalFailure: Exception) {
        suspend fun attemptRollback(description: String, block: suspend () -> Unit): Boolean = try {
            block()
            true
        } catch (rollbackFailure: Exception) {
            originalFailure.addSuppressed(rollbackFailure)
            Logger.w(rollbackFailure) { "Failed to roll back $description after device-switch failure" }
            false
        }

        // Database ownership is the safety boundary. Never restore a transport until the database that belongs to it
        // is active again; otherwise old-radio frames can resume against the new device's pool.
        val databaseRestored =
            attemptRollback("database selection") { databaseManager.switchActiveDatabase(previousAddress) }
        if (!databaseRestored) {
            // Keep each cleanup independent: failure in one best-effort reset must not prevent transport deselection.
            attemptRollback("fail-closed node-write disable") { nodeManager.setAllowNodeDbWrites(false) }
            attemptRollback("fail-closed connection-identity clear") { nodeManager.clearConnectionIdentity() }
            attemptRollback("fail-closed node-state clear") { nodeManager.clear() }
            attemptRollback("fail-closed notification clear") { serviceNotifications.clearNotifications() }
            attemptRollback("fail-closed persisted selection") { meshPrefs.setDeviceAddress(null) }
            attemptRollback("fail-closed transport selection") {
                check(radioInterfaceService.setDeviceAddress(null)) { "Transport rejected fail-closed deselection" }
            }
            return
        }

        attemptRollback("persisted device selection") { meshPrefs.setDeviceAddress(previousAddress) }
        attemptRollback("node state") {
            nodeManager.clearConnectionIdentity()
            nodeManager.clear()
            serviceNotifications.clearNotifications()
            nodeManager.loadCachedNodeDB()
        }
        attemptRollback("transport selection") {
            check(radioInterfaceService.setDeviceAddress(previousAddress)) {
                "Transport rejected the previous device address"
            }
        }
    }
}
