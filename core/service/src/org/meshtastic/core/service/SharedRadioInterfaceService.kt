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

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.coroutineScope
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.common.util.ignoreExceptionSuspend
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceType
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshActivity
import org.meshtastic.core.model.isBluetoothAddress
import org.meshtastic.core.model.util.anonymize
import org.meshtastic.core.repository.CarriedGattCacheRefresh
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.repository.RadioPrefs
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.RadioSessionHost
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TransportDisconnectReason
import org.meshtastic.core.repository.isReadyFor
import org.meshtastic.proto.LockdownAuth
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MqttClientProxyMessage
import org.meshtastic.sdk.AdminSessionStatus
import org.meshtastic.sdk.ConfigPhase
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.HandshakeProgress
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.RadioClient
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The admitted app session and the scope its work runs in. Cancelling the scope closes admission; joining it drains.
 */
private class OpenSession(val active: ActiveRadioSession, val scope: CoroutineScope, val owner: ActiveLink)

/**
 * The selected radio's SDK client and the app sessions it carries.
 *
 * The SDK client owns connecting, backoff and reconnecting. This service builds one client per selected device through
 * the platform's [RadioLinks], connects and disconnects it, asks it to retry at once when Bluetooth, the network or the
 * selected USB device comes back, keeps it off the radio while a [RadioOperation] needs the port, and publishes its
 * [ConnectionState] to [ServiceStateWriter]. [ConnectionState.Connected] shows only once the app holds the session's
 * config and nodes.
 */
