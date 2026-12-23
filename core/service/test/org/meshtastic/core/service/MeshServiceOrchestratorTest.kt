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

import co.touchlab.kermit.Severity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.testing.radio.FakeServiceRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeshServiceOrchestratorTest : MeshServiceOrchestratorTestFixture() {

    @Test
    fun testStartWiresComponents() {
        val orchestrator = createOrchestrator()

        assertFalse(orchestrator.isRunning)
        orchestrator.start()
        assertTrue(orchestrator.isRunning)

        assertTrue(serviceNotifications.initChannelsCount >= 1)
        assertTrue(nodeManager.loadCachedNodeDbCount >= 1)

        orchestrator.stop()
        assertFalse(orchestrator.isRunning)
    }

    @Test
    fun testTakServerStartsAndStopsWithPreference() {
        val takEnabledFlow = takPrefs.isTakServerEnabled
        val takRunningFlow = MutableStateFlow(false)

        val orchestrator = createOrchestrator(takRunningFlow = takRunningFlow)

        orchestrator.start()

        // Toggle on
        takEnabledFlow.value = true
        // Exactly 1, not just "at least 1": nothing before this point could have called start() — the
        // orchestrator's collector's only prior emission (isTakServerEnabled's initial `false`) takes the
        // stop() branch instead — so this genuinely proves the toggle drove it.
        assertEquals(1, takServerIntegration.startCount)

        // Update mock state to reflect it's running
        takRunningFlow.value = true

        // Toggle off
        takEnabledFlow.value = false
        // Exactly 2, not 1: the real TAKMeshIntegration this mock replaces has its own start()/stop()
        // re-entrancy latch, so its initial no-op stop() (from isTakServerEnabled's starting `false`
        // value, before "Toggle on" above) never reached the wrapped TAKServerManager it forwards to. A
        // bare interface mock has no such latch — the orchestrator really does call stop() twice here
        // (once at that initial emission, once for this toggle) — so asserting exactly(1) would fail,
        // and a bare `verify { stop() }` would pass without proving *this* toggle caused a call.
        assertEquals(2, takServerIntegration.stopCount)

        orchestrator.stop()
    }

    @Test
    fun testTakServerCanRetryAfterFailedStart() {
        val takEnabledFlow = takPrefs.isTakServerEnabled
        val takRunningFlow = MutableStateFlow(false)
        val lifecycleEvents = mutableListOf<String>()
        // The real TAKMeshIntegration this mock replaces has its own start()/stop() re-entrancy latch
        // (a CAS'd AtomicBoolean) so a redundant stop() while already stopped — or a redundant start()
        // while already started — is a silent no-op instead of forwarding to TAKServerManager. A bare
        // autofill mock has no such state, so replicate the latch here to keep asserting the real
        // lifecycle sequence rather than every call the orchestrator happens to make.
        var started = false
        takServerIntegration.onStart = {
            if (!started) {
                started = true
                lifecycleEvents += "start"
            }
        }
        takServerIntegration.onStop = {
            if (started) {
                started = false
                lifecycleEvents += "stop"
            }
        }
        val orchestrator = createOrchestrator(takRunningFlow = takRunningFlow)

        orchestrator.start()
        // The mock never changes takRunningFlow, modeling a start attempt that failed before listening.
        takEnabledFlow.value = true
        takEnabledFlow.value = false
        takEnabledFlow.value = true

        assertEquals(listOf("start", "stop", "start"), lifecycleEvents)

        orchestrator.stop()
        assertEquals(listOf("start", "stop", "start", "stop"), lifecycleEvents)
    }

    @Test
    fun testStopStopsTakServerWhileStarting() {
        val takEnabledFlow = takPrefs.isTakServerEnabled.also { it.value = true }
        val takRunningFlow = MutableStateFlow(false)
        val lifecycleEvents = mutableListOf<String>()
        // See testTakServerCanRetryAfterFailedStart for why this latch replicates the real
        // TAKMeshIntegration's own start()/stop() re-entrancy guard.
        var started = false
        takServerIntegration.onStart = {
            if (!started) {
                started = true
                lifecycleEvents += "start"
            }
        }
        takServerIntegration.onStop = {
            if (started) {
                started = false
                lifecycleEvents += "stop"
            }
        }
        val orchestrator = createOrchestrator(takRunningFlow = takRunningFlow)

        orchestrator.start()
        orchestrator.stop()

        takEnabledFlow.value = false
        orchestrator.start()
        takEnabledFlow.value = true
        orchestrator.stop()

        assertEquals(listOf("start", "stop", "start", "stop"), lifecycleEvents)
    }

    @Test
    fun testStartCallsSwitchActiveDatabase() {
        // New ordering: start() waits for currentDeviceAddressFlow to surface a valid address,
        // then switches the DB to it and connects. getDeviceAddress() is no longer consulted
        // from start(), so drive the address via the flow.
        val orchestrator = createOrchestrator(deviceAddress = "tcp:192.168.1.100")

        // Event recorder: locks the cold-start ordering (DB switch -> load cached NodeDB ->
        // connect) without depending on Mokkery's global call-order semantics. The global
        // order verifier (verifySuspend(order) { ... }) fails because start() also drives
        // other calls on the same mocks (currentDeviceAddressFlow collectors, the mid-session DB switch replay, etc.)
        // that interleave with the
        // three calls we care about and break the global sequence. Recording only the
        // three calls under test sidesteps the global check entirely.
        val events = mutableListOf<String>()
        databaseManager.onSwitchActiveDatabase = { events.add("switchDb") }
        nodeManager.onLoadCachedNodeDB = { events.add("loadCachedNodeDb") }
        radioInterfaceService.onConnect = { events.add("connect") }

        orchestrator.start()

        assertTrue("tcp:192.168.1.100" in databaseManager.switchedAddresses)
        assertTrue(nodeManager.loadCachedNodeDbCount >= 1)
        assertTrue(radioInterfaceService.connectCount >= 1)

        // Locks in the cold-start ordering invariant: DB switch -> load cached NodeDB ->
        // connect. loadCachedNodeDB must run AFTER the DB switch (so it reads from the
        // freshly-selected per-device DB) and BEFORE connect() (so the firmware handshake
        // doesn't see a stale or empty node set). On UnconfinedTestDispatcher the
        // handledLaunch block runs eagerly, producing these three events in order. The
        // mid-session address observer then replays the initial value, producing a
        // redundant "switchDb"; assert only the first three to lock the order without
        // coupling to the redundant replay.
        assertEquals(listOf("switchDb", "loadCachedNodeDb", "connect"), events.take(3))

        orchestrator.stop()
    }

    @Test
    fun testConnectionErrorForwardedToServiceRepository() = runTest {
        val orchestrator = createOrchestrator()
        orchestrator.start()

        // Emit an error into the radio interface's connectionError flow
        radioInterfaceService.emitConnectionError("BLE connection lost")

        assertTrue(
            FakeServiceRepository.ErrorMessage("BLE connection lost", Severity.Warn) in serviceRepository.errorMessages,
        )

        orchestrator.stop()
    }

    @Test
    fun testRestartConnectsOnlyAfterThePreviousDisconnectFinishes() {
        val drained = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        orchestrator.start()
        radioInterfaceService.onDisconnect = { drained.await() }

        orchestrator.stop()
        orchestrator.start()
        assertEquals(1, radioInterfaceService.connectCount)

        drained.complete(Unit)
        assertEquals(2, radioInterfaceService.connectCount)

        orchestrator.stop()
    }

    @Test
    fun testStartIsIdempotent() {
        val orchestrator = createOrchestrator()

        orchestrator.start()
        assertTrue(orchestrator.isRunning)

        // Second call should be a no-op
        orchestrator.start()
        assertTrue(orchestrator.isRunning)

        // Components should only be initialized once
        assertEquals(1, serviceNotifications.initChannelsCount)
        assertEquals(1, nodeManager.loadCachedNodeDbCount)

        orchestrator.stop()
        assertFalse(orchestrator.isRunning)
    }

    /**
     * Regression: when [RadioInterfaceService.currentDeviceAddressFlow] emits a new address mid-session (e.g. a late
     * process-lifecycle address resolution on Android), the orchestrator must propagate it to [DatabaseManager] so Room
     * writes land in the right per-device DB. Previously start() only switched the DB once via getDeviceAddress() and
     * missed subsequent address changes, leaving the new session writing to the old DB.
     *
     * DatabaseManager is idempotent, so the redundant initial replay (matching the getDeviceAddress() snapshot) is a
     * no-op; we therefore assert by argument value rather than brittle exact counts.
     */
    @Test
    fun testCurrentDeviceAddressChangeSwitchesActiveDatabaseAfterStart() {
        val orchestrator = createOrchestrator(deviceAddress = "tcp:192.168.1.100")

        orchestrator.start()

        // Initial address was switched (the first-valid emission in start() + the StateFlow
        // replay into the mid-session observer; DatabaseManager is idempotent for the dup).
        assertTrue("tcp:192.168.1.100" in databaseManager.switchedAddresses)

        // Mid-session address resolution must propagate to DatabaseManager.
        radioInterfaceService.setDeviceAddress("tcp:10.0.0.5")
        assertTrue("tcp:10.0.0.5" in databaseManager.switchedAddresses)

        orchestrator.stop()
    }

    @Test
    fun tcpReconnectConnectsWithoutAWarningWhenLocalNetworkAccessIsHeld() {
        val orchestrator =
            createOrchestrator(
                deviceAddress = "t192.168.1.100",
                localNetworkAccess = LocalNetworkAccess { true },
            )

        orchestrator.start()

        assertTrue(radioInterfaceService.connectCount >= 1)
        assertTrue(serviceRepository.errorMessages.isEmpty())

        orchestrator.stop()
    }

    @Test
    fun nonTcpReconnectIsUnaffectedByLocalNetworkAccess() {
        // Guards against over-gating: ACCESS_LOCAL_NETWORK has nothing to do with a BLE radio, so a denied grant
        // must neither warn nor keep a Bluetooth device from reconnecting.
        val orchestrator =
            createOrchestrator(
                deviceAddress = DEFAULT_ADDRESS,
                localNetworkAccess = LocalNetworkAccess { false },
            )

        orchestrator.start()

        assertTrue(radioInterfaceService.connectCount >= 1)
        assertTrue(serviceRepository.errorMessages.isEmpty())

        orchestrator.stop()
    }
}
