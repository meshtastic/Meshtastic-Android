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
package org.meshtastic.core.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.sdk.AdminApi
import org.meshtastic.sdk.AdminSessionStatus
import org.meshtastic.sdk.HandshakeProgress
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient

/** Owns admission and revocation for work bound to one radio session. */
interface RadioSessionAuthority {
    /**
     * The radio session that still owns lifecycle completion, or null once teardown has joined its scope's work. The
     * session collector's inline handlers can still be finishing then; they are joined when the link closes.
     */
    val activeSession: StateFlow<RadioSessionContext?>

    /** Whether [session] still owns admission; false once teardown starts, while [activeSession] still holds it. */
    fun isSessionActive(session: RadioSessionContext): Boolean

    /**
     * The scope [session]'s work runs in while it owns admission, else null. Teardown cancels this scope and joins its
     * children before [activeSession] clears or a replacement session is admitted; a child that needs to finish (a
     * persistence unit) runs its body under `NonCancellable`.
     */
    fun sessionScope(session: RadioSessionContext): CoroutineScope?
}

/**
 * Runs [block] as a child of [session]'s scope and returns true, or false when the session is closed or closes first.
 * Teardown cancels [block]; the caller's cancellation cancels it too. A failure in [block] reaches the caller.
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun RadioSessionAuthority.runInSession(session: RadioSessionContext, block: suspend () -> Unit): Boolean {
    val scope = sessionScope(session) ?: return false
    val work =
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            if (!isActive) return@async false
            block()
            true
        }
    // join, not a catch: detekt's SuspendFunSwallowedCancellation rejects returning from a CancellationException catch.
    try {
        work.join() // throws only for a cancelled caller
    } finally {
        work.cancel() // no-op once complete; a cancelled caller cancels the block
    }
    val failure = work.getCompletionExceptionOrNull()
    // The session closed under a caller that is still running: report it. A cancellation or failure the block raised
    // while the session is open reaches the caller.
    return when {
        failure is CancellationException && !scope.isActive -> false
        failure != null -> throw failure
        else -> work.await()
    }
}

/**
 * The pending GATT cache refresh a stop carries across it: the address to re-arm and whether the request's single
 * transfer to a replacement link is already spent. A request the closing link still held spends the budget on the
 * carry, because the stop replaces that link; a request no link took yet keeps the budget for the link the reactivation
 * opens. A request that already reached its one replacement link is not carried at all.
 */
data class CarriedGattCacheRefresh(val address: String, val reOffered: Boolean)

/**
 * The selected radio and its SDK client: device selection, session admission and the per-session SDK clients.
 *
 * The SDK client owns connecting and reconnecting. This service builds one client per selected device, starts and stops
 * it, nudges it when the environment recovers, and derives [ServiceRepository.connectionState] from the client's
 * [org.meshtastic.sdk.ConnectionState] and the installed snapshot, which is what UI and features observe.
 */
@Suppress("TooManyFunctions")
interface RadioInterfaceService : RadioSessionAuthority {
    /** Captures the SDK admin API for a single active radio session. */
    fun adminForSession(session: RadioSessionContext): AdminApi? = clientForSession(session)?.admin

    /** Captures the SDK client for a single active radio session, or null once [session] no longer owns admission. */
    fun clientForSession(session: RadioSessionContext): RadioClient? = null

    /** Observes per-node admin status across radio session changes. */
    fun adminSessionStatus(node: NodeId): Flow<AdminSessionStatus> = flowOf(AdminSessionStatus.NoSession)

    /** Submits a mesh packet only while [session] owns transport admission. */
    fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? = null

    /** Queues authentication only while [session] owns the link. */
    fun tryLockdown(session: RadioSessionContext, auth: LockdownAuth): Boolean = false

    /** The device types supported by this platform's radio interface. */
    val supportedDeviceTypes: List<DeviceType>

    /** Queues a nodes-only refresh for the admitted SDK session. */
    fun requestNodeDbRefresh(session: RadioSessionContext): Boolean = false

    /** What the selected radio has sent in its running handshake, null outside one. */
    val handshakeProgress: Flow<HandshakeProgress?>
        get() = flowOf(null)

