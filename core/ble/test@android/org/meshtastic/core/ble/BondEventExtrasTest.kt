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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BondEventExtrasTest {

    private val mac = "EF:E2:0A:BE:95:6A"

    private class MapExtras(private val values: Map<String, Any>) : BondExtras {
        override fun has(name: String) = name in values

        override fun int(name: String, default: Int) = values[name] as? Int ?: default

        override fun boolean(name: String, default: Boolean) = values[name] as? Boolean ?: default
    }

    @Test
    fun `a bond state broadcast carries its previous and current states`() {
        val extras =
            MapExtras(
                mapOf(
                    BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE to BluetoothDevice.BOND_BONDED,
                    BluetoothDevice.EXTRA_BOND_STATE to BluetoothDevice.BOND_NONE,
                ),
            )

        assertEquals(
            BondEvent.BondStateChanged(
                mac,
                previous = BluetoothDevice.BOND_BONDED,
                current = BluetoothDevice.BOND_NONE,
            ),
            toBondEvent(BluetoothDevice.ACTION_BOND_STATE_CHANGED, mac, extras),
        )
    }

    @Test
    fun `a bond state broadcast missing its extras reports ERROR`() {
        assertEquals(
            BondEvent.BondStateChanged(mac, previous = BluetoothDevice.ERROR, current = BluetoothDevice.ERROR),
            toBondEvent(BluetoothDevice.ACTION_BOND_STATE_CHANGED, mac, MapExtras(emptyMap())),
        )
    }

    @Test
    fun `key missing carries the loss reason only when the sender included one`() {
        val withReason =
            MapExtras(
                mapOf(BluetoothDevice.EXTRA_BOND_LOSS_REASON to BluetoothDevice.BOND_LOSS_REASON_LE_ENCRYPT_FAILURE),
            )

        assertEquals(
            BondEvent.KeyMissing(mac, lossReason = BluetoothDevice.BOND_LOSS_REASON_LE_ENCRYPT_FAILURE),
            toBondEvent(BluetoothDevice.ACTION_KEY_MISSING, mac, withReason),
        )
        assertEquals(
            BondEvent.KeyMissing(mac, lossReason = null),
            toBondEvent(BluetoothDevice.ACTION_KEY_MISSING, mac, MapExtras(emptyMap())),
        )
    }

    @Test
    fun `an encryption change carries its flag and HCI status`() {
        val extras =
            MapExtras(
                mapOf(BluetoothDevice.EXTRA_ENCRYPTION_ENABLED to true, BluetoothDevice.EXTRA_ENCRYPTION_STATUS to 6),
            )

        assertEquals(
            BondEvent.EncryptionChange(mac, encrypted = true, status = 6),
            toBondEvent(BluetoothDevice.ACTION_ENCRYPTION_CHANGE, mac, extras),
        )
    }

    @Test
    fun `a broadcast without a device or for another action is dropped`() {
        assertNull(toBondEvent(BluetoothDevice.ACTION_KEY_MISSING, null, MapExtras(emptyMap())))
        assertNull(toBondEvent("android.bluetooth.device.action.FOUND", mac, MapExtras(emptyMap())))
        assertNull(toBondEvent(null, mac, MapExtras(emptyMap())))
    }
}
