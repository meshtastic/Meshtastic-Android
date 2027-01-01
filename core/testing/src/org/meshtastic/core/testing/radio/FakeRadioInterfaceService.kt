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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.NO_DEVICE_SELECTED
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.core.repository.CarriedGattCacheRefresh
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.isReadyFor
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.sdk.AdminApi
import org.meshtastic.sdk.AdminSessionStatus
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient
import kotlin.concurrent.Volatile

/**
 * A test double for [RadioInterfaceService] that provides an in-memory implementation. Address selection remains
 * separate from session admission: [connect] publishes a fresh monotonically increasing session generation. Tests that
 * need a connection state use [FakeServiceRepository.connectionState], which the real service publishes to.
 */
@Suppress("TooManyFunctions")
class FakeRadioInterfaceService(val serviceScope: CoroutineScope = MainScope()) : RadioInterfaceService {

    override val supportedDeviceTypes: List<DeviceType> = emptyList()

    override val currentDeviceAddressFlow: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(null)

    override val linkAdmission: StateFlow<LinkAdmissionState>
        field: MutableStateFlow<LinkAdmissionState> = MutableStateFlow(LinkAdmissionState.Pending(null))

    /** Test hook: sets link admission directly to exercise stale or mismatched states. */
    fun setLinkAdmission(state: LinkAdmissionState) {
        linkAdmission.value = state
    }

    /** The one startup scope whose admission claim may take ownership; mirrors the real service's guard. */
    private var startupScope: CoroutineScope? = null

    /** Every scope a successful [installStartupScope] installed, in call order. */
    val installedStartupScopes = mutableListOf<CoroutineScope>()

    /** Every [claimStartupAdmission] request, in call order. */
    val startupAdmissionClaims = mutableListOf<StartupAdmissionClaim>()

    data class StartupAdmissionClaim(
        val address: String,
        val startupGeneration: Long,
        val startupScope: CoroutineScope?,
    )

    override var lifecycleStopGeneration: Long = 0L
        private set

    /** Incremented on an accepted deselection or address move so a refresh arm queued across it is dropped. */
    private var selectionGeneration = 0L

    /**
     * Incremented when a lifecycle stop or a [disconnect] completes, so a refresh arm that ran inside either is
     * dropped, as the shared service's stop generation does.
     */
    private var stopGeneration = 0L

    override fun stopLinkAdmission() {
        startupScope = null
        lifecycleStopGeneration++
        stopGeneration++
        gattCacheInvalidationRequest.value = null
        linkAdmission.value = LinkAdmissionState.Stopped
    }

    override fun installStartupScope(scope: CoroutineScope, isCurrentStartupScope: () -> Boolean): Boolean {
        if (!isCurrentStartupScope()) {
            return false
        }
        startupScope = scope
        installedStartupScopes += scope
        if (linkAdmission.value == LinkAdmissionState.Stopped) {
            linkAdmission.value = LinkAdmissionState.Pending(null)
        }
        return true
    }

    override fun beginLinkAdmission(address: String?) {
        linkAdmission.value = LinkAdmissionState.Pending(address)
    }

    override fun completeLinkAdmission(address: String) {
        linkAdmission.value = LinkAdmissionState.Ready(address)
    }

    override fun failLinkAdmission(address: String?) {
        linkAdmission.value = LinkAdmissionState.Failed(address)
    }

    override fun transitionLinkAdmission(expectedCurrent: LinkAdmissionState, next: LinkAdmissionState): Boolean {
        if (linkAdmission.value != expectedCurrent) return false
        linkAdmission.value = next
        return true
    }

    override fun claimLinkAdmission(next: LinkAdmissionState): LinkAdmissionState? {
        val current = linkAdmission.value
        if (current == LinkAdmissionState.Stopped) return null
        linkAdmission.value = next
        return current
    }

