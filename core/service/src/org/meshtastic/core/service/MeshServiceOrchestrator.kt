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
import co.touchlab.kermit.Severity
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.common.database.DatabaseManager
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.common.util.isValidDeviceAddress
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.repository.MeshConnectionManager
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TakPrefs
import org.meshtastic.core.repository.TakServerIntegration
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.local_network_permission_denied_hint

// English fallback for local_network_permission_denied_hint when resource lookup is unavailable. Kept above the
// class KDoc so that KDoc still binds to the class. Internal so tests can assert the exact surfaced text.
internal const val UNTRANSLATED_LOCAL_NETWORK_PERMISSION_DENIED_HINT =
    "Local network access is turned off for Meshtastic. If this radio is on your local network, " +
        "the connection will fail until you allow local network access in system settings."

/**
 * Platform-agnostic orchestrator for the mesh service lifecycle.
 *
 * Extracts the startup wiring previously embedded in Android's `MeshService.onCreate()` into a reusable component. Both
 * Android's foreground `Service` and the Desktop `main()` function can use this to start/stop the mesh service graph.
 *
 * All injected dependencies are `commonMain` interfaces with real implementations in `core:data`.
 */
@Suppress("LongParameterList")
@SingleIn(AppScope::class)
@Inject
class MeshServiceOrchestrator(
    private val radioInterfaceService: RadioInterfaceService,
    private val serviceStateWriter: ServiceStateWriter,
    private val nodeManager: NodeManager,
    private val serviceNotifications: MeshNotificationManager,
    private val takServerIntegration: TakServerIntegration,
    private val takPrefs: TakPrefs,
    private val databaseManager: DatabaseManager,
    private val connectionManager: MeshConnectionManager,
    private val dispatchers: CoroutineDispatchers,
    private val localNetworkAccess: LocalNetworkAccess,
    private val lastBleNodeRecorder: LastBleNodeRecorder,
    deviceSwitchLock: DeviceSwitchMutex,
) {
    // Per-start coroutine scope. A fresh scope is created on each start() and cancelled on stop(), so all collectors
    // launched from start() are torn down cleanly and do not accumulate across start/stop/start cycles.
    // Held in an atomic ref so concurrent start()/stop() callers serialize on compareAndSet rather than racing through
    // a check-then-set on a plain var.
    private val scopeRef = atomic<CoroutineScope?>(null)

    // The device-activation serialization the explicit switch holds (see [DeviceSwitchMutex]). The startup and the
    // mid-session database sync take it around their own activation steps, so a startup whose selection moved cannot
    // interleave its remaining steps with a newer selection's switch.
    private val deviceSwitchMutex = deviceSwitchLock.mutex

    /**
     * The disconnect the latest [stop] left running, chained behind every earlier stop's drain. A [start] and every
     * address-sync publication wait for it before publishing the active database: while it drains, the previous
     * OpenSession still admits packets and its admitted handlers resolve the active database at write time, so a switch
     * ahead of the drain would route the previous radio's last packets into the newly selected radio's database. A
     * completed drain stays reachable, so a start after any stop always joins the chain.
     */
    private val pendingDisconnect = atomic<Job?>(null)

    // Identity of each startup's admission claim. Pending admission carries the generation that claimed it, so a
    // completion or failure CAS matches only the claim its own cold start wrote — never the identical-address claim
    // a stop/start replacement installs while the old startup is paused mid-activation.
    private val startupAdmissionGenerations = atomic(0L)

    // Cold-start lifecycle invariant: a transport must NOT start for a selected address until
    // the active DB has been switched to that same address. We enforce the ordering
    // (valid address -> DB switch -> connect) by waiting for currentDeviceAddressFlow to
    // surface a real selected address before performing the DB switch and connecting the
    // radio. Address sync inside SharedRadioInterfaceService now runs independently of
    // connect() (via its init{} listener), so this wait completes as soon as prefs load —
    // without it, connect() would race ahead of the DB switch and the firmware handshake
    // would write into the wrong (or null) DB.
    //
    // If no device is ever selected this suspends indefinitely for the lifetime of newScope;
    // by design the radio must not connect without a selected device. This mirrors
    // MeshService's foreground-service stay-alive gate (isValidDeviceAddress).
    //
    // Link admission stays closed until the pending disconnect drain, the database switch, and the cached-node load
    // (requested during preparation, continuing in the background) have all finished, in that order. Completion also
    // revalidates the live ready address under the device-switch lock, so readiness that a concurrent switch revoked
    // in the meantime fails the claim instead of connecting. A direct Connect retry therefore fails closed while
    // startup is pending or after it fails, and the card can show activation as non-actionable instead of opening a
    // link before startup reaches legitimate admission.
    //
    // A stop prevents queued work from starting. An already running database switch can finish, but its
    // completion cannot reopen admission or start a cached-node load after ownership is lost.
    private suspend fun coldStartConnect(scope: CoroutineScope) {
        val address = radioInterfaceService.currentDeviceAddressFlow.first(::isValidDeviceAddress) ?: return
        val startupGeneration = startupAdmissionGenerations.incrementAndGet()
        if (!radioInterfaceService.claimStartupAdmission(address, startupGeneration, scope)) {
            Logger.i {
                "Startup admission not claimed: superseded, stopped, ready for another radio, or a moved selection"
            }
            return
        }
        admitStartupLink(address, startupGeneration, scope)
    }

    /** Prepares the selected radio's database and opens link admission, failing the admission on any error. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun admitStartupLink(address: String, startupGeneration: Long, scope: CoroutineScope) {
        try {
            // The previous generation's disconnect may still be draining the old radio's session: its admitted
            // handlers finish under NonCancellable and resolve the active database at write time, so switching the
            // active database before that drain completes would write the old radio's last packets into the newly
            // selected database. The drain is joined outside the device-switch lock (its disconnect path never takes
            // that lock, so this cannot deadlock the drain); prepareStartupDatabase revalidates ownership and the
            // selection under the lock afterwards, so a selection that moved while waiting loses nothing.
            pendingDisconnect.value?.join()
            if (!prepareStartupDatabase(address, startupGeneration, scope)) {
                Logger.i { "Startup lost ownership before database activation; leaving admission to its current owner" }
                return
            }
            // Android 17 gates the socket, not just discovery: a TCP connect without ACCESS_LOCAL_NETWORK times out
            // rather than failing fast. There is no Activity here to request from, so warn — the alert is a StateFlow,
            // still waiting when the user next opens the app — and then connect ANYWAY, for two load-bearing reasons:
            // the address prefix says nothing about locality (a radio reached over a public IP, a port-forward, or a
            // VPN needs no local-network permission and must keep working), and connect() is the sole installer of the
            // transport-recovery listeners (BLE state, network availability, USB replug) — skipping it would leave a
            // later successful manual connect with no recovery layer for the life of the process. The OS enforces the
            // permission at the socket, so a genuinely local connect fails exactly as it would have; the difference is
            // the user now has an explanation and the fix in hand.
            if (DeviceAddress.parse(address)?.interfaceId?.isNetwork == true && !localNetworkAccess.isGranted()) {
                Logger.w { "Local network access not granted; the persisted TCP reconnect may time out" }
                serviceStateWriter.setErrorMessage(
                    // Same shape as ScannerViewModel's scan-failure messages: resource lookup can fail outside a
                    // fully wired resource environment, and an untranslated warning beats no warning at all.
                    text =
                    safeCatchingAll { getStringSuspend(Res.string.local_network_permission_denied_hint) }
                        .getOrDefault(UNTRANSLATED_LOCAL_NETWORK_PERMISSION_DENIED_HINT),
                    severity = Severity.Warn,
                )
            }
            completeStartupAdmission(address, startupGeneration, scope)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            deviceSwitchMutex.withLock {
                if (scopeRef.value === scope && radioInterfaceService.getDeviceAddress() == address) {
                    radioInterfaceService.transitionLinkAdmission(
                        LinkAdmissionState.Pending(address, startupGeneration),
                        LinkAdmissionState.Failed(address),
                    )
                }
            }
            throw failure
        }
    }

    /**
     * Completes a claimed startup under the device-switch lock. Admission turns Ready and the radio connects only while
     * this startup still owns its claim and the DatabaseManager still publishes readiness for [address]. The
     * collector's switches hold this same mutex, so a switch that started and failed between this startup's preparation
     * and its completion is observed here through the mutex handoff: revoked readiness fails this startup's own claim
     * instead of connecting, leaving the selection retryable. Both transitions CAS on this startup's exact Pending
     * claim, so a superseded startup neither completes nor fails admission a replacement or an explicit switch owns.
     */
    private suspend fun completeStartupAdmission(address: String, startupGeneration: Long, scope: CoroutineScope) {
        deviceSwitchMutex.withLock {
            val owned = scopeRef.value === scope && radioInterfaceService.getDeviceAddress() == address
            val readinessRevoked = databaseManager.readyAddress.value != address
            if (
                owned &&
                !readinessRevoked &&
                radioInterfaceService.transitionLinkAdmission(
                    LinkAdmissionState.Pending(address, startupGeneration),
                    LinkAdmissionState.Ready(address),
                )
            ) {
                Logger.i { "Per-device database initialized, connecting radio" }
                radioInterfaceService.connect()
            } else if (
                owned &&
                readinessRevoked &&
                radioInterfaceService.transitionLinkAdmission(
                    LinkAdmissionState.Pending(address, startupGeneration),
                    LinkAdmissionState.Failed(address),
                )
            ) {
                Logger.i { "Database readiness was revoked before admission; failing this startup's claim" }
            } else {
                Logger.i { "Startup no longer owns admission at completion; leaving it to the current owner" }
            }
        }
    }

    private suspend fun prepareStartupDatabase(
        address: String,
        startupGeneration: Long,
        scope: CoroutineScope,
    ): Boolean = deviceSwitchMutex.withLock {
        val pending = LinkAdmissionState.Pending(address, startupGeneration)
        fun ownsStartup() = scopeRef.value === scope &&
            radioInterfaceService.getDeviceAddress() == address &&
            radioInterfaceService.linkAdmission.value == pending

        if (!ownsStartup()) return@withLock false
        databaseManager.switchActiveDatabase(address)
        if (!ownsStartup()) return@withLock false
        nodeManager.loadCachedNodeDB()
        true
    }

    /** Whether the orchestrator is currently running. */
    val isRunning: Boolean
        get() = scopeRef.value?.isActive == true

    /**
     * Starts the mesh service components and wires up data flows.
     *
     * This is the KMP equivalent of `MeshService.onCreate()`. It connects to the radio once the selected device's
     * database is active; each radio session projects its own receive stream.
     */
    fun start() {
        val newScope = CoroutineScope(SupervisorJob() + dispatchers.default)
        // Atomic claim — if another thread already installed a live scope, abandon ours.
        if (!scopeRef.compareAndSet(expect = null, update = newScope)) {
            val existing = scopeRef.value
            if (existing?.isActive == true) {
                Logger.d { "start() called while already running, ignoring" }
                return
            }
            // The slot held a dead scope (post-stop). CAS-replace it to avoid racing with another caller.
            if (!scopeRef.compareAndSet(expect = existing, update = newScope)) {
                Logger.d { "start() lost race replacing dead scope, ignoring" }
                newScope.cancel()
                return
            }
        }

        Logger.i { "Starting mesh service orchestrator" }

        serviceNotifications.initChannels()
        connectionManager.updateStatusNotification()

        // Observe TAK server pref to start/stop
        takPrefs.isTakServerEnabled
            .onEach { isEnabled ->
                if (isEnabled && !takServerIntegration.isRunning.value) {
                    Logger.i { "TAK Server enabled by preference, starting integration" }
                    takServerIntegration.start(newScope)
                } else if (!isEnabled) {
                    Logger.i { "TAK Server disabled by preference, stopping integration" }
                    takServerIntegration.stop()
                }
            }
            .launchIn(newScope)

        newScope.handledLaunch {
            // Install this start's scope as the only startup allowed to claim admission, raising a closed admission
            // atomically in the same critical section the claim and stop write. The install validates — read-only,
            // inside that same critical section — that this scope is still the live owner, so a stop or a replacement
            // that lands while this launch sat preempted refuses the install and the startup aborts instead of
            // taking ownership from the replacement.
            if (!radioInterfaceService.installStartupScope(newScope) { scopeRef.value === newScope }) {
                return@handledLaunch
            }
            coldStartConnect(newScope)
        }

        lastBleNodeRecorder.start(newScope)

        // Mid-session device-address transitions (late process-lifecycle devAddr propagation,
        // user-initiated device switch, etc.): keep the active DB in sync with the selected
        // device. The initial emission (matching the .first() snapshot above) is an idempotent
        // no-op in DatabaseManager. wrap in safeCatching so a single transient failure (e.g. Room
        // I/O error) doesn't kill the collector and silently halt ALL future address propagation
        // for the lifetime of this orchestrator scope. safeCatching re-throws CancellationException
        // so scope cancellation still propagates cleanly.
        //
        // The switch runs under the device-switch lock and re-checks the selection inside it: an
        // emission that no longer names the selected radio must not move the active database,
        // and while this switch holds the lock, a newer selection's switch orders after it
        // instead of being reverted by it.
        // Every emission can replay the selection while a previous start's stop is still draining, so like the
        // startup's activation each waits for the latest drain before publishing the database. A stop publishes its
        // drain before removing its scope, so a later emission cannot miss one; the wait runs outside the
        // device-switch lock, and the in-lock ownership, admission and selection checks revalidate the emission after
        // it.
        radioInterfaceService.currentDeviceAddressFlow
            .onEach { addr ->
                pendingDisconnect.value?.join()
                deviceSwitchMutex.withLock {
                    if (scopeRef.value !== newScope) return@onEach
                    if (radioInterfaceService.linkAdmission.value == LinkAdmissionState.Stopped) return@onEach
                    if (radioInterfaceService.getDeviceAddress() != addr) return@onEach
                    safeCatching { databaseManager.switchActiveDatabase(addr) }
                        .onFailure { err -> Logger.e(err) { "Failed to switch active database on address update" } }
                }
            }
            .launchIn(newScope)

        radioInterfaceService.connectionError
            .onEach { errorMessage -> serviceStateWriter.setErrorMessage(errorMessage, Severity.Warn) }
            .launchIn(newScope)
    }

    /**
     * Stops the mesh service components and cancels the coroutine scope.
     *
     * This is the KMP equivalent of `MeshService.onDestroy()`.
     */
    fun stop() {
        Logger.i { "Stopping mesh service orchestrator" }
        // Best-effort polite goodbye on service teardown (onDestroy / process shutdown). The disconnect runs on a
        // fresh detached scope — not the orchestrator's per-start scope — so cancelling the start does not interrupt
        // its drain. Chain it behind the previous stop's drain so overlapping stops cannot leave an earlier drain
        // running behind a newer start, and publish it before removing the scope so a start that races the teardown
        // waits for it.
        val previousDisconnect = pendingDisconnect.value
        val disconnectJob =
            CoroutineScope(SupervisorJob() + dispatchers.default).launch(start = CoroutineStart.LAZY) {
                previousDisconnect?.join()
                safeCatching { radioInterfaceService.disconnect() }
            }
        pendingDisconnect.value = disconnectJob
        // Cancel the scope before starting the drain or stopping admission: a raise performed by a scope removed here
        // either never runs (cancelled) or its ownership re-check restores Stopped, and the write below is the final
        // state a completed stop leaves — a retry can always restart the service.
        scopeRef.getAndSet(null)?.cancel()
        disconnectJob.start()
        takServerIntegration.stop()
        radioInterfaceService.stopLinkAdmission()
    }
}