    /** Flow of the current device address. */
    val currentDeviceAddressFlow: StateFlow<String?>

    /**
     * Monotonically increasing generation bumped on every app session, one per SDK session, a reconnect included.
     * Consumers use this to discard state retained from a previous session. Stub implementations expose a constant zero
     * flow.
     */
    val sessionGeneration: StateFlow<Long>

    /**
     * Whether the virtual demo transports may be offered and bound right now.
     *
     * @see RadioLinks.mockTransportEnabled
     */
    val mockTransportEnabled: StateFlow<Boolean>

    /**
     * Whether this build carries the packet capture the replay transport needs. False means selecting a replay address
     * would fall back to the plain mock, so callers offering a replay device must hide it.
     */
    val isReplayTransportAvailable: Boolean

    /** Flow of radio activity events. */
    val meshActivity: Flow<MeshActivity>

    /** Reports one frame received from the radio on [meshActivity]. */
    fun reportReceiveActivity() = Unit

    /** Reports one packet the app queued for the radio on [meshActivity]. */
    fun reportSendActivity() = Unit

    /** Hands a broker message to the active session's MQTT client proxy; false when no session can take it. */
    suspend fun deliverMqttProxy(message: MqttClientProxyMessage): Boolean = false

    /**
     * Whether startup or an explicit selection has prepared the selected radio's link for admission.
     *
     * Admission is [LinkAdmissionState.Pending] until the startup owner finishes database activation, cached-node
     * loading, and any pending disconnect drain for the selected radio, then becomes [LinkAdmissionState.Ready] for
     * that address, or [LinkAdmissionState.Failed] when preparation fails.
     */
    val linkAdmission: StateFlow<LinkAdmissionState>

    /**
     * Connects the selected radio once link admission is ready: starts its client, or asks a client waiting out a
     * reconnect backoff to try now. A client that failed or was disconnected is replaced by a fresh one.
     */
    fun connect()

    /**
     * Connects the radio selected when the caller read it, unless the selection moved or link admission is not ready
     * for it: starts its client, or asks a client waiting out a reconnect backoff to try now, replacing one that failed
     * or stopped. The selection and admission are checked under the link lock, so a request overtaken by a selection
     * change, a deselection, or pending/failed activation returns with no side effects. Returns once the client is
     * admitted; the connection handshake itself is not awaited.
     */
    suspend fun connectSelected(expectedDeviceAddress: String)

    /**
     * Closes admission on service teardown without treating a retained selection as a startup in progress, and ends the
     * installed startup scope: no claim from a scope installed before the teardown can take admission afterwards. Also
     * invalidates earlier work: increments [lifecycleStopGeneration] and clears any pending GATT cache refresh request.
     */
    fun stopLinkAdmission()

    /**
     * Monotonic count of explicit lifecycle stops ([stopLinkAdmission]). A caller that starts work which may re-arm a
     * GATT cache refresh after a transport handoff captures this before the stop can land and passes it to
     * [requestGattCacheInvalidationOnNextConnect]; a stop that lands before the arm is accepted rejects the arm.
     */
    val lifecycleStopGeneration: Long

    /**
     * Installs [scope] as the one startup whose admission claim can take ownership, and raises a closed admission to
     * [LinkAdmissionState.Pending] so that claim can — but only while [isCurrentStartupScope] still holds, evaluated
     * read-only inside the same critical section as the write: a scope the service has already replaced or torn down
     * must not install, so a superseded startup preempted before installation cannot take ownership from a replacement.
     * Installation and the raise share one critical section with [claimStartupAdmission] and [stopLinkAdmission].
     * Returns false without mutating anything when the predicate no longer holds; the caller aborts its startup. Called
     * once per start, from inside the scope it installs; the predicate only reads the caller's live scope reference.
     */
    fun installStartupScope(scope: CoroutineScope, isCurrentStartupScope: () -> Boolean): Boolean

    /** Closes link admission while preparing [address] to connect; null closes it without an active selection. */
    fun beginLinkAdmission(address: String?)

