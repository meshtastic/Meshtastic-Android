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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.LinkAdmissionState
import org.meshtastic.core.testing.radio.FakeServiceRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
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
        assertEquals(LinkAdmissionState.Ready("tcp:192.168.1.100"), radioInterfaceService.linkAdmission.value)

        orchestrator.stop()
    }

    @Test
    fun testStartKeepsLinkAdmissionPendingUntilDisconnectFinishes() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)

        orchestrator.start()

        // While the previous disconnect drains, admission stays closed and nothing publishes: the startup's database
        // activation waits for the drain so the previous radio's last packets cannot land in the selected database.
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertNull(databaseManager.readyAddress.value)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)

        releaseDisconnect.complete(Unit)

        assertTrue(DEFAULT_ADDRESS in databaseManager.switchedAddresses)
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    /**
     * Regression: the previous OpenSession keeps admitting packets until its disconnect drain retires it, and its
     * admitted handlers resolve the active database at write time. A startup that switched the database ahead of the
     * drain would route the previous radio's last packets into the newly selected radio's database. While the drain is
     * parked with the previous session still admitted, nothing may publish the database; once the drain retires it, the
     * startup proceeds: activation, Ready admission, connect.
     */
    @Test
    fun startupDoesNotPublishTheDatabaseWhileThePreviousSessionDrains() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        val sessionA = radioInterfaceService.activeSession.value!!
        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)
        assertTrue(radioInterfaceService.isSessionActive(sessionA))

        orchestrator.start()

        assertTrue(
            radioInterfaceService.isSessionActive(sessionA),
            "the drain is parked, so the previous session is still admitted",
        )
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)
        assertTrue(
            databaseManager.switchedAddresses.isEmpty(),
            "no database publication while the previous session still admits packets",
        )
        assertNull(databaseManager.readyAddress.value)
        assertEquals(0, nodeManager.loadCachedNodeDbCount)
        assertEquals(0, radioInterfaceService.connectCount)

        releaseDisconnect.complete(Unit)

        assertFalse(radioInterfaceService.isSessionActive(sessionA))
        assertTrue(DEFAULT_ADDRESS in databaseManager.switchedAddresses)
        assertEquals(DEFAULT_ADDRESS, databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertTrue(nodeManager.loadCachedNodeDbCount >= 1)
        assertEquals(1, radioInterfaceService.connectCount)

        orchestrator.stop()
    }

    /**
     * Regression for the initial address-sync publication: the collector's first emission replays the selected address
     * while the previous session may still be draining, so it waits behind the same drain as the startup. Superseding
     * the startup's claim removes it as a publisher, so the collector alone proves the gate: no publication while the
     * previous session is admitted, then the publication once the drain retires it — with no connection, because the
     * superseded startup never reaches admission.
     */
    @Test
    fun addressSyncCollectorDoesNotPublishTheDatabaseWhileThePreviousSessionDrains() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        val sessionA = radioInterfaceService.activeSession.value!!
        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)

        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)

        // A newer owner takes admission while everything waits on the drain: the superseded startup can no longer
        // publish, so the collector's gated initial sync is the only remaining publisher.
        radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready("x:NEW"))
        assertTrue(radioInterfaceService.isSessionActive(sessionA))
        assertTrue(databaseManager.switchedAddresses.isEmpty())
        assertNull(databaseManager.readyAddress.value)

        releaseDisconnect.complete(Unit)

        assertFalse(radioInterfaceService.isSessionActive(sessionA))
        assertTrue(DEFAULT_ADDRESS in databaseManager.switchedAddresses)
        assertEquals(DEFAULT_ADDRESS, databaseManager.readyAddress.value)
        assertEquals(0, radioInterfaceService.connectCount)
        assertEquals(LinkAdmissionState.Ready("x:NEW"), radioInterfaceService.linkAdmission.value)

        orchestrator.stop()
    }

    @Test
    fun overlappingStartDuringStopWaitsForTheDrainAndKeepsTheStoppedAdmission() {
        val drainStarted = CompletableDeferred<Unit>()
        val releaseDrain = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        orchestrator.start()
        val sessionA = radioInterfaceService.activeSession.value!!
        val connectsBeforeStop = radioInterfaceService.connectCount
        databaseManager.switchedAddresses.clear()
        databaseManager.readyAddressWrites.clear()
        val addressB = "x:BB:BB:BB:BB:BB:BB"
        var restarted = false
        radioInterfaceService.onDisconnect = {
            if (!drainStarted.isCompleted) {
                drainStarted.complete(Unit)
                radioInterfaceService.setDeviceAddress(addressB)
                releaseDrain.await()
            }
        }
        takServerIntegration.onStop = {
            if (!restarted) {
                restarted = true
                orchestrator.start()
            }
        }

        try {
            orchestrator.stop()
            assertTrue(drainStarted.isCompleted)
            assertTrue(restarted, "the replacement start ran while the stop was in flight")
            assertTrue(radioInterfaceService.isSessionActive(sessionA))
            assertTrue(
                addressB !in databaseManager.switchedAddresses,
                "the replacement start must not publish the new database while the previous session drains",
            )
            assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
            assertEquals(connectsBeforeStop, radioInterfaceService.connectCount)
        } finally {
            releaseDrain.complete(Unit)
        }

        assertFalse(radioInterfaceService.isSessionActive(sessionA))
        assertTrue(
            databaseManager.switchedAddresses.isEmpty(),
            "the stopped replacement start publishes no database: ${databaseManager.switchedAddresses}",
        )
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
        assertEquals(connectsBeforeStop, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun overlappingStopsWaitForEveryDisconnectDrain() {
        val firstDrainStarted = CompletableDeferred<Unit>()
        val releaseFirstDrain = CompletableDeferred<Unit>()
        var drains = 0
        val orchestrator = createOrchestrator()
        orchestrator.start()
        val sessionA = radioInterfaceService.activeSession.value!!
        val connectsBeforeStop = radioInterfaceService.connectCount
        databaseManager.switchedAddresses.clear()
        radioInterfaceService.onDisconnect = {
            drains++
            if (drains == 1) {
                firstDrainStarted.complete(Unit)
                releaseFirstDrain.await()
            }
        }

        try {
            orchestrator.stop()
            assertTrue(firstDrainStarted.isCompleted)
            orchestrator.stop()
            orchestrator.start()
            assertTrue(radioInterfaceService.isSessionActive(sessionA))
            assertTrue(
                databaseManager.switchedAddresses.isEmpty(),
                "no database publication while the first drain is parked",
            )
            assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 2), radioInterfaceService.linkAdmission.value)
        } finally {
            releaseFirstDrain.complete(Unit)
        }

        assertEquals(2, drains)
        assertFalse(radioInterfaceService.isSessionActive(sessionA))
        assertTrue(databaseManager.switchedAddresses.isNotEmpty())
        assertTrue(databaseManager.switchedAddresses.all { it == DEFAULT_ADDRESS })
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(connectsBeforeStop + 1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    /**
     * Readiness withdrawn while the previous disconnect drains cannot lead to connecting against it: the startup parks
     * on the drain without publishing, and after the drain its own activation re-establishes readiness before
     * admission. The refusal variant for a revocation that lands between preparation and admission is
     * [readinessRevokedAheadOfAdmissionFailsTheStartupClaimWithoutConnecting].
     */
    @Test
    fun startupReactivatesReadinessRevokedDuringTheDisconnectWait() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        orchestrator.start()
        val connectsBeforeStop = radioInterfaceService.connectCount

        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)
        // An external DatabaseManager-side revocation (e.g. association recovery) lands while the drain runs.
        databaseManager.setReadyAddress(null)

        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 2), radioInterfaceService.linkAdmission.value)
        assertNull(databaseManager.readyAddress.value)
        assertEquals(connectsBeforeStop, radioInterfaceService.connectCount)

        releaseDisconnect.complete(Unit)

        // The drain retires the previous session; the startup re-activates the database and only then is admitted.
        assertEquals(DEFAULT_ADDRESS, databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(connectsBeforeStop + 1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    /**
     * Readiness revoked between the startup's database preparation and its admission fails the claim instead of
     * connecting: completion revalidates the live ready address through the device-switch handoff, so a concurrent
     * switch that fails mid-flight and withdraws readiness wins the lock ahead of admission. The selection stays
     * untouched for a retry, and a clean restart connects.
     */
    @Test
    fun readinessRevokedAheadOfAdmissionFailsTheStartupClaimWithoutConnecting() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)

        // Park the first publisher's switch mid-flight holding the device-switch serialization; every later switch
        // (the queued revoker's, the remaining publisher's) fails on resume, leaving the ready address withdrawn.
        var switchCount = 0
        val firstSwitchParked = CompletableDeferred<Unit>()
        val releaseFirstSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = {
            switchCount++
            if (switchCount == 1) {
                firstSwitchParked.complete(Unit)
                releaseFirstSwitch.await()
            } else {
                throw IllegalStateException("database switch failed mid-flight")
            }
        }

        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)
        assertNull(databaseManager.readyAddress.value)
        assertEquals(0, radioInterfaceService.connectCount)

        releaseDisconnect.complete(Unit)
        assertTrue(firstSwitchParked.isCompleted)
        assertNull(databaseManager.readyAddress.value, "activation never completed, so readiness stays withdrawn")

        // A concurrent switch queues on the device-switch serialization ahead of this startup's admission and fails
        // mid-flight, withdrawing readiness. Absorbed here the way the mid-session collector absorbs its failures.
        CoroutineScope(dispatchers.default).launch {
            deviceSwitchMutex.withLock { safeCatching { databaseManager.switchActiveDatabase(DEFAULT_ADDRESS) } }
        }
        releaseFirstSwitch.complete(Unit)

        assertEquals(LinkAdmissionState.Failed(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
        assertEquals(DEFAULT_ADDRESS, radioInterfaceService.getDeviceAddress())

        orchestrator.stop()
        databaseManager.onSwitchActiveDatabase = {}
        orchestrator.start()
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun revokedReadinessDoesNotOverwriteANewerAdmissionClaim() {
        val disconnectStarted = CompletableDeferred<Unit>()
        val releaseDisconnect = CompletableDeferred<Unit>()
        val orchestrator = createOrchestrator()
        radioInterfaceService.onDisconnect = {
            disconnectStarted.complete(Unit)
            releaseDisconnect.await()
        }
        orchestrator.stop()
        assertTrue(disconnectStarted.isCompleted)

        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)

        // A newer claim takes admission while startup waits; revoking readiness in that window leaves the newer
        // claim the owner: the resumed startup neither completes nor fails admission it no longer owns, and nothing
        // connects against the withdrawn readiness.
        radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready("x:NEW"))
        databaseManager.setReadyAddress(null)
        releaseDisconnect.complete(Unit)

        assertEquals(LinkAdmissionState.Ready("x:NEW"), radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun testFailedStartupClosesLinkAdmission() {
        databaseManager.onSwitchActiveDatabase = { throw IllegalStateException("database activation failed") }
        val orchestrator = createOrchestrator()

        orchestrator.start()

        assertEquals(LinkAdmissionState.Failed(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        assertEquals(0, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun stopWhileStartupWaitsForTheSwitchLockPreventsDatabaseActivation() = runTest {
        val orchestrator = createOrchestrator()
        deviceSwitchMutex.withLock {
            orchestrator.start()
            assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)
            // Keep the collectors alive so cancellation cannot mask a stale startup or address-sync write.
            radioInterfaceService.stopLinkAdmission()
        }

        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
        assertTrue(databaseManager.readyAddressWrites.isEmpty())
        assertEquals(0, nodeManager.loadCachedNodeDbCount)
        assertEquals(0, radioInterfaceService.connectCount)

        orchestrator.stop()
        orchestrator.start()
        assertEquals(DEFAULT_ADDRESS, databaseManager.readyAddress.value)
        assertEquals(1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun testStopDuringPausedStartupNeverPublishesAdmission() {
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = {
            switchStarted.complete(Unit)
            releaseSwitch.await()
        }
        val orchestrator = createOrchestrator()

        orchestrator.start()
        assertTrue(switchStarted.isCompleted)
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)

        orchestrator.stop()
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
        releaseSwitch.complete(Unit)

        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
    }

    @Test
    fun testStartupCompletionDoesNotOverwriteNewerAdmission() {
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = {
            switchStarted.complete(Unit)
            releaseSwitch.await()
        }
        val orchestrator = createOrchestrator()
        orchestrator.start()
        assertTrue(switchStarted.isCompleted)
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)

        radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready("x:NEW"))
        releaseSwitch.complete(Unit)

        assertEquals(LinkAdmissionState.Ready("x:NEW"), radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun startupClaimsAdmissionWithTheInstalledScope() {
        val orchestrator = createOrchestrator()

        orchestrator.start()

        val installed = radioInterfaceService.installedStartupScopes.single()
        val claim = radioInterfaceService.startupAdmissionClaims.single()
        assertEquals(DEFAULT_ADDRESS, claim.address)
        assertEquals(1L, claim.startupGeneration)
        assertSame(installed, claim.startupScope)

        orchestrator.stop()
    }

    @Test
    fun stopStartDuringPausedStartupKeepsTheReplacementClaim() {
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        var firstSwitch = true
        databaseManager.onSwitchActiveDatabase = {
            if (firstSwitch) {
                firstSwitch = false
                switchStarted.complete(Unit)
                // Park through the stop's cancellation, so the replacement claims while this startup still holds the
                // device-switch lock mid-activation.
                withContext(NonCancellable) { releaseSwitch.await() }
            }
        }
        val orchestrator = createOrchestrator()

        orchestrator.start()
        assertTrue(switchStarted.isCompleted)
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 1), radioInterfaceService.linkAdmission.value)

        orchestrator.stop()
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)

        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 2), radioInterfaceService.linkAdmission.value)

        releaseSwitch.complete(Unit)

        // The paused startup's completion cannot win the CAS against the replacement's claim; the replacement then
        // completes normally and connects.
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    @Test
    fun startupFailureDuringPausedStartupCannotFailTheReplacementClaim() {
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        var firstSwitch = true
        databaseManager.onSwitchActiveDatabase = {
            if (firstSwitch) {
                firstSwitch = false
                switchStarted.complete(Unit)
                withContext(NonCancellable) {
                    releaseSwitch.await()
                    throw IllegalStateException("activation failed after the replacement claimed")
                }
            }
        }
        val orchestrator = createOrchestrator()

        orchestrator.start()
        assertTrue(switchStarted.isCompleted)

        orchestrator.stop()
        orchestrator.start()
        assertEquals(LinkAdmissionState.Pending(DEFAULT_ADDRESS, 2), radioInterfaceService.linkAdmission.value)

        releaseSwitch.complete(Unit)

        // The paused startup's failure cannot overwrite the replacement's claim with Failed; the replacement then
        // completes normally and connects.
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)
        assertEquals(1, radioInterfaceService.connectCount)
        orchestrator.stop()
    }

    /**
     * A startup paused while an explicit switch to another radio completes must perform no further side effect once it
     * resumes: admission, the ready address, the selection and the transport all stay with the newer selection, and the
     * resumed startup neither writes the ready address again nor opens anything.
     *
     * The startup pauses before its database switch: it parks acquiring the device-switch serialization this test holds
     * while the explicit switch runs. A startup that ignores that serialization runs straight through and its resumed
     * switch writes the ready address after the newer selection's write, which is what this test catches.
     */
    @Test
    fun supersededStartupPerformsNoSideEffectAfterAnExplicitSwitchCompletes() = runTest {
        // The switch hook parks only the startup's own database switch, in case it reaches one without holding the
        // device-switch serialization.
        val releaseStartupSwitch = CompletableDeferred<Unit>()
        var parkNextSwitch = true
        databaseManager.onSwitchActiveDatabase = {
            if (parkNextSwitch) {
                parkNextSwitch = false
                releaseStartupSwitch.await()
            }
        }
        val orchestrator = createOrchestrator()
        val addressB = "x:BB:BB:BB:BB:BB:BB"
        deviceSwitchMutex.withLock {
            orchestrator.start()
            // The startup holds its captured selection and is parked before its database switch.
            assertEquals(0, radioInterfaceService.connectCount)

            // The explicit switch's own database switch must not park.
            parkNextSwitch = false
            radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready(addressB))
            databaseManager.switchActiveDatabase(addressB)
            radioInterfaceService.setDeviceAddress(addressB)
            radioInterfaceService.connect()
        }
        releaseStartupSwitch.complete(Unit)

        assertEquals(LinkAdmissionState.Ready(addressB), radioInterfaceService.linkAdmission.value)
        assertEquals(addressB, radioInterfaceService.getDeviceAddress())
        assertEquals(addressB, databaseManager.lastSwitchedAddress)
        assertEquals(addressB, databaseManager.readyAddress.value)
        val writes = databaseManager.readyAddressWrites
        val lastA = writes.lastIndexOf(DEFAULT_ADDRESS)
        val firstB = writes.indexOf(addressB)
        assertTrue(lastA == -1 || lastA < firstB, "a superseded startup wrote the ready address after B: $writes")
        assertEquals(1, radioInterfaceService.connectCount)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        orchestrator.stop()
    }

    /**
     * A stop that lands before the startup's admission write wins: when the selection arrives afterwards, the startup
     * performs nothing — admission stays Stopped and nothing opens.
     *
     * The stop is driven through the service-stop admission signal directly, and the startup's selection is delivered
     * only after the stop: the orchestrator's stop() also cancels the startup's scope, which makes the resumed-startup
     * half of this contract unobservable, and that cancellation path is pinned by
     * [testStopDuringPausedStartupNeverPublishesAdmission]. Staged the other way round (selection first, stop during
     * the parked startup), the resumed database switch completes without reopening or re-beginning anything — the
     * completion CAS refuses Stopped — and that ordering adds no discriminating assertion.
     */
    @Test
    fun stoppedServiceStartupBeginsNothingWhenTheSelectionArrivesAfterTheStop() = runTest {
        // An invalid selection parks the startup's wait for a valid address before any admission write.
        val orchestrator = createOrchestrator(deviceAddress = "")
        orchestrator.start()
        // The startup parks waiting for a valid selection; admission is untouched.

        radioInterfaceService.stopLinkAdmission()
        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)

        radioInterfaceService.setDeviceAddress(DEFAULT_ADDRESS)

        assertEquals(LinkAdmissionState.Stopped, radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        orchestrator.stop()
    }

    /**
     * The mid-session database-sync collector must not let one emission's switch write behind a newer selection: an
     * in-flight collector switch orders before a newer explicit switch completes, so nothing reverts the active
     * database or the ready address after the newer selection has committed.
     */
    @Test
    fun collectorEmissionDoesNotWriteTheReadyAddressAfterANewerSelectionCompletes() = runTest {
        val orchestrator = createOrchestrator()
        orchestrator.start()
        assertEquals(LinkAdmissionState.Ready(DEFAULT_ADDRESS), radioInterfaceService.linkAdmission.value)

        // Park the collector's switch for an intermediate selection X; it holds the device-switch serialization.
        val releaseCollectorSwitch = CompletableDeferred<Unit>()
        var parked = false
        databaseManager.onSwitchActiveDatabase = {
            if (!parked) {
                parked = true
                releaseCollectorSwitch.await()
            }
        }
        val addressX = "x:XX:XX:XX:XX:XX:XX"
        radioInterfaceService.setDeviceAddress(addressX)

        // A newer selection Y runs while X's collector switch is parked mid-switch, through the same serialization.
        // UNDISPATCHED makes Y park on the device-switch mutex the parked X switch holds before this body continues:
        // the mid assertions prove X holds the lock (its ready publication is parked at null) and Y cannot complete
        // behind it, so a collector that did not hold the serialization fails here instead of at the final assertions.
        val addressY = "x:YY:YY:YY:YY:YY:YY"
        val explicitSwitchDone = CompletableDeferred<Unit>()
        launch(start = CoroutineStart.UNDISPATCHED) {
            deviceSwitchMutex.withLock {
                radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready(addressY))
                databaseManager.switchActiveDatabase(addressY)
                radioInterfaceService.setDeviceAddress(addressY)
                radioInterfaceService.connect()
            }
            explicitSwitchDone.complete(Unit)
        }
        assertNull(databaseManager.readyAddress.value, "X never reached its parked mid-switch pause")
        assertFalse(explicitSwitchDone.isCompleted, "Y completed while X still held the device-switch lock")
        releaseCollectorSwitch.complete(Unit)
        explicitSwitchDone.await()

        assertEquals(addressY, radioInterfaceService.getDeviceAddress())
        assertEquals(addressY, databaseManager.lastSwitchedAddress)
        assertEquals(addressY, databaseManager.readyAddress.value)
        assertEquals(LinkAdmissionState.Ready(addressY), radioInterfaceService.linkAdmission.value)
        val writes = databaseManager.readyAddressWrites
        val lastX = writes.lastIndexOf(addressX)
        val firstY = writes.indexOf(addressY)
        assertTrue(lastX == -1 || lastX < firstY, "an in-flight collector switch wrote after Y completed: $writes")
        assertEquals(0, radioInterfaceService.connectSelectedCalls)
        orchestrator.stop()
    }

    @Test
    fun testStartupFailureDoesNotOverwriteNewerAdmission() {
        val switchStarted = CompletableDeferred<Unit>()
        val releaseSwitch = CompletableDeferred<Unit>()
        databaseManager.onSwitchActiveDatabase = {
            switchStarted.complete(Unit)
            releaseSwitch.await()
            throw IllegalStateException("database activation failed")
        }
        val orchestrator = createOrchestrator()
        orchestrator.start()
        assertTrue(switchStarted.isCompleted)

        radioInterfaceService.claimLinkAdmission(LinkAdmissionState.Ready("x:NEW"))
        releaseSwitch.complete(Unit)

        assertEquals(LinkAdmissionState.Ready("x:NEW"), radioInterfaceService.linkAdmission.value)
        assertEquals(0, radioInterfaceService.connectCount)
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
