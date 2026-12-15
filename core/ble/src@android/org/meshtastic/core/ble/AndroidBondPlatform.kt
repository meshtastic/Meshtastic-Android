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

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat

/** The framework side of [BondPlatform]: the real adapter, `createBond()` and bond broadcasts. */
@SuppressLint("MissingPermission")
internal class AndroidBondPlatform(private val context: Context, private val adapter: BluetoothAdapter) : BondPlatform {

    override fun bondState(address: String): BondState =
        adapter.getRemoteDevice(address.uppercase()).bondState.toBondState()

    override fun createBond(address: String): Boolean = adapter.getRemoteDevice(address.uppercase()).createBond()

    override fun listenForBondChanges(listener: (BondStateChange) -> Unit): AutoCloseable {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                    val device = intent.bluetoothDevice() ?: return
                    listener(
                        BondStateChange(
                            address = device.address,
                            state =
                            intent
                                .getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                                .toBondState(),
                            previous =
                            intent
                                .getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                                .toBondState(),
                        ),
                    )
                }
            }
        // The Bluetooth app sends this under its own uid, which a NOT_EXPORTED receiver refuses. It is a
        // protected broadcast, so exporting admits no other sender.
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        return receiver.unregisterQuietly()
    }

    override fun listenForPairingRequests(listener: (PairingRequest) -> Boolean): AutoCloseable {
        val receiver =
            object : BroadcastReceiver() {
                @Suppress("DEPRECATION")
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action != BluetoothDevice.ACTION_PAIRING_REQUEST) return
                    val device = intent.bluetoothDevice() ?: return
                    val variant = intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, BluetoothDevice.ERROR)
                    val answered = listener(PairingRequest(device.address, variant) { device.setPin(it) })
                    // The system dialog would only ask for the PIN we just gave.
                    if (answered && isOrderedBroadcast) abortBroadcast()
                }
            }
        val filter =
            IntentFilter(BluetoothDevice.ACTION_PAIRING_REQUEST).apply {
                // The request is an ordered broadcast: outrank the Settings pairing dialog so we answer it first.
                priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
            }
        // Sent by the Bluetooth app under its own uid, like ACTION_BOND_STATE_CHANGED.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return receiver.unregisterQuietly()
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun BroadcastReceiver.unregisterQuietly(): AutoCloseable = AutoCloseable {
        try {
            context.unregisterReceiver(this)
        } catch (ignored: Exception) {}
    }

    private fun Intent.bluetoothDevice(): BluetoothDevice? =
        IntentCompat.getParcelableExtra(this, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)

    private fun Int.toBondState(): BondState = when (this) {
        BluetoothDevice.BOND_NONE -> BondState.None
        BluetoothDevice.BOND_BONDING -> BondState.Bonding
        BluetoothDevice.BOND_BONDED -> BondState.Bonded
        else -> BondState.Other
    }
}