    /** Opens link admission after preparation for [address] completed successfully. */
    fun completeLinkAdmission(address: String)

    /** Closes link admission after preparation for [address] failed. */
    fun failLinkAdmission(address: String?)

    /**
     * Atomically moves link admission from [expectedCurrent] to [next] only while the current state still equals
     * [expectedCurrent]. A concurrent stop or activation wins: the stale transition is refused and returns false.
     */
    fun transitionLinkAdmission(expectedCurrent: LinkAdmissionState, next: LinkAdmissionState): Boolean

    /**
     * Atomically takes admission ownership for an explicit switch to [next], replacing any pending or completed startup
     * admission unless the service is [LinkAdmissionState.Stopped]. Returns the admission state replaced, or null when
     * Stopped won and nothing changed.
     */
    fun claimLinkAdmission(next: LinkAdmissionState): LinkAdmissionState?

    /**
     * Takes startup admission ownership for [address] only while the selection still names it, the service has not
     * stopped, and the installed startup scope is still [startupScope]: all four conditions are evaluated inside one
     * critical section with the admission write, so a superseded startup preempted before its claim cannot take
     * admission from a replacement that already claimed, and a stop or a moved selection cannot be overwritten.
     * Otherwise replaces the current admission with [LinkAdmissionState.Pending] for [address], carrying
     * [startupGeneration] as the claim's identity. False means the scope is superseded, a stop or a newer selection
     * won, and the caller performs no further startup step.
     */
    fun claimStartupAdmission(
        address: String,
        startupGeneration: Long = 0L,
        startupScope: CoroutineScope? = null,
    ): Boolean

    /**
     * Revokes app session admission and disconnects the selected radio's client after its session work drains. Safe to
     * call with nothing connected. Suspends until teardown completes. Returns the pending GATT cache refresh carried
     * across this stop while its transfer budget remains, or null; the stop clears the request and the caller may
     * re-arm the carried address before selecting the radio again, passing the [lifecycleStopGeneration] captured
     * before the switch so a lifecycle stop that lands in between rejects it.
     */
    suspend fun disconnect(): CarriedGattCacheRefresh?

    /**
     * Requests that the next Bluetooth connection to [address] refreshes Android's GATT service cache before service
     * discovery, after a firmware update that may have changed the radio's service table on the same address. The
     * request binds to [address]: only a link opened for it takes it, and a connection that link observes after arming
     * spends the request so it is no longer pending or handed to a replacement. Cleared by [disconnect], by
     * deselecting, by selecting a different radio, and by [stopLinkAdmission]. Best-effort: a link replaced repeatedly
     * between connects can miss the request. Suspends only to serialize the arm with the link's open and close.
     *
     * When [expectedLifecycleStopGeneration] is non-null, the arm is accepted only while [lifecycleStopGeneration]
     * still equals it both before and at the atomic publication, so a lifecycle stop that landed after the caller
     * captured the generation rejects earlier work. A null value arms an explicit new request: it rejects only a stop
     * concurrent with this call and stands when called after a stop. [reOffered] re-arms a request carried across a
     * stop with the transfer budget it stopped with, so a reactivation cannot spend a second handoff on a replacement
     * link; a fresh explicit request starts with its own budget.
     */
    suspend fun requestGattCacheInvalidationOnNextConnect(
        address: String,
        expectedLifecycleStopGeneration: Long? = null,
        reOffered: Boolean = false,
    )

    /**
     * The radio address whose next Bluetooth connection still has an armed GATT cache refresh, or null when none is
     * armed or the link the request bound to has observed a connection since arming.
     */
    val pendingGattCacheInvalidationAddress: String?
        get() = null

    /** Returns the current device address. */
    fun getDeviceAddress(): String?

    /** Sets the device address to connect to. */
    fun setDeviceAddress(deviceAddr: String?): Boolean

    /** Constructs a full radio address for the specific interface type. */
    fun toInterfaceAddress(interfaceId: InterfaceId, rest: String): String

    /** Flow of user-facing connection error messages (e.g. a radio that gave its slot to another client). */
    val connectionError: Flow<String>
}