@Suppress("LongParameterList", "TooManyFunctions")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SharedRadioInterfaceService(
    private val dispatchers: CoroutineDispatchers,
    private val environment: LinkEnvironmentObserver,
    private val bluetoothRepository: BluetoothRepository,
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
    private val radioPrefs: RadioPrefs,
    private val links: RadioLinks,
    private val analytics: PlatformAnalytics,
    private val radioOperationLock: RadioOperationLock,
    private val serviceStateWriter: ServiceStateWriter,
) : RadioInterfaceService {

    override val supportedDeviceTypes: List<DeviceType>
        get() = links.supportedDeviceTypes

    override val currentDeviceAddressFlow: StateFlow<String?>
        field: MutableStateFlow<String?> = MutableStateFlow(radioPrefs.devAddr.value)

    private val selectionLock = SynchronizedObject()

    /** Set by the first [setDeviceAddress]; from then on this process owns the selection, not the prefs mirror. */
    private var selectionPublished = false

    /**
     * Incremented when the published selection actually changes or is deselected, so a request that waited across it
     * can be dropped while a same-address reselect keeps it.
     */
    private var selectionGeneration = 0L

    /**
     * Incremented when a [disconnect] completes or a [stopLinkAdmission] runs, so a request armed before or during the
     * stop cannot land after it. A request made once the stop has returned captures the new generation and stands.
     */
    private var stopGeneration = 0L

    /**
     * Incremented on every [stopLinkAdmission] so a refresh arm carrying the lifecycle generation captured before the
     * stop is rejected, including across a stop/restart cycle. Guarded by [selectionLock].
     */
    private var lifecycleStopCount = 0L

    override val lifecycleStopGeneration: Long
        get() = synchronized(selectionLock) { lifecycleStopCount }

    private val sessionGenerationCounter = atomic(0L)
    override val sessionGeneration: StateFlow<Long>
        field: MutableStateFlow<Long> = MutableStateFlow(0L)

    override val activeSession: StateFlow<RadioSessionContext?>
        field: MutableStateFlow<RadioSessionContext?> = MutableStateFlow(null)

    /**
     * The session that owns lifecycle completion. [revokeSession] cancels its scope first (admission closes), joins the
     * work already admitted, then clears this token.
     */
    @Volatile private var activeRadioSession: OpenSession? = null

    private val activeLink = MutableStateFlow<ActiveLink?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    override val handshakeProgress: Flow<HandshakeProgress?> = activeLink.flatMapLatest {
        it?.link?.handshakeProgress ?: flowOf(null)
    }

    /** Shown when no link is open: Disconnected, or Failed for a selected radio whose link could not open. */
    private val idleState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)

    /** The generation whose handshake snapshot the app has installed. */
    private val installedGeneration = MutableStateFlow<Long?>(null)

    /**
     * True while the user wants the selected radio connected: set by [connect] and by selecting a radio, cleared by
     * [disconnect] and by deselecting. Guarded by [linkMutex].
     */
    @Volatile private var connectionRequested = false

    /**
     * A firmware update's GATT cache refresh request, bound to the radio it was armed for. The matching live link takes
     * it at once, or the next link opened for that address does. If the link that took it is replaced before it makes
     * connection progress or admits a session, the request is re-offered to the replacement once, and a stop that
     * carries it across a same-address reactivation spends that same transfer, because the closing link is a
     * replacement too. [reOffered] marks the transfer spent, so neither a further replacement nor a later stop hands
     * the request to another link. Eligibility ends at a connection observed after binding, its link's session
     * admission, a stop, a deselect or a switch.
     */
    private class GattRefreshRequest(
        val address: String,
        val boundLink: ActiveLink?,
        val reOffered: Boolean,
        val baseline: Long = 0L,
    ) {
        /** True until the bound link produces a connection after binding; the request is then spent. */
        val isPending: Boolean
            get() = boundLink?.let { !it.connectionProgressedAfter(baseline) } ?: true
    }

    /** The pending GATT cache refresh request, or null. Replaced wholesale when the firmware arms a newer request. */
    private val gattRefreshFor = atomic<GattRefreshRequest?>(null)

    override val pendingGattCacheInvalidationAddress: String?
        get() = gattRefreshFor.value?.takeIf { it.isPending }?.address

    private val linkMutex = Mutex()

    private val admissionLock = SynchronizedObject()

    private val _linkAdmission = MutableStateFlow<LinkAdmissionState>(LinkAdmissionState.Pending(null))
    override val linkAdmission: StateFlow<LinkAdmissionState> = _linkAdmission

    override val meshActivity: Flow<MeshActivity>
        field: MutableSharedFlow<MeshActivity> =
        MutableSharedFlow(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val connectionError: Flow<String>
        field: MutableSharedFlow<String> = MutableSharedFlow(extraBufferCapacity = 64)

    // Text lookup suspends, so one consumer keeps the errors in the order their states arrived.
    // Each reason travels with the address of the link that failed, which some messages name.
    private val connectionErrorReasons = Channel<Pair<TransportDisconnectReason, String>>(Channel.UNLIMITED)

    companion object {
        /** How often [revokeSession] reports a session drain that has not completed. */
        private val DRAIN_WAIT_LOG_INTERVAL = 15.seconds

        /** The handshake stage a link failed at when the app could not install its snapshot. */
        private const val SNAPSHOT_INSTALL_STAGE = "snapshot install"

        private val APP_CONFIGURING = ConnectionState.Configuring(ConfigPhase.Stage2, 1f)
    }

    init {
        publishConnectionState()

        // Mirrors the saved selection so observers (MeshServiceOrchestrator switches the database) see it before any
        // link opens. It stops at the first setDeviceAddress(): prefs commit asynchronously, so a later emission can
        // carry an older selection than the one already published.
        radioPrefs.devAddr
            .onEach { addr ->
                synchronized(selectionLock) { if (!selectionPublished) currentDeviceAddressFlow.value = addr }
            }
            .catch { Logger.e(it) { "radioPrefs.devAddr address-sync flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)
        processLifecycle.coroutineScope.launch(dispatchers.default) {
            for ((reason, address) in connectionErrorReasons) {
                connectionError.emit(connectionErrorText(reason, address))
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun publishConnectionState() {
        combine(
            activeLink.flatMapLatest { it?.link?.connection ?: idleState },
            installedGeneration,
            activeSession,
        ) { sdk, installed, session ->
            // The SDK's Connected is the app's only once the app holds this session's snapshot.
            if (sdk is ConnectionState.Connected && (session == null || installed != session.generation)) {
                APP_CONFIGURING
            } else {
                sdk
            }
        }
            .distinctUntilChanged()
            .onEach { serviceStateWriter.setConnectionState(it) }
            .catch { Logger.e(it) { "Connection state publication failed" } }
            .launchIn(processLifecycle.coroutineScope)
    }

    // ── Session admission ───────────────────────────────────────────────────

    private fun openFor(session: RadioSessionContext): OpenSession? = activeRadioSession?.takeIf {
        it.active.context == session && it.scope.isActive
    }

    override fun isSessionActive(session: RadioSessionContext): Boolean = openFor(session) != null

    override fun sessionScope(session: RadioSessionContext): CoroutineScope? = openFor(session)?.scope

    /** Admits a new session for [active], or null once [active] is no longer the selected radio's open link. */
    private fun admitSession(active: ActiveLink): RadioSessionContext? {
        if (activeLink.value !== active || active.closing) return null
        check(activeRadioSession == null) { "Cannot admit a session while the previous one is still draining" }
        val session = ActiveRadioSession(sessionGenerationCounter.incrementAndGet(), active.address)
        // Derived from the link's scope, so the session's work is a child of the link and ends with it.
        val scope = active.link.sessionScope(active.scope, dispatchers.default)
        // Snapshot the request before admission becomes visible: a request armed while the admission is published
        // belongs to that newer arm, and the compare-and-set below must leave it standing.
        val request = gattRefreshFor.value
        activeRadioSession = OpenSession(session, scope, active)
        activeSession.value = session.context
        sessionGeneration.value = session.generation
        // The admission ends the request this link took; the compare-and-set clears only the captured request, and a
        // pending request for another radio is untouched.
        if (request != null && request.boundLink === active) gattRefreshFor.compareAndSet(request, null)
        Logger.i { "Admitted session ${session.generation} for ${active.address.anonymize}" }
        return session.context
    }

    /**
     * Closes admission for [open] by cancelling its scope, joins the operations already admitted, then publishes
     * lifecycle completion. The retained session token prevents a replacement session from overlapping an admitted
     * database commit.
     */
    private suspend fun revokeSession(open: OpenSession?) {
        if (open == null) return
        withContext(NonCancellable) {
            val job = open.scope.coroutineContext.job
            job.cancel()
            // The drain must finish before a replacement session is admitted, so keep waiting, but never silently: a
            // block stuck past the handler timeout means a handler ignored cancellation.
            var waited = Duration.ZERO
            while (withTimeoutOrNull(DRAIN_WAIT_LOG_INTERVAL) { job.join() } == null) {
                waited += DRAIN_WAIT_LOG_INTERVAL
                Logger.e {
                    "Session teardown blocked $waited waiting for ${job.children.count()} admitted session " +
                        "operation(s) to release (generation=${open.active.generation})"
                }
            }
            if (activeRadioSession === open) {
                activeRadioSession = null
                activeSession.value = null
            }
        }
    }

    private fun sessionFor(context: RadioSessionContext): OpenSession? = activeRadioSession?.takeIf {
        it.active.context == context
    }

    /** The host one link's pipeline admits its sessions through; it stops admitting once that link closes. */
    private inner class LinkHost(private val active: ActiveLink) :
        RadioSessionHost,
        RadioInterfaceService by this@SharedRadioInterfaceService {
        override fun openSession(): RadioSessionContext? = admitSession(active)

        override suspend fun closeSession(session: RadioSessionContext) {
            revokeSession(sessionFor(session))
        }

        override fun onSnapshotInstalled(session: RadioSessionContext) {
            installedGeneration.value = session.generation
        }

        // The pipeline cannot close the link it runs on, so the close runs beside it.
        override fun onSnapshotInstallFailed(session: RadioSessionContext) {
            processLifecycle.coroutineScope.launch {
                withLinkLock {
                    if (activeLink.value !== active) return@withLinkLock
                    ignoreExceptionSuspend { closeLinkLocked() }
                    // A connect the environment now holds is idle, not the failure the closed link left showing.
                    idleState.value =
                        if (isConnectHeld()) {
                            ConnectionState.Disconnected
                        } else {
                            ConnectionState.Failed(MeshtasticException.HandshakeTimeout(SNAPSHOT_INSTALL_STAGE))
                        }
                    connectionErrorReasons.trySend(
                        TransportDisconnectReason.HandshakeRecoveryExhausted to active.address,
                    )
                }
            }
        }
    }

    // ── The selected radio's link ───────────────────────────────────────────

    private fun onLinkState(active: ActiveLink, state: ConnectionState) {
        active.onConnectionStateObserved(state)
        if (state is ConnectionState.Connected) {
            active.connected = true
            active.shownReason = null
        }
        val reason = active.failureReason(state) ?: return
        if (reason == active.shownReason) return
        active.shownReason = reason
        connectionErrorReasons.trySend(reason to active.address)
    }

    /** Opens the selected radio's link and starts its client. Must be called under [linkMutex]. */
    private fun openLinkLocked() {
        val address = getBondedDeviceAddress()
        when {
            activeLink.value != null -> Unit

            radioOperationLock.suppressesTransport -> {
                // A connect held while an operation owns the port is idle, not the failure a dead link left showing.
                idleState.value = ConnectionState.Disconnected
                Logger.d { "No link while an operation holds the port" }
            }

            address == null -> Logger.d { "No valid address to connect to" }

            !linkAdmission.value.isReadyFor(address) -> Logger.d { "No link while link admission is not ready" }

            else -> {
                // Sample the ordered adapter sequence before the live read that admits this open. An off reading
                // published while the link is built or started belongs after that read, so it must not make the link
                // look like it opened after the observed off.
                val openedAtAdapterSequence = bluetoothRepository.adapterAvailabilitySequence
                if (bluetoothAdapterHoldsOff(address)) {
                    // A connect held while the adapter is off is idle, not the failure a dead link left showing.
                    idleState.value = ConnectionState.Disconnected
                    Logger.i { "Bluetooth is off; the link opens once the adapter is on" }
                } else {
                    openLink(address, openedAtAdapterSequence)
                }
            }
        }
    }

    /**
     * A Bluetooth link asked for while the adapter is off: a client asked to connect then has nothing to wait on and
     * nothing scheduled, so it sits in Connecting until the process ends. The link waits for the adapter instead. A
     * saved BLE address on a platform without Bluetooth is refused during address admission before this point, so no
     * link is opened and no transport [ConnectionState.Failed] is published; the support check here keeps the hold to a
     * platform that can report the adapter turning on.
     */
    private fun bluetoothAdapterHoldsOff(address: String?): Boolean =
        address.isBluetoothAddress && bluetoothRepository.isSupported && !bluetoothRepository.isAdapterEnabled()

    private fun openLink(address: String, openedAtAdapterSequence: Long) {
        val scope = CoroutineScope(dispatchers.io + SupervisorJob())
        val link = safeCatching {
            links.open(address, scope)
        }
            .onFailure { Logger.w(it) { "Could not open a link for ${address.anonymize}" } }
            .getOrNull()
        if (link == null) {
            scope.cancel()
            idleState.value =
                ConnectionState.Failed(MeshtasticException.Transport("No link could be opened for the selected radio"))
            return
        }
        val active = ActiveLink(address, link, scope, openedAtAdapterSequence = openedAtAdapterSequence)
        offerGattRefresh(gattRefreshFor.value, active)
        activeLink.value = active
        Logger.i { "Opened the link for ${address.anonymize}" }
        active.pipeline = scope.handledLaunch { link.run(LinkHost(active)) }
        // Unconfined runs a collector's non-suspending body inline on the producer's state write. This observer only
        // counts the published states, so a connection advances the link's progress at the write instead of relying
        // on a later collector pass to read the latest value. That ordering is a property of this dispatcher choice
        // for a non-suspending body, not a delivery guarantee the transport makes.
        link.connection
            .onEach { onLinkState(active, it) }
            .catch { Logger.e(it) { "Link state handling failed for ${address.anonymize}" } }
            .launchIn(scope + Dispatchers.Unconfined)
        active.connect = scope.launch {
            // With auto-reconnect on, connect() returns at the first Connected and throws only on Failed, which
            // the state already shows.
            safeCatching { link.connect() }.onFailure { Logger.w { "Connect ended: ${it::class.simpleName}" } }
        }
    }

    /**
     * Hands a pending request to [active] when it is for this link's address, and binds it to the link it armed. The
     * compare-and-set keeps a request armed meanwhile in place; the flag on the link is already set either way, so a
     * lost race is the bounded duplicate the request's contract allows. Must be called under [linkMutex].
     */
    private fun offerGattRefresh(request: GattRefreshRequest?, active: ActiveLink) {
        if (request == null || request.address != active.address || request.boundLink != null) return
        val baseline = active.connectionBaseline()
        if (!active.link.refreshGattCacheOnNextConnect()) return
        gattRefreshFor.compareAndSet(
            request,
            GattRefreshRequest(request.address, active, request.reOffered, baseline),
        )
    }

    /**
     * The request the closing link took is re-offered once when the link is replaced before it makes connection
     * progress or admits a session, and ends otherwise. The compare-and-set keeps a request armed meanwhile in place.
     * Must be called under [linkMutex].
     */
    private fun releaseGattRefresh(closing: ActiveLink) {
        val request = gattRefreshFor.value
        if (request == null || request.boundLink !== closing) return
        val reOffer =
            if (!request.reOffered && request.isPending) {
                GattRefreshRequest(request.address, null, reOffered = true)
            } else {
                null
            }
        gattRefreshFor.compareAndSet(request, reOffer)
    }

    /**
     * Drains the open link's session, disconnects its client and releases it. A replacement hands a request bound to
     * the closing link to the next link unless [releaseRequest] is disabled, in which case the stop takes the request
     * itself once the link has closed. Must be called under [linkMutex].
     */
    private suspend fun closeLinkLocked(releaseRequest: Boolean = true) = withContext(NonCancellable) {
        val active = activeLink.value
        if (active == null) {
            // A link that never opened, or one closed after its install failed, left Failed with nothing to close.
            idleState.value = ConnectionState.Disconnected
            return@withContext
        }
        active.closing = true
        revokeSession(activeRadioSession)
        try {
            active.link.disconnect()
        } finally {
            // The session collector's inline handlers stop here, before a caller switches the database.
            active.pipeline?.cancelAndJoin()
            idleState.value = ConnectionState.Disconnected
            activeLink.value = null
            if (releaseRequest) releaseGattRefresh(active)
            ignoreExceptionSuspend { active.link.close() }
            active.scope.cancel("link closed")
            Logger.i { "Closed the link for ${active.address.anonymize}" }
        }
    }

    private fun retryNow() {
        activeLink.value?.link?.retryNow()
    }

    /**
     * The adapter turned on while this radio is selected, or its state was read for the first time. A Bluetooth link
     * held while the adapter was off opens on either: the adapter's return can land between the hold and the first
     * read. A first read leaves an active link alone. A return from off ends a client's backoff on the link it
     * observed, and for a Bluetooth link starts over a client parked in a fresh connect, which has no backoff to end,
     * unless the link opened after the observed off; a network or USB link gets the backoff nudge and nothing else. The
     * callback returns before waiting for [linkMutex], so it records the active link the reading saw. A stale or
     * delayed return leaves an active replacement or newer link open and restarts nothing, but still nudges a parked
     * Bluetooth link; an unrelated network or USB link is not woken. A delivery that waited while the adapter cycled
     * again re-checks the adapter as of now: a return that arrives when it is off again does nothing, and its next on
     * is the one that acts. An on reading delayed behind the live read that opened a link after the observed off
     * belongs to that link's opening return, not a stall across the cycle, so it ends a backoff without replacing the
     * link.
     */
    private fun onBluetoothRestored(returnedFromOff: Boolean, readingSequence: Long, lastOffSequence: Long) {
        val observed = activeLink.value
        processLifecycle.coroutineScope.launch {
            withLinkLock {
                if (!bluetoothRepository.isAdapterEnabled()) return@withLinkLock
                val active = activeLink.value
                if (active == null) {
                    if (connectionRequested && getBondedDeviceAddress().isBluetoothAddress) openLinkLocked()
                    return@withLinkLock
                }
                if (!returnedFromOff) return@withLinkLock
                val observedCurrent = observed === active
                val readingBeforeLinkOpened = readingSequence > 0 && active.openedAtAdapterSequence >= readingSequence
                if (!observedCurrent || readingBeforeLinkOpened) {
                    active.nudgeParkedBluetooth()
                    return@withLinkLock
                }
                val openedAfterObservedOff = lastOffSequence > 0 && active.openedAtAdapterSequence >= lastOffSequence
                val endedBackoff = active.link.retryNow()
                if (
                    !endedBackoff &&
                    !openedAfterObservedOff &&
                    active.address.isBluetoothAddress &&
                    active.link.connection.value is ConnectionState.Connecting
                ) {
                    ignoreExceptionSuspend { closeLinkLocked() }
                    openLinkLocked()
                }
            }
        }
    }

    /** Nudges a parked Bluetooth link a stale or delayed return still reaches, without waking another transport. */
    private fun ActiveLink.nudgeParkedBluetooth() {
        if (!address.isBluetoothAddress) return
        val state = link.connection.value
        if (
            state is ConnectionState.Connecting ||
            state is ConnectionState.Reconnecting ||
            state is ConnectionState.DeviceSleeping
        ) {
            link.retryNow()
        }
    }

    /**
     * Records the user's connect intent. Nothing is published here: the pending report is computed once per section, at
     * exit, from the state the section settled — a connect that opened at once, or one that failed outright, was never
     * held.
     */
    private fun setConnectRequested(requested: Boolean) {
        connectionRequested = requested
    }

    /**
     * Whether the requested connect is held by the environment for the selected radio: a ready admission, no open link,
     * and either a firmware-maintenance suppression or the Bluetooth adapter off for a selected Bluetooth radio.
     */
    private fun isConnectHeld(): Boolean {
        val address = getDeviceAddress()
        return connectionRequested &&
            linkAdmission.value.isReadyFor(address) &&
            activeLink.value == null &&
            (radioOperationLock.suppressesTransport || bluetoothAdapterHoldsOff(getBondedDeviceAddress()))
    }

    /**
     * The adapter turned off after an earlier reading. A requested connect the adapter now holds opens by itself when
     * it returns, so the card shows the hold instead of the stale failure the last attempt left behind. The event runs
     * as a link section so it linearizes with disconnect, deselection, radio switches and link closes; the live checks
     * in [isConnectHeld] and [publishConnectPending] revalidate a queued loss that lands after the adapter returned or
     * the selection moved, and the loss itself opens no link and ends no backoff.
     */
    private fun onBluetoothLost() {
        if (!connectionRequested || activeLink.value != null) return
        processLifecycle.coroutineScope.launch {
            withLinkLock {
                if (idleState.value is ConnectionState.Failed && isConnectHeld()) {
                    idleState.value = ConnectionState.Disconnected
                }
            }
        }
    }

    /**
     * Runs [block] under the link mutex and publishes the hold once per section, at exit: a requested connect with no
     * active link that the environment holds — a transport suppression, or the Bluetooth adapter being off for the
     * selected radio — is one the service opens by itself when the environment allows, so the card shows it as in
     * progress rather than stopped. The report requires ready link admission, so a stopped service or a selection still
     * being prepared cannot carry a stale hold. Every transition the flag can follow happens inside a section, so one
     * publication point sees each settled state, and the finally keeps a cancellation or failure from leaving a stale
     * report.
     */
    private suspend inline fun withLinkLock(block: () -> Unit): Unit = linkMutex.withLock {
        try {
            block()
        } finally {
            synchronized(admissionLock) { publishConnectPending() }
        }
    }

    /**
     * Publishes the pending-connect report for the selected radio from the settled admission: a requested connect with
     * no active link that the environment holds is reported only while link admission is ready for that radio. Every
     * link section and every admission transition settles the report through this one point, under [admissionLock], so
     * a transition that closes admission drops a held report at once and one that reopens admission re-arms the hold
     * the state can carry. Callers hold [admissionLock].
     */
    private fun publishConnectPending() {
        serviceStateWriter.setConnectPending(isConnectHeld())
    }

    private fun initStateListeners() {
        environment.start(
            currentDeviceAddressFlow,
            ::retryNow,
            { returned, sequence, offSequence ->
                onBluetoothRestored(returned, sequence, offSequence)
            },
            onBluetoothLost = ::onBluetoothLost,
        ) { suppressed ->
            withLinkLock {
                if (suppressed) {
                    ignoreExceptionSuspend { closeLinkLocked() }
                } else if (connectionRequested) {
                    openLinkLocked()
                }
            }
        }
    }

    /**
     * Connects or hurries the selected radio's client; a client that failed or stopped is replaced. Must be called
     * under [linkMutex].
     */
    private suspend fun connectLocked() {
        if (!linkAdmission.value.isReadyFor(getDeviceAddress())) {
            Logger.d { "No link while link admission is not ready" }
            return
        }
        setConnectRequested(true)
        val active = activeLink.value
        val state = active?.link?.connection?.value
        val stopped =
            state is ConnectionState.Failed ||
                (state is ConnectionState.Disconnected && active.connect?.isCompleted == true)
        when {
            active == null -> openLinkLocked()

            // A client that failed or stopped gets replaced: its session stream ended with it.
            stopped -> {
                ignoreExceptionSuspend { closeLinkLocked() }
                openLinkLocked()
            }

            else -> active.link.retryNow()
        }
    }

    override fun connect() {
        processLifecycle.coroutineScope.launch {
            withLinkLock { connectLocked() }
        }
        initStateListeners()
    }

    override suspend fun connectSelected(expectedDeviceAddress: String) {
        withLinkLock {
            // The tap may have been overtaken by a switch or a deselection, or link admission may still be pending
            // or failed: only a ready matching radio admits, and a stale request returns with no side effects at all.
            if (getDeviceAddress() != expectedDeviceAddress) return
            if (!linkAdmission.value.isReadyFor(expectedDeviceAddress)) return
            connectLocked()
        }
        initStateListeners()
    }

    /** The one startup scope whose admission claim may take ownership; guarded by [admissionLock]. */
    private var startupScope: CoroutineScope? = null

    override fun stopLinkAdmission() {
        synchronized(admissionLock) {
            startupScope = null
            synchronized(selectionLock) {
                lifecycleStopCount++
                stopGeneration++
                gattRefreshFor.value = null
            }
            _linkAdmission.value = LinkAdmissionState.Stopped
            publishConnectPending()
        }
    }

    override fun installStartupScope(scope: CoroutineScope, isCurrentStartupScope: () -> Boolean): Boolean =
        synchronized(admissionLock) {
            if (!isCurrentStartupScope()) {
                false
            } else {
                startupScope = scope
                if (_linkAdmission.value == LinkAdmissionState.Stopped) {
                    _linkAdmission.value = LinkAdmissionState.Pending(null)
                }
                publishConnectPending()
                true
            }
        }

    override fun beginLinkAdmission(address: String?) {
        synchronized(admissionLock) {
            // A stop wins over a late preparation: a stopped service is not reopened by a stale begin.
            if (_linkAdmission.value == LinkAdmissionState.Stopped) return
            _linkAdmission.value = LinkAdmissionState.Pending(address)
            publishConnectPending()
        }
    }

    override fun completeLinkAdmission(address: String) {
        synchronized(admissionLock) {
            _linkAdmission.value = LinkAdmissionState.Ready(address)
            publishConnectPending()
        }
    }

    override fun failLinkAdmission(address: String?) {
        synchronized(admissionLock) {
            _linkAdmission.value = LinkAdmissionState.Failed(address)
            publishConnectPending()
        }
    }

    override fun transitionLinkAdmission(expectedCurrent: LinkAdmissionState, next: LinkAdmissionState): Boolean =
        synchronized(admissionLock) {
            if (_linkAdmission.value != expectedCurrent) return false
            _linkAdmission.value = next
            publishConnectPending()
            true
        }

    override fun claimLinkAdmission(next: LinkAdmissionState): LinkAdmissionState? = synchronized(admissionLock) {
        val current = _linkAdmission.value
        if (current == LinkAdmissionState.Stopped) {
            null
        } else {
            _linkAdmission.value = next
            publishConnectPending()
            current
        }
    }

    override fun claimStartupAdmission(
        address: String,
        startupGeneration: Long,
        startupScope: CoroutineScope?,
    ): Boolean = synchronized(admissionLock) {
        val current = _linkAdmission.value
        val readyForAnotherRadio = current is LinkAdmissionState.Ready && current.address != address
        if (
            this.startupScope !== startupScope ||
            current == LinkAdmissionState.Stopped ||
            readyForAnotherRadio ||
            currentDeviceAddressFlow.value != address
        ) {
            false
        } else {
            _linkAdmission.value = LinkAdmissionState.Pending(address, startupGeneration)
            publishConnectPending()
            true
        }
    }

    override suspend fun disconnect(): CarriedGattCacheRefresh? {
        var transferred: CarriedGattCacheRefresh? = null
        withLinkLock {
            setConnectRequested(false)
            val request = gattRefreshFor.value
            ignoreExceptionSuspend { closeLinkLocked(releaseRequest = false) }
            synchronized(selectionLock) { stopGeneration++ }
            // The stop owns the request only when it is still the stored request after the link's callbacks have
            // stopped, its bound link has made no connection progress, and its single transfer is unspent: a request
            // that already reached its one replacement link ends here instead of handing the reactivation a second
            // handoff. A request the closing link still held spends the transfer on this carry, since the stop
            // replaces that link; a request no link took yet keeps the transfer for the link the reactivation opens.
            // An admission racing through the close clears its captured request; a connection observed while closing
            // leaves the bound link progressed.
            if (request != null && gattRefreshFor.value === request && request.isPending && !request.reOffered) {
                transferred = CarriedGattCacheRefresh(request.address, reOffered = request.boundLink != null)
            }
            gattRefreshFor.value = null
        }
        return transferred
    }

    override suspend fun requestGattCacheInvalidationOnNextConnect(
        address: String,
        expectedLifecycleStopGeneration: Long?,
        reOffered: Boolean,
    ) {
        // Serialized with the link's open and close so the request binds the link that is active when it lands, and
        // can neither keep a link that is closing nor miss the replacement one. A selection or stop that changed while
        // the request waited for the lock or during the link's refresh call overtook it, so the request is not stored;
        // a request made after the selection change or stop captures the newer generations and stands. A carried
        // request passes the lifecycle generation captured before the switch that produced it, so any lifecycle stop
        // that landed since rejects earlier work, and re-arms with [reOffered] so the carry keeps the transfer budget
        // it stopped with instead of granting a replacement link a second handoff.
        val guard =
            synchronized(selectionLock) {
                val currentLifecycle = lifecycleStopCount
                if (expectedLifecycleStopGeneration != null && currentLifecycle != expectedLifecycleStopGeneration) {
                    null
                } else {
                    Triple(selectionGeneration, stopGeneration, currentLifecycle)
                }
            }
        if (guard == null) return
        val (selectionAtCall, stopAtCall, lifecycleAtCall) = guard
        withLinkLock {
            val overtaken =
                synchronized(selectionLock) {
                    selectionGeneration != selectionAtCall ||
                        stopGeneration != stopAtCall ||
                        lifecycleStopCount != lifecycleAtCall
                }
            val active = if (overtaken) null else activeLink.value
            var bound: ActiveLink? = null
            var baseline = 0L
            if (active != null && active.address == address) {
                baseline = active.connectionBaseline()
                if (active.link.refreshGattCacheOnNextConnect()) bound = active
            }
            // Check and store under the same lock as selection publication and stops, with no foreign call in it, so
            // neither can land after the check and before the request is stored.
            synchronized(selectionLock) {
                if (
                    selectionGeneration != selectionAtCall ||
                    stopGeneration != stopAtCall ||
                    lifecycleStopCount != lifecycleAtCall
                ) {
                    return
                }
                gattRefreshFor.value =
                    GattRefreshRequest(address = address, boundLink = bound, reOffered = reOffered, baseline = baseline)
            }
        }
        Logger.d { "GATT cache refresh requested for the next Bluetooth connect to ${address.anonymize}" }
    }

    override val mockTransportEnabled: StateFlow<Boolean>
        get() = links.mockTransportEnabled

    override val isReplayTransportAvailable: Boolean
        get() = links.isReplayTransportAvailable

    override fun toInterfaceAddress(interfaceId: InterfaceId, rest: String): String =
        links.toInterfaceAddress(interfaceId, rest)

    override fun getDeviceAddress(): String? = currentDeviceAddressFlow.value

    private fun getBondedDeviceAddress(): String? = getDeviceAddress()?.takeIf(links::isAddressValid)

    override fun setDeviceAddress(deviceAddr: String?): Boolean {
        val sanitized = if (deviceAddr == "n" || deviceAddr.isNullOrBlank()) null else deviceAddr

        val active = activeLink.value
        if (
            active != null && active.address == sanitized && active.link.connection.value is ConnectionState.Connected
        ) {
            Logger.w { "Ignoring setBondedDevice ${active.address.anonymize}, already using that device" }
            return false
        }

        analytics.track("mesh_bond")
        Logger.d { "Setting bonded device to ${sanitized?.anonymize}" }
        // Capture the selection before persisting: on the first selection the asynchronous prefs mirror can publish
        // the new address before this call reaches the selection lock, and every later mirror write no-ops. Comparing
        // against the selection that was published before this call keeps A-to-B invalidation intact.
        val previousSelection = synchronized(selectionLock) { currentDeviceAddressFlow.value }
        radioPrefs.setDevAddr(sanitized)
        synchronized(selectionLock) {
            selectionPublished = true
            currentDeviceAddressFlow.value = sanitized
            // A deselect or a real address move — including A to B to A — overtakes a queued request; re-selecting
            // the same non-null radio (the firmware re-select) keeps it.
            if (sanitized == null || sanitized != previousSelection) selectionGeneration++
            // A request is bound to its own radio: re-selecting it (the firmware re-select) keeps it, a deselect or
            // a switch to another radio ends it. This clears at the selection's publication, not in the deferred
            // section below, so a request armed after this call cannot be dropped by a slower switch. The
            // compare-and-set keeps a request armed meanwhile standing.
            val request = gattRefreshFor.value
            if (request != null && request.address != sanitized) {
                gattRefreshFor.compareAndSet(request, null)
            }
        }

        if (sanitized == null) {
            synchronized(admissionLock) {
                if (_linkAdmission.value != LinkAdmissionState.Stopped) {
                    _linkAdmission.value = LinkAdmissionState.Pending(null)
                }
            }
        }
        processLifecycle.coroutineScope.launch {
            withLinkLock {
                // A real address arms the connection once admission is ready for it, so environment observers cannot
                // race the switch into a down state; a deselect clears admission and the request so nothing can bring
                // back a radio the user put away.
                setConnectRequested(sanitized != null && linkAdmission.value.isReadyFor(sanitized))
                ignoreExceptionSuspend { closeLinkLocked() }
                if (sanitized != null) openLinkLocked()
            }
        }
        initStateListeners()
        return true
    }

    // ── Session-bound client access ─────────────────────────────────────────

    // Resolve the client from the same admission we checked, not a second read of the replaceable active link.
    override fun clientForSession(session: RadioSessionContext): RadioClient? = openFor(session)?.owner?.link?.client

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun adminSessionStatus(node: NodeId): Flow<AdminSessionStatus> = activeLink.flatMapLatest {
        it?.link?.client?.adminSessionStatus(node) ?: flowOf(AdminSessionStatus.NoSession)
    }

    override fun requestNodeDbRefresh(session: RadioSessionContext): Boolean =
        clientForSession(session)?.requestNodeDbRefresh() == true

    /** Runs [send] on [session]'s client while that session owns admission; teardown does not wait for the handoff. */
    private inline fun <T> withAdmittedClient(session: RadioSessionContext?, send: (ActiveLink) -> T?): T? {
        val open = activeRadioSession?.takeIf { it.scope.isActive && (session == null || it.active.context == session) }
        if (open == null) return null
        return safeCatching { send(open.owner) }
            .onFailure { Logger.w(it) { "Active session handoff failed" } }
            .getOrNull()
    }

    override fun sendPaced(session: RadioSessionContext, packet: MeshPacket): PacedMessageHandle? =
        withAdmittedClient(session) { it.link.client.sendPaced(packet) }

    override fun tryLockdown(session: RadioSessionContext, auth: LockdownAuth): Boolean {
        val sent = withAdmittedClient(session) { it.link.client.tryLockdown(auth) } == true
        if (sent) meshActivity.tryEmit(MeshActivity.Send)
        return sent
    }

    override suspend fun deliverMqttProxy(message: MqttClientProxyMessage): Boolean {
        val sent = withAdmittedClient(null) { it.link.client.mqttProxy.deliver(message) } == true
        if (sent) meshActivity.tryEmit(MeshActivity.Send)
        return sent
    }

    override fun reportReceiveActivity() {
        meshActivity.tryEmit(MeshActivity.Receive)
    }

    override fun reportSendActivity() {
        meshActivity.tryEmit(MeshActivity.Send)
    }
}
