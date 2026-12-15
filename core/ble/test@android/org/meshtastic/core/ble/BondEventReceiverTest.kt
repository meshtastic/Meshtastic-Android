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
import co.touchlab.kermit.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.meshtastic.core.testing.support.CapturingLogWriter
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BondEventReceiverTest {

    private val radio = "EF:E2:0A:BE:95:6A"
    private val headphones = "11:22:33:44:55:66"

    private val broadcasts = FakeBondBroadcasts()
    private val scope = CoroutineScope(Job() + UnconfinedTestDispatcher())
    private lateinit var logs: CapturingLogWriter

    @BeforeTest
    fun setUp() {
        logs = CapturingLogWriter.install()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        CapturingLogWriter.uninstall()
    }

    private fun bondStateChange(address: String, previous: Int, current: Int) =
        BondEvent.BondStateChanged(address, previous = previous, current = current)

    @Test
    fun `registers once for all three bond broadcasts on API 36`() {
        val receiver = BondEventReceiver(broadcasts, scope, sdkInt = 36)

        receiver.watch(radio)
        receiver.watch(headphones)

        assertEquals(
            setOf(
                BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                BluetoothDevice.ACTION_KEY_MISSING,
                BluetoothDevice.ACTION_ENCRYPTION_CHANGE,
            ),
            broadcasts.active.single().actions.toSet(),
        )
    }

    @Test
    fun `is registered by the time watch returns on a dispatcher that has not run yet`() {
        val pending = CoroutineScope(Job() + StandardTestDispatcher())

        BondEventReceiver(broadcasts, pending, sdkInt = 35).watch(radio)

        assertEquals(1, broadcasts.active.size)
        pending.cancel()
    }

    @Test
    fun `registers only for bond state changes below API 36`() {
        BondEventReceiver(broadcasts, scope, sdkInt = 35).watch(radio)

        assertEquals(listOf(BluetoothDevice.ACTION_BOND_STATE_CHANGED), broadcasts.active.single().actions)
    }

    @Test
    fun `waits for BLUETOOTH_CONNECT before registering`() {
        broadcasts.connectPermissionGranted = false
        val receiver = BondEventReceiver(broadcasts, scope, sdkInt = 35)

        receiver.watch(radio)
        assertTrue(broadcasts.active.isEmpty())

        broadcasts.connectPermissionGranted = true
        receiver.watch(radio)
        assertEquals(1, broadcasts.active.size)
    }

    @Test
    fun `registers without a runtime permission before API 31`() {
        broadcasts.connectPermissionGranted = false

        BondEventReceiver(broadcasts, scope, sdkInt = 30).watch(radio)

        assertEquals(1, broadcasts.active.size)
    }

    @Test
    fun `unregisters when its scope is cancelled`() {
        BondEventReceiver(broadcasts, scope, sdkInt = 35).watch(radio)

        scope.cancel()

        assertTrue(broadcasts.active.isEmpty())
    }

    @Test
    fun `logs key missing for a watched radio without its address`() {
        BondEventReceiver(broadcasts, scope, sdkInt = 36).watch(radio)

        broadcasts.deliver(
            BondEvent.KeyMissing(radio, lossReason = BluetoothDevice.BOND_LOSS_REASON_LE_ENCRYPT_FAILURE),
        )

        assertEquals(
            listOf(
                "BLE bond event key-missing sdk=36 " +
                    "lossReason=${BluetoothDevice.BOND_LOSS_REASON_LE_ENCRYPT_FAILURE} device=...:6A",
            ),
            logs.messages(Severity.Warn),
        )
        logs.assertNotLogged(radio)
    }

    @Test
    fun `logs encryption changes and bond state transitions`() {
        BondEventReceiver(broadcasts, scope, sdkInt = 36).watch(radio)

        broadcasts.deliver(BondEvent.EncryptionChange(radio, encrypted = false, status = 6))
        broadcasts.deliver(bondStateChange(radio, BluetoothDevice.BOND_BONDED, BluetoothDevice.BOND_NONE))

        assertEquals(
            listOf(
                "BLE bond event encryption-change sdk=36 encrypted=false status=6 device=...:6A",
                "BLE bond event bond-state BONDED->NONE sdk=36 device=...:6A",
            ),
            logs.messages(Severity.Warn),
        )
    }

    @Test
    fun `a radio watched by a lowercase address still logs its bond events`() {
        BondEventReceiver(broadcasts, scope, sdkInt = 36).watch(radio.lowercase())

        broadcasts.deliver(bondStateChange(radio, BluetoothDevice.BOND_BONDED, BluetoothDevice.BOND_NONE))

        assertEquals(
            listOf("BLE bond event bond-state BONDED->NONE sdk=36 device=...:6A"),
            logs.messages(Severity.Warn),
        )
    }

    @Test
    fun `ignores bond events for devices that are not a radio`() {
        BondEventReceiver(broadcasts, scope, connectingAddress = { null }, sdkInt = 35).watch(radio)

        broadcasts.deliver(bondStateChange(headphones, BluetoothDevice.BOND_BONDED, BluetoothDevice.BOND_NONE))

        assertTrue(logs.messages().none { it.startsWith("BLE bond event") }, logs.messages().toString())
    }

    @Test
    fun `logs the radio being connected to even when it was not watched`() {
        BondEventReceiver(broadcasts, scope, connectingAddress = { headphones.lowercase() }, sdkInt = 35).watch(radio)

        broadcasts.deliver(bondStateChange(headphones, BluetoothDevice.BOND_NONE, BluetoothDevice.BOND_BONDING))

        assertEquals(
            listOf("BLE bond event bond-state NONE->BONDING sdk=36 device=...:66"),
            logs.messages(Severity.Info),
        )
    }
}
