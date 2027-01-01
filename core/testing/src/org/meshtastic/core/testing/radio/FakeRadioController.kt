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
package org.meshtastic.core.testing.radio

import kotlinx.atomicfu.atomic
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.TelemetryType
import org.meshtastic.core.model.isBluetoothAddress
import org.meshtastic.core.repository.AdminEditScope
import org.meshtastic.core.repository.EditSettingsTransactionException
import org.meshtastic.core.repository.FirmwareUpdateAuthorization
import org.meshtastic.core.repository.NodeRequest
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioOwnership
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.Channel
import org.meshtastic.proto.ClientNotification
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceConnectionStatus
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.HamParameters
import org.meshtastic.proto.ModuleConfig
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.MeshtasticException

/**
 * A test double for [RadioController] that provides a no-op implementation and tracks calls for assertions in tests.
 */
@Suppress("TooManyFunctions", "EmptyFunctionBlock")
class FakeRadioController :
    BaseFake(),
    RadioController {

    sealed interface SettingsOperation {
        data class SetConfig(val config: Config) : SettingsOperation

        data class SetChannel(val channel: Channel) : SettingsOperation
    }

    /** Canonical app-level connection state, mirroring [ServiceRepository][connectionState] semantics. */
    override val connectionState: StateFlow<ConnectionState>
        field: MutableStateFlow<ConnectionState> = MutableStateFlow(ConnectionState.Disconnected)

    /** Whether a requested connect is held for the environment, mirroring [ServiceRepository] semantics. */
    override val connectPending: StateFlow<Boolean>
        field: MutableStateFlow<Boolean> = MutableStateFlow(false)

    override val clientNotification: StateFlow<ClientNotification?>
        field: MutableStateFlow<ClientNotification?> = mutableStateFlow(null)

    /** The ready address the fake's database publishes; defaults to null, set per test. */
    override val readyAddress: StateFlow<String?>
        field: MutableStateFlow<String?> = mutableStateFlow(null)

    /** Test hook: publishes the fake database's ready address without recording a switch. */
    fun setReadyAddress(address: String?) {
        readyAddress.value = address
    }

    val sentPackets = mutableListOf<DataPacket>()

    /** Every queued claim passed to [sendQueuedMessage], in order. */
    val sentQueuedClaims = mutableListOf<QueuedClaim.Claimed>()

    private val sentAdmittedSourceLog = mutableStateFlow<List<DatabaseSource?>>(emptyList())

    /** The admitted database token each send carried, aligned with [sentPackets]. */
    val sentAdmittedSources: List<DatabaseSource?>
        get() = sentAdmittedSourceLog.value

    val favoritedNodes = mutableListOf<Int>()
    val sentSharedContacts = mutableListOf<Int>()

    /** One local or admin configuration write. Local writes have no destination. */
    data class ConfigWrite(val destination: Int?, val config: Config)

    /** One module configuration write. Local writes have no destination. */
    data class ModuleConfigWrite(val destination: Int?, val config: ModuleConfig)

    /** One local or admin channel write. Local writes have no destination. */
    data class ChannelWrite(val destination: Int?, val channel: Channel)

    /** One owner write. Local writes have no destination. */
    data class OwnerWrite(val destination: Int?, val user: User)

    /** Every local or admin configuration write, preserving destination and call order together. */
    val configWrites = mutableListOf<ConfigWrite>()

    /** Local configuration payloads in call order. Prefer [configWrites] when destination identity matters. */
    val localConfigs: List<Config>
        get() = configWrites.filter { it.destination == null }.map(ConfigWrite::config)

    val lastLocalConfig: Config?
        get() = configWrites.lastOrNull { it.destination == null }?.config

    /** Every local or admin channel write, preserving destination and call order together. */
    val channelWrites = mutableListOf<ChannelWrite>()

    /** Local channel payloads in call order. Prefer [channelWrites] when destination identity matters. */
    val localChannels: List<Channel>
        get() = channelWrites.filter { it.destination == null }.map(ChannelWrite::channel)

    /** Every config and channel write, in their shared call order. */
    val settingsOperations = mutableListOf<SettingsOperation>()

    /** Every [setFixedPosition] call, in order. */
    val fixedPositions = mutableListOf<Position>()

    /** Every module configuration write, preserving destination and call order together. */
    val moduleConfigWrites = mutableListOf<ModuleConfigWrite>()

    /** Module configuration payloads in call order. Prefer [moduleConfigWrites] when destination identity matters. */
    val allModuleConfigs: List<ModuleConfig>
        get() = moduleConfigWrites.map(ModuleConfigWrite::config)

    /** Local module configuration payloads in call order. Prefer [moduleConfigWrites] when destination matters. */
    val localModuleConfigs: List<ModuleConfig>
        get() = moduleConfigWrites.filter { it.destination == null }.map(ModuleConfigWrite::config)

    /** Destination node for every module configuration write, in order. Local writes have no destination. */
    val moduleConfigDestinations: List<Int?>
        get() = moduleConfigWrites.map(ModuleConfigWrite::destination)

    /** Every local or admin owner write, preserving destination and call order together. */
    val ownerWrites = mutableListOf<OwnerWrite>()

    /**
     * One admin request as it reached the controller: which request, for which node, carrying what, under which packet
     * ID. [packetId] is null for requests whose controller method takes none.
     */
    data class AdminRequest(val kind: String, val destNum: Int, val payload: Any?, val packetId: Int?)

    /** Every admin get/set request in call order, including those with no dedicated list above. */
    val adminRequests = mutableListOf<AdminRequest>()

    /** The value [generatePacketId] returns. */
    var nextPacketId: Int = 1

    /** Destination node for every edit transaction, in order. Local edits use the fake's sentinel value of zero. */
    val editSettingsDestinations = mutableListOf<Int>()

    /** High-level admin operation order, including edit transaction boundaries. */
    val adminOperations = mutableListOf<String>()

    /** When true, an edit transaction fails before the begin boundary is recorded. */
    var failEditSettingsBegin: Boolean = false

    /** Test hook invoked after an edit transaction commits. */
    var onEditSettingsCommitted: suspend () -> Unit = {}

    /** Test hook invoked before a fixed-position write is recorded. */
    var onSetFixedPosition: suspend (Int, Position) -> Unit = { _, _ -> }

    /** Test hook invoked after a standalone module-config write. */
    var onStandaloneModuleConfig: suspend (ModuleConfig) -> Unit = {}

    /** Test hook invoked after a standalone general-config write. */
    var onStandaloneConfig: suspend (Config) -> Unit = {}

    /** When true, [sendMessage] fails with a generic error: an ambiguous send result. */
    var throwOnSend: Boolean = false

    /** When true, [sendMessage] is refused before dispatch through [RadioRequestRejectedException]. */
    var rejectOnSend: Boolean = false

    /** Runs inside every [sendSharedContact] before it records or fails, so a test can suspend or switch databases. */
    var onSendSharedContact: suspend (nodeNum: Int) -> Unit = {}

    /** Deterministic suspension/fault hook invoked before a packet is recorded as sent. */
    var onSendMessage: suspend (DataPacket) -> Unit = {}

    /** When true, [setLocalConfig] throws — simulates the radio link dropping mid config write. */
    var throwOnSetLocalConfig: Boolean = false

    /** Number of upcoming local-channel writes to reject through the production queue-admission failure contract. */
    var rejectLocalChannelWritesRemaining: Int = 0

    /** Failure thrown by [requestNeighborInfo], when set. */
    var requestNeighborInfoFailure: Exception? = null

    /** Failure thrown by [setFavorite], when set. */
    var setFavoriteFailure: Exception? = null

    /** Failure thrown by [sendSharedContact], when set. */
    var sendSharedContactFailure: Exception? = null

    /** Runs inside every bound [setFavoriteOn] before it records or fails. */
    var onSetFavoriteOn: suspend (Int) -> Unit = {}

    data class FavoriteAdmission(
        val session: RadioSessionContext,
        val source: DatabaseSource,
        val nodeNum: Int,
        val favorite: Boolean,
    )

    data class SharedContactAdmission(val session: RadioSessionContext, val source: DatabaseSource, val nodeNum: Int)

    /** Every session- and source-bound favorite side effect that was admitted. */
    val favoriteAdmissions = mutableListOf<FavoriteAdmission>()

    /** Every session- and source-bound shared-contact side effect that was admitted. */
    val sharedContactAdmissions = mutableListOf<SharedContactAdmission>()

    /** One node-addressed request as it reached the controller; [detail] carries the position or telemetry type. */
    data class NodeRequestCall(
        val kind: String,
        val destNum: Int,
        val detail: Any? = null,
        val channelIndex: Int? = null,
    )

    /** Every node-addressed request: metadata, position, user info, traceroute, telemetry, neighbor info. */
    val nodeRequests = mutableListOf<NodeRequestCall>()

    /** Answers every node request after it is recorded; may suspend or throw to script a failure. */
    var onNodeRequest: suspend (NodeRequestCall) -> NodeRequest = { NodeRequest.NONE }

    /** One [sendReaction] call. */
    data class ReactionSend(val emoji: String, val replyId: Int, val contactKey: String, val source: DatabaseSource?)

    val reactions = mutableListOf<ReactionSend>()

    /** Failure thrown by [sendReaction], when set. */
    var sendReactionFailure: Exception? = null

    /** Node numbers passed to [removeByNodenum], in order. */
    val removedNodeNums = mutableListOf<Int>()

    /** Failure thrown by [removeByNodenum], when set. */
    var removeByNodenumFailure: Exception? = null

    /** Destinations of [requestNeighborInfo] calls, in order. */
    val neighborInfoRequests = mutableListOf<Int>()

    /**
     * When set, a channel write throws after this many total local/admin [channelWrites] — simulates mid-write failure.
     */
    var failChannelWriteAfter: Int? = null
    var lastSetDeviceAddress: String? = null

    /** Address passed to the latest [connectSelected] call, or null before any call. */
    var connectSelectedAddress: String? = null
        private set

    var lastSetOwnerUser: User? = null
    var editSettingsCalled = false
    var startProvideLocationCalled = false
    var stopProvideLocationCalled = false
    private val gattCacheInvalidationRequestedForState = atomic<String?>(null)

    /** Selection changes published by the fake, matching the shared service's selection and stop generations. */
    private var selectionGeneration = 0L
    private var stopGeneration = 0L

    /** Test hook that can suspend before a GATT refresh request is recorded. */
    var beforeGattCacheInvalidation: suspend (String) -> Unit = {}

    /**
     * The address a pending GATT cache refresh is armed for, or null when no request is pending. Selection changes and
     * restores clear a refresh bound to another radio, while a reselection of its target preserves it.
     */
    val gattCacheInvalidationRequestedFor: String?
        get() = gattCacheInvalidationRequestedForState.value

    val gattCacheInvalidationRequested: Boolean
        get() = gattCacheInvalidationRequestedFor != null

    private fun selectedTarget(address: String?): String? = address?.takeUnless {
        it.isBlank() || it == NO_DEVICE_SELECTED
    }

    private fun clearMismatchedGattCacheInvalidation(address: String?) {
        val selected = selectedTarget(address)
        val request = gattCacheInvalidationRequestedForState.value
        if (request != null && request != selected) gattCacheInvalidationRequestedForState.value = null
    }

    /**
     * Publishes the fake's selection and advances its generation when the target changes or is deselected. A non-null
     * reselection of the same target preserves pending refresh ownership, while an address move or deselect ends it.
     * [stopLink] marks a selection switch that also stops the previous link, matching the controller's switch path.
     */
    private fun publishSelection(address: String?, stopLink: Boolean) {
        val previous = selectedTarget(selectedDeviceAddress)
        val selected = selectedTarget(address)
        if (selected == null || selected != previous) {
            selectionGeneration++
            if (stopLink) stopGeneration++
        }
        selectedDeviceAddress = address
        lastSetDeviceAddress = address
        clearMismatchedGattCacheInvalidation(address)
    }

    /**
     * Arms the refresh for [address] only when no selection switch or stop happened while the hook suspended, as the
     * shared service rejects an arm overtaken by a selection change or stop.
     */
    private suspend fun armGattCacheInvalidation(address: String) {
        val selectionAtArm = selectionGeneration
        val stopAtArm = stopGeneration
        beforeGattCacheInvalidation(address)
        if (selectionGeneration != selectionAtArm || stopGeneration != stopAtArm) return
        gattCacheInvalidationRequestedForState.value = address
    }

    override val sessionGeneration: StateFlow<Long>
        field: MutableStateFlow<Long> = mutableStateFlow(0L)

    private val selectedDeviceAddressState = MutableStateFlow<String?>(null)

    override val currentDeviceAddressFlow: StateFlow<String?> = selectedDeviceAddressState

    override val activeSession: StateFlow<RadioSessionContext?>
        field: MutableStateFlow<RadioSessionContext?> = mutableStateFlow(null)

    private val deviceSwitchMutex = Mutex()

    /** Test hook that can suspend while a conditional local-configuration restore owns device selection. */
    var beforeRestoreLocalConfiguration: suspend () -> Unit = {}

    /** Test hook that can suspend before a factory reset is recorded. */
    var beforeFactoryReset: suspend () -> Unit = {}

    /** Device identity currently owned by the conditional restore seam. */
    var selectedDeviceAddress: String?
        get() = selectedDeviceAddressState.value
        set(value) {
            selectedDeviceAddressState.value = value
        }

    /**
     * The one flash whose restore is authorized, with the selection snapshot [beginFirmwareUpdate] took — the same
     * untouched-selection allowance and stale-release downgrade the real controller enforces, so view-model tests
     * exercise the production rule: a release that found another radio live keeps the replace path but loses the
     * deselected-restore path.
     */
    private data class FirmwareRestoreGrant(
        val address: String,
        val authorization: FirmwareUpdateAuthorization,
        val preFlashSelection: String?,
        val preFlashSelectionWrites: Long,
        val released: Boolean = false,
    )

    private var firmwareRestoreGrant: FirmwareRestoreGrant? = null
    private var nextFirmwareUpdateAuthorization = 0L
    private var userSelectionWrites = 0L

    /** One recorded [restoreAfterFirmwareUpdate] call. */
    data class FirmwareRestoreCall(
        val address: String,
        val authorization: FirmwareUpdateAuthorization?,
        val refreshGattCache: Boolean,
    )

    val firmwareRestoreCalls = mutableListOf<FirmwareRestoreCall>()
    val beginFirmwareUpdateCalls = mutableListOf<String>()
    var releaseForFirmwareUpdateCalls = 0
        private set

    /** Test hook run under the device-switch lock before an ownership admission check. */
    var beforeAdmitRadioOwnership: suspend () -> Unit = {}

    /** Deterministic test hook invoked inside every [requestRebootOta] call with the request parameters. */
    var onRequestRebootOta: suspend (destNum: Int, mode: Int, hash: ByteArray?) -> Unit = { _, _, _ -> }

    init {
        registerResetAction {
            connectionState.value = ConnectionState.Disconnected
            sentPackets.clear()
            sentQueuedClaims.clear()
            sentAdmittedSourceLog.value = emptyList()
            favoritedNodes.clear()
            sentSharedContacts.clear()
            factoryResetCalls.clear()
            factoryResetResolvedSessions.clear()
            factoryResetFailure = null
            localNodeNum = null
            displayMirrorCalls.clear()
            displayFrameRequests = 0
            inputEvents.clear()
            inputTouches.clear()
            configWrites.clear()
            channelWrites.clear()
            settingsOperations.clear()
            fixedPositions.clear()
            moduleConfigWrites.clear()
            ownerWrites.clear()
            adminRequests.clear()
            nextPacketId = 1
            editSettingsDestinations.clear()
            adminOperations.clear()
            failEditSettingsBegin = false
            onEditSettingsCommitted = {}
            onSetFixedPosition = { _, _ -> }
            onStandaloneModuleConfig = {}
            onStandaloneConfig = {}
            throwOnSend = false
            rejectOnSend = false
            onSendMessage = {}
            onSendSharedContact = {}
            throwOnSetLocalConfig = false
            rejectLocalChannelWritesRemaining = 0
            requestNeighborInfoFailure = null
            setFavoriteFailure = null
            sendSharedContactFailure = null
            onSetFavoriteOn = {}
            favoriteAdmissions.clear()
            sharedContactAdmissions.clear()
            neighborInfoRequests.clear()
            nodeRequests.clear()
            onNodeRequest = { NodeRequest.NONE }
            reactions.clear()
            sendReactionFailure = null
            removedNodeNums.clear()
            removeByNodenumFailure = null
            failChannelWriteAfter = null
            lastSetDeviceAddress = null
            connectSelectedAddress = null
            lastSetOwnerUser = null
            editSettingsCalled = false
            startProvideLocationCalled = false
            stopProvideLocationCalled = false
            onRequestRebootOta = { _, _, _ -> }
            gattCacheInvalidationRequestedForState.value = null
            beforeGattCacheInvalidation = {}
            beforeFactoryReset = {}
            beforeRestoreLocalConfiguration = {}
            beforeAdmitRadioOwnership = {}
            firmwareRestoreGrant = null
            nextFirmwareUpdateAuthorization = 0L
            userSelectionWrites = 0L
            onActiveSessionAdmitted = null
            firmwareRestoreCalls.clear()
            beginFirmwareUpdateCalls.clear()
            releaseForFirmwareUpdateCalls = 0
            selectedDeviceAddress = null
            activeSession.value = null
            sessionGeneration.value = 0L
        }
    }

    override suspend fun sendMessage(packet: DataPacket) {
        prepareSend(packet)
        recordSent(packet, source = null)
    }

    override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
        prepareSend(claim.packet)
        sentQueuedClaims.add(claim)
        recordSent(claim.packet, claim.source)
    }

    private suspend fun prepareSend(packet: DataPacket) {
        onSendMessage(packet)
        if (throwOnSend) error("Fake send failure")
        if (rejectOnSend) throw RadioRequestRejectedException("Data packet")
    }

    private fun recordSent(packet: DataPacket, source: DatabaseSource?) {
        sentPackets.add(packet)
        sentAdmittedSourceLog.update { it + source }
    }

    override fun clearClientNotification() {
        clientNotification.value = null
    }

    override suspend fun setFavorite(nodeNum: Int, favorite: Boolean) {
        setFavoriteFailure?.let { throw it }
        if (favorite) favoritedNodes.add(nodeNum) else favoritedNodes.remove(nodeNum)
    }

    override suspend fun setFavoriteOn(
        session: RadioSessionContext,
        source: DatabaseSource,
        node: Node,
        favorite: Boolean,
    ): Boolean {
        if (activeSession.value != session) return false
        onSetFavoriteOn(node.num)
        setFavoriteFailure?.let { throw it }
        if (favorite) favoritedNodes.add(node.num) else favoritedNodes.remove(node.num)
        favoriteAdmissions += FavoriteAdmission(session, source, node.num, favorite)
        return true
    }

    override suspend fun sendSharedContact(nodeNum: Int): Boolean {
        onSendSharedContact(nodeNum)
        sendSharedContactFailure?.let { throw it }
        sentSharedContacts.add(nodeNum)
        return true
    }

    override suspend fun sendSharedContactOn(
        session: RadioSessionContext,
        source: DatabaseSource,
        node: Node,
    ): Boolean {
        if (activeSession.value != session) return false
        onSendSharedContact(node.num)
        sendSharedContactFailure?.let { throw it }
        sentSharedContacts.add(node.num)
        sharedContactAdmissions += SharedContactAdmission(session, source, node.num)
        return true
    }

    override suspend fun setIgnored(nodeNum: Int, ignored: Boolean) {}

    override suspend fun toggleMuted(nodeNum: Int) {}

    override suspend fun sendReaction(emoji: String, replyId: Int, contactKey: String, source: DatabaseSource?) {
        reactions += ReactionSend(emoji, replyId, contactKey, source)
        sendReactionFailure?.let { throw it }
    }

    override suspend fun importContact(contact: org.meshtastic.proto.SharedContact) {}

    override suspend fun refreshMetadata(destNum: Int): NodeRequest = nodeRequest("refreshMetadata", destNum)

    private fun recordNodeRequest(
        kind: String,
        destNum: Int,
        detail: Any? = null,
        channelIndex: Int? = null,
    ): NodeRequestCall = NodeRequestCall(kind, destNum, detail, channelIndex).also { nodeRequests += it }

    private suspend fun nodeRequest(
        kind: String,
        destNum: Int,
        detail: Any? = null,
        channelIndex: Int? = null,
    ): NodeRequest = onNodeRequest(recordNodeRequest(kind, destNum, detail, channelIndex))

    override fun newRemoteShellSessionId(): Int? = null

    override suspend fun sendRemoteShell(destNum: Int, frame: org.meshtastic.proto.RemoteShell) {}

    val displayMirrorCalls = mutableListOf<Boolean>()
    var displayFrameRequests = 0
    val inputEvents = mutableListOf<Int>()

    /** Every input event as (eventCode, touchX, touchY). */
    val inputTouches = mutableListOf<Triple<Int, Int, Int>>()

    override fun setDisplayMirror(enabled: Boolean) {
        displayMirrorCalls += enabled
    }

    override fun requestDisplayFrame() {
        displayFrameRequests++
    }

    override fun sendInputEvent(eventCode: Int, kbChar: Int, touchX: Int, touchY: Int) {
        inputEvents += eventCode
        inputTouches += Triple(eventCode, touchX, touchY)
    }

    override suspend fun setLocalConfig(config: Config) {
        if (throwOnSetLocalConfig) error("Fake local config write failure")
        configWrites.add(ConfigWrite(destination = null, config = config))
        settingsOperations.add(SettingsOperation.SetConfig(config))
    }

    /** Recorded like a [setLocalConfig] write; it does not check [session]. */
    override suspend fun setLocalConfigOn(session: RadioSessionContext, config: Config): AdminResult<Unit> {
        configWrites.add(ConfigWrite(destination = null, config = config))
        settingsOperations.add(SettingsOperation.SetConfig(config))
        return writeResult
    }

    override suspend fun setLocalChannel(channel: Channel) {
        if (rejectLocalChannelWritesRemaining > 0) {
            rejectLocalChannelWritesRemaining--
            throw RadioRequestRejectedException("Local channel")
        }
        failChannelWriteAfter?.let { if (channelWrites.size >= it) error("Fake channel write failure") }
        channelWrites.add(ChannelWrite(destination = null, channel = channel))
        settingsOperations.add(SettingsOperation.SetChannel(channel))
    }

    override suspend fun restoreLocalConfiguration(
        expectedDeviceAddress: String?,
        config: Config,
        primaryChannel: Channel?,
    ): Boolean = deviceSwitchMutex.withLock {
        if (expectedDeviceAddress == null || selectedDeviceAddress != expectedDeviceAddress) return@withLock false
        beforeRestoreLocalConfiguration()
        primaryChannel?.let { channel -> setLocalChannel(channel) }
        setLocalConfig(config)
        true
    }

    override suspend fun setOwner(destNum: Int, user: User): AdminResult<Unit> {
        lastSetOwnerUser = user
        ownerWrites.add(OwnerWrite(destination = destNum.takeUnless { it == 0 }, user = user))
        adminOperations.add("owner")
        recordAdminRequest("setOwner", destNum, user, packetId = null)
        return writeResult
    }

    override suspend fun setHamMode(destNum: Int, hamParameters: HamParameters): AdminResult<Unit> {
        recordAdminRequest("setHamMode", destNum, hamParameters, packetId = null)
        return writeResult
    }

    override suspend fun setConfig(destNum: Int, config: Config): AdminResult<Unit> {
        recordAdminRequest("setConfig", destNum, config, packetId = null)
        recordConfigWrite(destNum, config, invokeStandaloneHook = true)
        return writeResult
    }

    override suspend fun setModuleConfig(destNum: Int, config: ModuleConfig): AdminResult<Unit> {
        recordAdminRequest("setModuleConfig", destNum, config, packetId = null)
        recordModuleConfigWrite(destNum, config, invokeStandaloneHook = true)
        return writeResult
    }

    private fun recordAdminRequest(kind: String, destNum: Int, payload: Any?, packetId: Int?) {
        adminRequests.add(AdminRequest(kind, destNum, payload, packetId))
    }

    /** What every admin write answers. */
    var writeResult: AdminResult<Unit> = AdminResult.Success(Unit)

    /** Every read times out. */
    private fun <T> read(kind: String, destNum: Int, payload: Any?): AdminResult<T> {
        recordAdminRequest(kind, destNum, payload, packetId = null)
        return AdminResult.Timeout
    }

    private suspend fun recordConfigWrite(destNum: Int, config: Config, invokeStandaloneHook: Boolean) {
        configWrites.add(ConfigWrite(destination = destNum.takeUnless { it == 0 }, config = config))
        settingsOperations.add(SettingsOperation.SetConfig(config))
        adminOperations.add("config:update")
        if (invokeStandaloneHook) onStandaloneConfig(config)
    }

    private suspend fun recordModuleConfigWrite(destNum: Int, config: ModuleConfig, invokeStandaloneHook: Boolean) {
        moduleConfigWrites.add(ModuleConfigWrite(destination = destNum.takeUnless { it == 0 }, config = config))
        adminOperations.add("module:update")
        if (invokeStandaloneHook) onStandaloneModuleConfig(config)
    }

    override suspend fun setRemoteChannel(destNum: Int, channel: Channel): AdminResult<Unit> {
        failChannelWriteAfter?.let { if (channelWrites.size >= it) error("Fake channel write failure") }
        channelWrites.add(ChannelWrite(destination = destNum.takeUnless { it == 0 }, channel = channel))
        settingsOperations.add(SettingsOperation.SetChannel(channel))
        adminOperations.add("channel:${channel.index}")
        recordAdminRequest("setRemoteChannel", destNum, channel, packetId = null)
        return writeResult
    }

    override suspend fun setFixedPosition(destNum: Int, position: Position) {
        recordAdminRequest("setFixedPosition", destNum, position, packetId = null)
        onSetFixedPosition(destNum, position)
        fixedPositions.add(position)
        adminOperations.add("fixed-position")
    }

    override suspend fun setRingtone(destNum: Int, ringtone: String) {
        recordAdminRequest("setRingtone", destNum, ringtone, packetId = null)
    }

    override suspend fun playRingtone(destNum: Int) {
        recordAdminRequest("playRingtone", destNum, payload = null, packetId = null)
    }

    override suspend fun setCannedMessages(destNum: Int, messages: String) {
        recordAdminRequest("setCannedMessages", destNum, messages, packetId = null)
    }

    override suspend fun setTime(destNum: Int): AdminResult<Unit> = writeResult

    /** What the remote node-DB writes return, standing in for the remote node's acknowledgement. */
    var remoteNodeDbAck: Boolean = true

    /** Answers one remote node-DB write by its recorded kind, in place of [remoteNodeDbAck]. */
    var remoteNodeDbAckFor: (suspend (kind: String) -> Boolean)? = null

    private suspend fun remoteAck(kind: String): Boolean = remoteNodeDbAckFor?.invoke(kind) ?: remoteNodeDbAck

    override suspend fun addRemoteContact(destNum: Int, contact: SharedContact): Boolean {
        recordAdminRequest("addRemoteContact", destNum, contact, packetId = null)
        return remoteAck("addRemoteContact")
    }

    override suspend fun setRemoteFavorite(destNum: Int, nodeNum: Int, favorite: Boolean): Boolean {
        val kind = if (favorite) "setRemoteFavorite" else "removeRemoteFavorite"
        recordAdminRequest(kind, destNum, nodeNum, packetId = null)
        return remoteAck(kind)
    }

    override suspend fun setRemoteIgnored(destNum: Int, nodeNum: Int, ignored: Boolean): Boolean {
        val kind = if (ignored) "setRemoteIgnored" else "removeRemoteIgnored"
        recordAdminRequest(kind, destNum, nodeNum, packetId = null)
        return remoteAck(kind)
    }

    override suspend fun removeRemoteNode(destNum: Int, nodeNum: Int): Boolean {
        recordAdminRequest("removeRemoteNode", destNum, nodeNum, packetId = null)
        return remoteAck("removeRemoteNode")
    }

    override suspend fun getOwner(destNum: Int): AdminResult<User> = read("getOwner", destNum, payload = null)

    override suspend fun getDeviceMetadata(destNum: Int): AdminResult<DeviceMetadata> =
        read("getDeviceMetadata", destNum, payload = null)

    override suspend fun getConfig(destNum: Int, configType: Int): AdminResult<Config> =
        read("getConfig", destNum, configType)

    override suspend fun getModuleConfig(destNum: Int, moduleConfigType: Int): AdminResult<ModuleConfig> =
        read("getModuleConfig", destNum, moduleConfigType)

    override suspend fun getChannel(destNum: Int, index: Int): AdminResult<Channel> = read("getChannel", destNum, index)

    override suspend fun getRingtone(destNum: Int): AdminResult<String> = read("getRingtone", destNum, payload = null)

    override suspend fun getCannedMessages(destNum: Int): AdminResult<String> =
        read("getCannedMessages", destNum, payload = null)

    override suspend fun getDeviceConnectionStatus(destNum: Int): AdminResult<DeviceConnectionStatus> =
        read("getDeviceConnectionStatus", destNum, payload = null)

    override suspend fun reboot(destNum: Int): AdminResult<Unit> = writeResult

    override suspend fun rebootToDfu(nodeNum: Int): AdminResult<Unit> = writeResult

    override suspend fun requestRebootOta(destNum: Int, mode: Int, hash: ByteArray?) {
        onRequestRebootOta(destNum, mode, hash)
    }

    override suspend fun shutdown(destNum: Int): AdminResult<Unit> = writeResult

    /** Destination node numbers of [factoryReset] calls, for tests asserting a reset was (or was not) sent. */
    val factoryResetCalls = mutableListOf<Int>()

    /** Session used by each dispatched reset; rejected requests record nothing. */
    val factoryResetResolvedSessions = mutableListOf<RadioSessionContext?>()

    /** Failure thrown after recording a reset dispatch, for post-dispatch transport-loss tests. */
    var factoryResetFailure: Throwable? = null

    /** Local node number the local-only reset guard accepts; null refuses every destination, as production does. */
    var localNodeNum: Int? = null

    override suspend fun factoryReset(destNum: Int): AdminResult<Unit> = recordReset(activeSession.value, destNum)

    override suspend fun factoryResetOn(session: RadioSessionContext, destNum: Int): AdminResult<Unit> {
        if (destNum != localNodeNum || session != activeSession.value) return AdminResult.NodeUnreachable
        val result =
            try {
                recordReset(session, destNum)
            } catch (_: MeshtasticException) {
                // CancellationException is not a MeshtasticException and still propagates to the caller.
                AdminResult.Timeout
            }
        return when {
            // A hook that replaced the session refused the reset before dispatch; the Timeout mapping is for an
            // unconfirmed outcome once the dispatch has started.
            session != activeSession.value -> AdminResult.NodeUnreachable

            result == AdminResult.NodeUnreachable -> AdminResult.Timeout

            else -> result
        }
    }

    private suspend fun recordReset(session: RadioSessionContext?, destNum: Int): AdminResult<Unit> {
        beforeFactoryReset()
        // The hook suspends before the dispatch, and a replacement - even at the same address - means production
        // would refuse: return without recording instead of confirming a reset the session never receives.
        if (session != activeSession.value) return AdminResult.NodeUnreachable
        factoryResetResolvedSessions += session
        factoryResetCalls += destNum
        factoryResetFailure?.let { throw it }
        return writeResult
    }

    /** Test hook invoked whenever a fresh session is admitted or replaces the active one. */
    var onActiveSessionAdmitted: ((RadioSessionContext) -> Unit)? = null

    /**
     * Revokes the active session and admits a replacement at the same selected address, as the service can without the
     * device-switch mutex: a controller-side ownership check cannot see it happen.
     */
    fun replaceSessionAtSameAddress() {
        val current = activeSession.value ?: error("replaceSessionAtSameAddress needs an active session to replace")
        sessionGeneration.value += 1
        val replacement = RadioSessionContext(sessionGeneration.value, current.address)
        activeSession.value = replacement
        onActiveSessionAdmitted?.invoke(replacement)
    }

    override suspend fun nodedbReset(destNum: Int, preserveFavorites: Boolean): AdminResult<Unit> = writeResult

    override suspend fun removeByNodenum(nodeNum: Int) {
        removedNodeNums += nodeNum
        removeByNodenumFailure?.let { throw it }
    }

    override suspend fun requestPosition(destNum: Int, currentPosition: Position, channelIndex: Int?): NodeRequest =
        nodeRequest("requestPosition", destNum, currentPosition, channelIndex)

    override suspend fun requestUserInfo(destNum: Int, channelIndex: Int?): NodeRequest =
        nodeRequest("requestUserInfo", destNum, channelIndex = channelIndex)

    override suspend fun requestTraceroute(destNum: Int, channelIndex: Int?): NodeRequest =
        nodeRequest("requestTraceroute", destNum, channelIndex = channelIndex)

    override suspend fun requestTelemetry(destNum: Int, type: TelemetryType): NodeRequest =
        nodeRequest("requestTelemetry", destNum, type)

    override suspend fun requestNeighborInfo(destNum: Int): NodeRequest {
        neighborInfoRequests += destNum
        val call = recordNodeRequest("requestNeighborInfo", destNum)
        requestNeighborInfoFailure?.let { throw it }
        return onNodeRequest(call)
    }

    private fun Throwable.containsCauseIdentity(expected: Throwable): Boolean {
        val visited = mutableListOf<Throwable>()
        var current: Throwable? = this
        while (current != null && visited.none { it === current }) {
            if (current === expected) break
            visited += current
            current = current.cause
        }
        return current === expected
    }

    @Suppress("SuspendFunSwallowedCancellation") // mirrors production: the failure is held until the commit
    override suspend fun editSettings(destNum: Int, block: suspend AdminEditScope.() -> Unit) {
        editSettingsDestinations.add(destNum)
        editSettingsCalled = true
        if (failEditSettingsBegin) {
            throw EditSettingsTransactionException("Device rejected or timed out while sending edit-settings begin")
        }
        adminOperations.add("begin")
        val scope =
            object : AdminEditScope {
                override suspend fun setOwner(user: User) = this@FakeRadioController.setOwner(destNum, user).let {}

                override suspend fun setConfig(config: Config) =
                    recordConfigWrite(destNum, config, invokeStandaloneHook = false)

                override suspend fun setModuleConfig(config: ModuleConfig) =
                    recordModuleConfigWrite(destNum, config, invokeStandaloneHook = false)

                override suspend fun setChannel(channel: Channel) = setRemoteChannel(destNum, channel).let {}

                override suspend fun setFixedPosition(position: Position) =
                    this@FakeRadioController.setFixedPosition(destNum, position)
            }
        // Production has no firmware abort boundary: once begin is accepted, commit must still close the edit session
        // after a block failure. Preserve that failure while attempting the same non-cancellable commit boundary here.
        val blockResult = runCatching { scope.block() }
        val commitResult = runCatching {
            kotlinx.coroutines.withContext(NonCancellable) {
                adminOperations.add("commit")
                onEditSettingsCommitted()
            }
        }

        blockResult.exceptionOrNull()?.let { blockFailure ->
            commitResult
                .exceptionOrNull()
                ?.takeUnless { it.containsCauseIdentity(blockFailure) }
                ?.let(blockFailure::addSuppressed)
            throw blockFailure
        }
        commitResult.getOrThrow()
    }

    override suspend fun editLocalSettings(block: suspend AdminEditScope.() -> Unit) = editSettings(0, block)

    override fun generatePacketId(): Int = nextPacketId

    override fun startProvideLocation() {
        startProvideLocationCalled = true
    }

    override fun stopProvideLocation() {
        stopProvideLocationCalled = true
    }

    override suspend fun connectSelected(expectedDeviceAddress: String) {
        deviceSwitchMutex.withLock { connectSelectedAddress = expectedDeviceAddress }
    }

    override suspend fun setDeviceAddress(address: String) = deviceSwitchMutex.withLock {
        firmwareRestoreGrant = null
        userSelectionWrites++
        // Production keeps a connected same-address reselect on the transport's no-op path, which leaves the live
        // session standing while the grant invalidation and the user-selection count still apply. A deselection, an
        // address move, or a radio that is not connected ends the session like the production switch does.
        val sameAddressConnected =
            connectionState.value is ConnectionState.Connected &&
                selectedTarget(address) != null &&
                selectedDeviceAddress == address
        if (!sameAddressConnected) activeSession.value = null
        publishSelection(address, stopLink = true)
    }

    override suspend fun beginFirmwareUpdate(address: String): FirmwareUpdateAuthorization =
        deviceSwitchMutex.withLock {
            beginFirmwareUpdateCalls += address
            val authorization = FirmwareUpdateAuthorization(++nextFirmwareUpdateAuthorization)
            firmwareRestoreGrant =
                FirmwareRestoreGrant(
                    address = address,
                    authorization = authorization,
                    preFlashSelection = selectedDeviceAddress,
                    preFlashSelectionWrites = userSelectionWrites,
                )
            authorization
        }

    override suspend fun releaseForFirmwareUpdate(authorization: FirmwareUpdateAuthorization) {
        deviceSwitchMutex.withLock {
            releaseForFirmwareUpdateCalls++
            val grant = firmwareRestoreGrant ?: return@withLock
            if (grant.authorization != authorization) return@withLock
            val live = selectedDeviceAddress
            if (live != grant.address && !live.isNullOrBlank() && live != NO_DEVICE_SELECTED) {
                firmwareRestoreGrant = grant.copy(released = true)
                return@withLock
            }
            activeSession.value = null
            publishSelection(NO_DEVICE_SELECTED, stopLink = true)
        }
    }

    override suspend fun restoreAfterFirmwareUpdate(
        address: String,
        authorization: FirmwareUpdateAuthorization?,
        refreshGattCache: Boolean,
    ): Boolean = deviceSwitchMutex.withLock {
        firmwareRestoreCalls += FirmwareRestoreCall(address, authorization, refreshGattCache)
        val live = selectedDeviceAddress
        val deselected = live.isNullOrBlank() || live == NO_DEVICE_SELECTED
        if (!deselected && live != address) {
            val grant = firmwareRestoreGrant
            val untouchedPreFlashSelection =
                grant != null &&
                    grant.address == address &&
                    grant.authorization == authorization &&
                    !grant.preFlashSelection.isNullOrBlank() &&
                    grant.preFlashSelection != NO_DEVICE_SELECTED &&
                    grant.preFlashSelection == live &&
                    grant.preFlashSelectionWrites == userSelectionWrites
            if (!untouchedPreFlashSelection) return@withLock false
        }
        if (deselected && DeviceAddress.parse(address)?.interfaceId != InterfaceId.SERIAL) {
            val grant = firmwareRestoreGrant
            if (grant == null || grant.released || grant.address != address || grant.authorization != authorization) {
                return@withLock false
            }
        }
        val switchingSelection = live != address
        if (switchingSelection) stopGeneration++
        val armGattRefresh = refreshGattCache && address.isBluetoothAddress
        if (armGattRefresh) {
            armGattCacheInvalidation(address)
        }
        publishSelection(address, stopLink = false)
        if (connectionState.value is ConnectionState.Connected) admitActiveSession()
        val grant = firmwareRestoreGrant
        if (grant != null && grant.address == address && grant.authorization == authorization) {
            firmwareRestoreGrant = null
        }
        true
    }

    override suspend fun admitRadioOwnership(
        expectedAddress: String,
        expectedSessionGeneration: Long?,
    ): RadioOwnership? {
        deviceSwitchMutex.lock()
        var handedOff = false
        try {
            beforeAdmitRadioOwnership()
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
        val session = activeSession.value
        val ownedSelection = selectedDeviceAddress == expectedAddress
        val ownedSession =
            if (expectedSessionGeneration == null) {
                true
            } else {
                session != null && session.address == expectedAddress && session.generation == expectedSessionGeneration
            }
        return ownedSelection && ownedSession
    }

    override suspend fun requestGattCacheInvalidationOnNextConnect(address: String) {
        armGattCacheInvalidation(address)
    }

    // --- Helper methods for testing ---

    fun setConnectionState(state: ConnectionState) {
        connectionState.value = state
        if (state is ConnectionState.Connected) {
            admitActiveSession()
        } else {
            activeSession.value = null
        }
    }

    private fun admitActiveSession() {
        val address = selectedTarget(selectedDeviceAddress) ?: return
        if (activeSession.value?.address != address) {
            sessionGeneration.value += 1
            val session = RadioSessionContext(sessionGeneration.value, address)
            activeSession.value = session
            onActiveSessionAdmitted?.invoke(session)
        }
    }

    fun setActiveSession(context: RadioSessionContext?) {
        activeSession.value = context
        sessionGeneration.value = context?.generation ?: sessionGeneration.value
        if (context != null) onActiveSessionAdmitted?.invoke(context)
    }

    fun setSessionGeneration(generation: Long) {
        sessionGeneration.value = generation
    }

    fun setClientNotification(notification: ClientNotification?) {
        clientNotification.value = notification
    }
}