    override fun claimStartupAdmission(
        address: String,
        startupGeneration: Long,
        startupScope: CoroutineScope?,
    ): Boolean {
        startupAdmissionClaims += StartupAdmissionClaim(address, startupGeneration, startupScope)
        val current = linkAdmission.value
        val readyForAnotherRadio = current is LinkAdmissionState.Ready && current.address != address
        if (
            this.startupScope !== startupScope ||
            current == LinkAdmissionState.Stopped ||
            readyForAnotherRadio ||
            currentDeviceAddressFlow.value != address
        ) {
            return false
        }
        linkAdmission.value = LinkAdmissionState.Pending(address, startupGeneration)
        return true
    }

    override val sessionGeneration: StateFlow<Long>
        field: MutableStateFlow<Long> = MutableStateFlow(0L)

    override val activeSession: StateFlow<RadioSessionContext?>
        field: MutableStateFlow<RadioSessionContext?> = MutableStateFlow(null)

    private class OpenFakeSession(val context: RadioSessionContext, val scope: CoroutineScope)

    @Volatile private var open: OpenFakeSession? = null

    private fun openFor(session: RadioSessionContext): OpenFakeSession? = open?.takeIf {
        it.context == session && it.scope.isActive
    }

    /** Answers [isSessionActive] in place of the admitted-session model when set. */
    var sessionActiveResolver: ((RadioSessionContext) -> Boolean)? = null

    /** Answers [sessionScope] in place of the admitted-session model when set. */
    var sessionScopeResolver: ((RadioSessionContext) -> CoroutineScope?)? = null

    override fun isSessionActive(session: RadioSessionContext): Boolean =
        sessionActiveResolver?.invoke(session) ?: (openFor(session) != null)

    override fun sessionScope(session: RadioSessionContext): CoroutineScope? = sessionScopeResolver.let { resolver ->
        if (resolver != null) resolver(session) else openFor(session)?.scope
    }

