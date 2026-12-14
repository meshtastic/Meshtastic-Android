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

/** In-memory [BondPlatform]: scripted bond states, recorded `createBond()` calls, and hand-fired broadcasts. */
internal class FakeBondPlatform : BondPlatform {
    private val states = mutableMapOf<String, BondState>()
    private val scriptedReads = ArrayDeque<BondState>()
    private val bondListeners = mutableListOf<(BondStateChange) -> Unit>()
    private val pairingListeners = mutableListOf<(PairingRequest) -> Boolean>()

    var createBondResult = false
    var createBondCalls = 0
        private set

    var acceptPin = true
    val pinsSet = mutableListOf<Pair<String, ByteArray>>()

    /** Pairing requests no listener answered, so the system dialog would have shown them. */
    var systemDialogRequests = 0
        private set

    val bondListenerCount: Int
        get() = bondListeners.size

    val pairingListenerCount: Int
        get() = pairingListeners.size

    fun setBondState(address: String, state: BondState) {
        states[address] = state
    }

    /** The next reads of [bondState] return these in order, before falling back to [setBondState]. */
    fun scriptBondStateReads(vararg reads: BondState) {
        scriptedReads.addAll(reads)
    }

    override fun bondState(address: String): BondState =
        scriptedReads.removeFirstOrNull() ?: states[address] ?: BondState.None

    override fun createBond(address: String): Boolean {
        createBondCalls++
        return createBondResult
    }

    override fun listenForBondChanges(listener: (BondStateChange) -> Unit): AutoCloseable {
        bondListeners += listener
        return AutoCloseable { bondListeners -= listener }
    }

    override fun listenForPairingRequests(listener: (PairingRequest) -> Boolean): AutoCloseable {
        pairingListeners += listener
        return AutoCloseable { pairingListeners -= listener }
    }

    fun sendBondChange(address: String, state: BondState, previous: BondState) {
        val change = BondStateChange(address, state, previous)
        bondListeners.toList().forEach { it(change) }
    }

    fun sendPairingRequest(address: String, variant: Int = BluetoothDevice.PAIRING_VARIANT_PIN) {
        val request =
            PairingRequest(address, variant) { pin ->
                pinsSet += address to pin
                acceptPin
            }
        val answered = pairingListeners.toList().any { it(request) }
        if (!answered) systemDialogRequests++
    }
}
