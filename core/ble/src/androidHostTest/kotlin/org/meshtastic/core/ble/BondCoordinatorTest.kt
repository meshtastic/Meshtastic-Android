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
package org.meshtastic.core.ble

import android.bluetooth.BluetoothDevice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Coverage for [BondCoordinator], including the #5849 fix: when `createBond()` returns false the flow no longer fails
 * outright - it re-checks `bondState` and either resumes (already BONDED), keeps waiting on the broadcast receiver
 * (still BONDING), or fails ("Failed to initiate bonding"). [FakeBondPlatform] stands in for the adapter and the bond
 * and pairing broadcasts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BondCoordinatorTest {

    private val platform = FakeBondPlatform()
    private val coordinator = BondCoordinator(platform)

    /**
     * Launch `bond()` in the background so it can suspend (e.g. in the BONDING branch) while the test fires the
     * resolving broadcast. The returned [Deferred] completes with the throwable `bond()` raised, or `null` on success.
     */
    private fun TestScope.launchBond(mac: String, pin: String? = null): Deferred<Throwable?> {
        val result = CompletableDeferred<Throwable?>()
        backgroundScope.launch { result.complete(runCatching { coordinator.bond(mac, pin) }.exceptionOrNull()) }
        return result
    }

    private fun finishBond(mac: String) =
        platform.sendBondChange(mac, state = BondState.Bonded, previous = BondState.Bonding)

    @Test
    fun `a supplied PIN answers the PIN pairing request instead of the system dialog`() =
        runTest(UnconfinedTestDispatcher()) {
            val mac = "AA:BB:CC:DD:EE:20"
            platform.createBondResult = true

            val failure = launchBond(mac, pin = "123456")
            platform.sendPairingRequest(mac)

            assertEquals(1, platform.pinsSet.size)
            assertEquals(mac, platform.pinsSet.single().first)
            assertContentEquals("123456".encodeToByteArray(), platform.pinsSet.single().second)
            assertEquals(0, platform.systemDialogRequests, "the answered request should not reach the system dialog")

            finishBond(mac)
            assertNull(failure.await())
            assertEquals(0, platform.pairingListenerCount, "bond() unregisters its PIN listener once the bond resolves")
        }

    @Test
    fun `a pairing variant that takes no PIN is left to the system dialog`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:22"
        platform.createBondResult = true

        val failure = launchBond(mac, pin = "123456")
        platform.sendPairingRequest(mac, BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION)

        assertTrue(platform.pinsSet.isEmpty())
        assertEquals(1, platform.systemDialogRequests)

        finishBond(mac)
        assertNull(failure.await())
    }

    @Test
    fun `a pairing request for another device is not answered with the PIN`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:23"
        platform.createBondResult = true

        val failure = launchBond(mac, pin = "123456")
        platform.sendPairingRequest("AA:BB:CC:DD:EE:24")

        assertTrue(platform.pinsSet.isEmpty())
        assertEquals(1, platform.systemDialogRequests)

        finishBond(mac)
        assertNull(failure.await())
    }

    @Test
    fun `a PIN the stack refuses is left to the system dialog`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:26"
        platform.createBondResult = true
        platform.acceptPin = false

        val failure = launchBond(mac, pin = "123456")
        platform.sendPairingRequest(mac)

        assertEquals(1, platform.pinsSet.size)
        assertEquals(1, platform.systemDialogRequests)

        finishBond(mac)
        assertNull(failure.await())
    }

    @Test
    fun `bonding without a PIN registers no pairing request listener`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:25"
        platform.createBondResult = true

        val failure = launchBond(mac)

        assertEquals(0, platform.pairingListenerCount)
        finishBond(mac)
        assertNull(failure.await())
    }

    @Test
    fun `createBond false while still BONDING keeps waiting and resumes on a later BONDED broadcast`() =
        runTest(UnconfinedTestDispatcher()) {
            val mac = "AA:BB:CC:DD:EE:01"
            platform.setBondState(mac, BondState.Bonding)

            val failure = launchBond(mac)
            assertFalse(failure.isCompleted)

            finishBond(mac)

            assertNull(failure.await(), "bond() should have resumed without an error")
        }

    @Test
    fun `createBond false with no in-flight bond fails to initiate bonding`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:02"

        val error = assertFailsWith<Exception> { coordinator.bond(mac, null) }
        assertEquals("Failed to initiate bonding", error.message)
    }

    @Test
    fun `post receiver registration bond recheck resumes without createBond`() = runTest(UnconfinedTestDispatcher()) {
        // Models the real-device race where the bond completes between the early bondState check and the re-check
        // after the receiver registers: BONDING first, then BONDED, so createBond() is never called.
        val mac = "AA:BB:CC:DD:EE:03"
        platform.scriptBondStateReads(BondState.Bonding, BondState.Bonded)

        assertNull(launchBond(mac).await(), "bond() should resume when the re-check finds BOND_BONDED")
        assertEquals(0, platform.createBondCalls, "createBond() should not run after the re-check")
    }

    @Test
    fun `already bonded device returns immediately without initiating a bond`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:04"
        platform.setBondState(mac, BondState.Bonded)

        assertNull(launchBond(mac).await(), "an already-bonded device should return without error")
        assertEquals(0, platform.createBondCalls)
        assertEquals(0, platform.bondListenerCount)
    }

    @Test
    fun `bond fails when bonding is rejected (BOND_NONE from BONDING)`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:05"
        platform.setBondState(mac, BondState.Bonding)

        val failure = launchBond(mac)
        platform.sendBondChange(mac, state = BondState.None, previous = BondState.Bonding)

        assertEquals(BOND_FAILED_OR_REJECTED_MESSAGE, failure.await()?.message)
    }

    @Test
    fun `createBond true then a BONDED broadcast resumes the bond`() = runTest(UnconfinedTestDispatcher()) {
        // The ordinary successful path: createBond() succeeds, the call parks on the receiver, and the OS later
        // confirms via ACTION_BOND_STATE_CHANGED(BOND_BONDED).
        val mac = "AA:BB:CC:DD:EE:08"
        platform.createBondResult = true

        val failure = launchBond(mac)
        finishBond(mac)

        assertNull(failure.await(), "a freshly initiated bond should resolve on the BONDED broadcast")
    }

    @Test
    fun `a BONDED broadcast for another device does not resolve the bond`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:13"
        platform.createBondResult = true

        val failure = launchBond(mac)
        finishBond("AA:BB:CC:DD:EE:14")
        assertFalse(failure.isCompleted, "another device's bond must not resolve this one")

        finishBond(mac.lowercase())
        assertNull(failure.await())
    }

    @Test
    fun `a BOND_NONE broadcast from a non-BONDING state does not fail the parked bond`() =
        runTest(UnconfinedTestDispatcher()) {
            // Only BOND_NONE *from* BOND_BONDING means rejection; a spurious BOND_NONE (prev != BONDING) must be
            // ignored and leave the call waiting.
            val mac = "AA:BB:CC:DD:EE:09"
            platform.setBondState(mac, BondState.Bonding)

            val failure = launchBond(mac)
            platform.sendBondChange(mac, state = BondState.None, previous = BondState.None)
            assertFalse(failure.isCompleted, "a spurious BOND_NONE must not resolve the bond")

            // A genuine completion still resolves it (and cleans up the background coroutine).
            finishBond(mac)
            assertNull(failure.await())
        }

    @Test
    fun `bond times out when no terminal bond broadcast arrives`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:0A"
        platform.setBondState(mac, BondState.Bonding)

        val failure = launchBond(mac)
        advanceTimeBy(29_999L)
        assertFalse(failure.isCompleted, "bond() should still be waiting before the timeout")
        advanceTimeBy(2L)

        assertEquals("Timed out waiting for bonding to complete", failure.await()?.message)
        assertEquals(0, platform.bondListenerCount, "the timed-out bond must unregister its listener")
    }

    @Test
    fun `bond completes early when bond state becomes bonded without broadcast`() =
        runTest(UnconfinedTestDispatcher()) {
            val mac = "AA:BB:CC:DD:EE:0B"
            platform.setBondState(mac, BondState.Bonding)

            val failure = launchBond(mac)
            advanceTimeBy(499L)
            assertFalse(failure.isCompleted, "bond() should still be waiting before the poll interval")
            platform.setBondState(mac, BondState.Bonded)
            advanceTimeBy(2L)

            assertTrue(failure.isCompleted, "bond() should complete on the 500 ms poll")

            assertNull(failure.await(), "bond() should accept the polled BONDED state before timeout")
        }

    @Test
    fun `bond fails early when bond state returns none without broadcast`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:0D"
        platform.setBondState(mac, BondState.Bonding)

        val failure = launchBond(mac)
        advanceTimeBy(499L)
        assertFalse(failure.isCompleted, "bond() should still be waiting before the poll interval")
        platform.setBondState(mac, BondState.None)
        advanceTimeBy(2L)

        assertEquals(BOND_FAILED_OR_REJECTED_MESSAGE, failure.await()?.message)
    }

    @Test
    fun `createBond true does not fail immediately while bond state is initially none`() =
        runTest(UnconfinedTestDispatcher()) {
            val mac = "AA:BB:CC:DD:EE:0E"
            platform.createBondResult = true

            val failure = launchBond(mac)
            advanceTimeBy(499L)
            assertFalse(failure.isCompleted, "bond() should still be waiting before the initial grace poll")
            advanceTimeBy(2L)
            assertFalse(failure.isCompleted, "a newly initiated bond should tolerate initial BOND_NONE")
            // The same wait must still recover if Android later reports BONDING and then BONDED.
            platform.setBondState(mac, BondState.Bonding)
            advanceTimeBy(500L)
            assertFalse(failure.isCompleted, "BOND_BONDING should keep the bond wait active")
            platform.setBondState(mac, BondState.Bonded)
            advanceTimeBy(500L)

            assertTrue(failure.isCompleted, "bond() should complete on the poll after BOND_BONDED")

            assertNull(failure.await(), "bond() should complete once Android reports BOND_BONDED")
        }

    @Test
    fun `createBond true fails on the BOND_NONE poll after grace is exhausted`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:0F"
        platform.createBondResult = true

        val failure = launchBond(mac)
        advanceTimeBy(499L)
        assertFalse(failure.isCompleted, "bond() should still be waiting before the initial grace poll")
        advanceTimeBy(2L)
        assertFalse(failure.isCompleted, "the first BOND_NONE poll should still be within the grace")
        advanceTimeBy(500L)
        assertFalse(failure.isCompleted, "the second BOND_NONE poll should consume the grace")
        advanceTimeBy(500L)

        assertEquals(BOND_FAILED_OR_REJECTED_MESSAGE, failure.await()?.message)
    }

    @Test
    fun `createBond true fails when polled bonding later returns none`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:10"
        platform.createBondResult = true

        val failure = launchBond(mac)
        advanceTimeBy(501L)
        assertFalse(failure.isCompleted, "initial BOND_NONE should not fail before bonding is observed")
        // Covers the missed failure broadcast after polling observes BOND_BONDING. The createBond=false
        // BOND_BONDING test pins the already-in-flight start path.
        platform.setBondState(mac, BondState.Bonding)
        advanceTimeBy(500L)
        assertFalse(failure.isCompleted, "polled BOND_BONDING should keep the bond wait active")
        platform.setBondState(mac, BondState.None)
        advanceTimeBy(500L)

        assertEquals(BOND_FAILED_OR_REJECTED_MESSAGE, failure.await()?.message)
    }

    @Test
    fun `spurious none broadcast is ignored but later polled none fails`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:11"
        platform.setBondState(mac, BondState.Bonding)

        val failure = launchBond(mac)
        platform.sendBondChange(mac, state = BondState.None, previous = BondState.None)
        assertFalse(failure.isCompleted, "a spurious BOND_NONE broadcast must not resolve the bond")
        platform.setBondState(mac, BondState.None)
        advanceTimeBy(500L)

        assertEquals(BOND_FAILED_OR_REJECTED_MESSAGE, failure.await()?.message)
    }

    @Test
    fun `bond succeeds when bond state becomes bonded at timeout boundary`() = runTest(UnconfinedTestDispatcher()) {
        val mac = "AA:BB:CC:DD:EE:0C"
        platform.setBondState(mac, BondState.Bonding)

        val failure = launchBond(mac)
        advanceTimeBy(29_999L)
        assertFalse(failure.isCompleted, "bond() should still be waiting before the timeout")
        platform.setBondState(mac, BondState.Bonded)
        advanceTimeBy(2L)

        assertNull(failure.await(), "bond() should accept the final BONDED state after timeout")
    }
}