    /** Makes [context] the active session (or none) without going through [connect]; [scope] runs its work. */
    fun setActiveSession(context: RadioSessionContext?, scope: CoroutineScope = serviceScope) {
        open = context?.let {
            OpenFakeSession(it, CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job])))
        }
        activeSession.value = context
    }

    fun setSessionGeneration(generation: Long) {
        sessionGeneration.value = generation
    }

    suspend fun emitConnectionError(message: String) {
        connectionError.emit(message)
    }

    suspend fun emitMeshActivity(activity: MeshActivity) {
        meshActivity.emit(activity)
    }

    override val meshActivity: Flow<MeshActivity>
        field: MutableSharedFlow<MeshActivity> = MutableSharedFlow()

    override val connectionError: Flow<String>
        field: MutableSharedFlow<String> = MutableSharedFlow()

    override val mockTransportEnabled: MutableStateFlow<Boolean> = MutableStateFlow(true)

    /** No capture asset in tests; flip per-test when exercising replay-gated behaviour. */
    override var isReplayTransportAvailable: Boolean = false

    /** Number of [connect] calls. */
    var connectCount = 0
        private set

    /** Number of [disconnect] calls. */
    var disconnectCount = 0
        private set

    /** When false, [connect] only counts, as a stub would; the session is then driven through [setActiveSession]. */
    var connectAdmitsSession = true

    /** Runs inside every [connect], so a test can log it against other collaborators' calls. */
    var onConnect: () -> Unit = {}

    /** Runs at the start of every [disconnect]. */
    var onDisconnect: suspend () -> Unit = {}

    /** Runs inside every GATT cache invalidation request, so a test can stop or drain from it; it may suspend. */
    var onRequestGattCacheInvalidation: suspend (String) -> Unit = {}

    override fun connect() {
        connectCount++
        onConnect()
        if (connectAdmitsSession && activeSession.value == null) admitSelectedSession()
    }

    override suspend fun disconnect(): CarriedGattCacheRefresh? {
        disconnectCount++
        val captured = gattCacheInvalidationRequest.value
        onDisconnect()
        revokeActiveSession()
        stopGeneration++
        // The stop hands back the request only when the one it captured at entry is still the stored one after the
        // drain: a request armed or cleared while the stop ran belongs to its own armer, never to the stop. This is
        // the identity and pending re-check the real service runs after closing its link, so a test cannot pass on
        // a transfer production does not make. The fake binds no links and re-offers nothing, so a carried request
        // always keeps its transfer budget.
        val carried = gattCacheInvalidationRequest.value?.takeIf { it === captured }
        gattCacheInvalidationRequest.value = null
        return carried?.let { CarriedGattCacheRefresh(it.address, reOffered = false) }
    }

    /** Number of [connectSelected] calls; every invocation counts, before the real service's selection check. */
    var connectSelectedCalls: Int = 0
        private set

    /** Runs inside every [connectSelected] with the requested address, when set. */
    var onConnectSelected: (suspend (String) -> Unit)? = null

    override suspend fun connectSelected(expectedDeviceAddress: String) {
        connectSelectedCalls++
        onConnectSelected?.invoke(expectedDeviceAddress)
        if (getDeviceAddress() == expectedDeviceAddress && linkAdmission.value.isReadyFor(expectedDeviceAddress)) {
            connect()
        }
    }

    override fun getDeviceAddress(): String? = currentDeviceAddressFlow.value

    /** Every address passed to [setDeviceAddress], in call order. */
    val deviceAddressRequests = mutableListOf<String?>()

    /** Answers [setDeviceAddress]; the address is stored only when this returns true. */
    var setDeviceAddressResult: (String?) -> Boolean = { true }

    override fun setDeviceAddress(deviceAddr: String?): Boolean {
        deviceAddressRequests += deviceAddr
        val accepted = setDeviceAddressResult(deviceAddr)
        if (accepted) {
            val previousSelection = selectedTarget(currentDeviceAddressFlow.value)
            val selected = selectedTarget(deviceAddr)
            currentDeviceAddressFlow.value = deviceAddr
            if (selected == null || selected != previousSelection) selectionGeneration++
            // A pending refresh belongs to its selected radio: a deselect or address move ends it, while reselecting
            // the same target keeps it, as SharedRadioInterfaceService does at selection publication.
            val request = gattCacheInvalidationRequest.value
            if (request != null && request.address != selected) {
                gattCacheInvalidationRequest.compareAndSet(request, null)
            }
            if (deviceAddr == null && linkAdmission.value != LinkAdmissionState.Stopped) {
                linkAdmission.value = LinkAdmissionState.Pending(null)
            }
        }
        return accepted
    }

    private fun selectedTarget(deviceAddr: String?): String? = deviceAddr?.takeUnless {
        it.isBlank() || it == NO_DEVICE_SELECTED
    }

    private fun admitSelectedSession() {
        val address = currentDeviceAddressFlow.value ?: return
        check(open == null) { "Cannot admit a fake transport while the previous session is still draining" }
        // Snapshot before the session publishes, as the shared service does: a request armed while the admission
        // publishes belongs to its own armer, so only the captured one can be spent by this admission.
        val captured = gattCacheInvalidationRequest.value
        val generation = sessionGeneration.value + 1
        sessionGeneration.value = generation
        val context = RadioSessionContext(generation, address)
        open =
            OpenFakeSession(
                context,
                CoroutineScope(serviceScope.coroutineContext + SupervisorJob(serviceScope.coroutineContext.job)),
            )
        activeSession.value = context
        // The admission spends the refresh bound to the radio being admitted, as the shared service ends the bound
        // request on session admission; a request for another radio or armed after the snapshot stays pending.
        if (captured != null && captured.address == address) {
            gattCacheInvalidationRequest.compareAndSet(captured, null)
        }
    }

    private suspend fun revokeActiveSession() {
        val current = open ?: return
        withContext(NonCancellable) {
            current.scope.coroutineContext.job.cancelAndJoin()
            if (open === current) {
                open = null
                activeSession.value = null
            }
        }
    }

    override fun toInterfaceAddress(interfaceId: InterfaceId, rest: String): String = "$interfaceId:$rest"

    /** The SDK client [clientForSession] hands out while a session is admitted. */
    var client: RadioClient? = null

    /** Answers every [clientForSession] request itself, active session or not; a null answer is a refusal. */
    var clientForSessionOverride: ((RadioSessionContext) -> RadioClient?)? = null

    override fun clientForSession(session: RadioSessionContext): RadioClient? {
        val answer = clientForSessionOverride
        if (answer != null) return answer(session)
        return if (isSessionActive(session)) client else null
    }

    /** What [adminForSession] returns for an active session; falls back to the [client]'s admin API when null. */
    var adminApi: AdminApi? = null

    /** Per-session admin answer for tests that bind separate admins to separate sessions. */
    var adminForSessionOverride: ((RadioSessionContext) -> AdminApi?)? = null

    /** Every session [adminForSession] was asked about, in call order. */
    val adminRequestedSessions = mutableListOf<RadioSessionContext>()

    override fun adminForSession(session: RadioSessionContext): AdminApi? {
        adminRequestedSessions += session
        if (!isSessionActive(session)) return null
        return adminForSessionOverride?.invoke(session) ?: adminApi ?: super.adminForSession(session)
    }

    /** Answers [adminSessionStatus] per node. */
    var adminSessionStatusFor: (NodeId) -> Flow<AdminSessionStatus> = { flowOf(AdminSessionStatus.NoSession) }

    override fun adminSessionStatus(node: NodeId): Flow<AdminSessionStatus> = adminSessionStatusFor(node)

    /** Every session passed to [requestNodeDbRefresh], in call order. */
    val nodeDbRefreshRequests = mutableListOf<RadioSessionContext>()

    /** What [requestNodeDbRefresh] answers. */
    var nodeDbRefreshAccepted = false

    override fun requestNodeDbRefresh(session: RadioSessionContext): Boolean {
        nodeDbRefreshRequests += session
        return nodeDbRefreshAccepted
    }

    override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? =
        clientForSession(session)?.sendPaced(packet)

    override fun tryLockdown(session: RadioSessionContext, auth: LockdownAuth): Boolean = isSessionActive(session)

    /** How many received frames were reported through [reportReceiveActivity]. */
    var receiveActivityReports = 0
        private set

    override fun reportReceiveActivity() {
        receiveActivityReports++
    }

    /** How many outbound packets were reported through [reportSendActivity]. */
    var sendActivityReports = 0
        private set

    override fun reportSendActivity() {
        sendActivityReports++
    }

    /** Broker messages handed to [deliverMqttProxy], in order. */
    val deliveredMqttProxyMessages = mutableListOf<MqttClientProxyMessage>()

    override suspend fun deliverMqttProxy(message: MqttClientProxyMessage): Boolean {
        deliveredMqttProxyMessages += message
        return true
    }

    /** The armed GATT cache invalidation request; identity tells a fresh arm apart from the one a stop captured. */
    private class GattCacheInvalidationRequest(val address: String)

    private val gattCacheInvalidationRequest = atomic<GattCacheInvalidationRequest?>(null)

    /** The address [requestGattCacheInvalidationOnNextConnect] armed, or null when no request is pending. */
    val gattCacheInvalidationRequestedFor: String?
        get() = gattCacheInvalidationRequest.value?.address

    override val pendingGattCacheInvalidationAddress: String?
        get() = gattCacheInvalidationRequest.value?.address

    override suspend fun requestGattCacheInvalidationOnNextConnect(
        address: String,
        expectedLifecycleStopGeneration: Long?,
        reOffered: Boolean,
    ) {
        if (expectedLifecycleStopGeneration != null && expectedLifecycleStopGeneration != lifecycleStopGeneration) {
            return
        }
        val selectionAtCall = selectionGeneration
        val stopAtCall = stopGeneration
        onRequestGattCacheInvalidation(address)
        // A stop or a disconnect that ran inside the hook overtook the arm, as the shared service re-checks after its
        // link call: the request is neither stored nor handed back by that stop.
        if (selectionGeneration != selectionAtCall || stopGeneration != stopAtCall) return
        // The fake models no link handoff, so the carried request's transfer budget has no observable effect here;
        // the parameter exists so controller flows re-arm carried requests through this same entry point.
        gattCacheInvalidationRequest.value = GattCacheInvalidationRequest(address)
    }
}
