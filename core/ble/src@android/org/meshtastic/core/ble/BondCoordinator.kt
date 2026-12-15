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
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val BOND_TIMEOUT = 30.seconds
private val BOND_STATE_POLL_INTERVAL = 500.milliseconds

// Fixed two-poll grace for slow BOND_NONE -> BOND_BONDING transitions after createBond() returns true.
// Tune this or track observed transition latency if a specific OEM needs a longer window.
private val CREATED_BOND_NONE_GRACE = BOND_STATE_POLL_INTERVAL + BOND_STATE_POLL_INTERVAL
internal const val BOND_FAILED_OR_REJECTED_MESSAGE = "Bonding failed or rejected"

/** `BluetoothDevice.BOND_*`; [Other] is any value Android adds or reports as an error. */
internal enum class BondState {
    None,
    Bonding,
    Bonded,
    Other,
}

/** One `ACTION_BOND_STATE_CHANGED` broadcast. */
internal data class BondStateChange(val address: String, val state: BondState, val previous: BondState)

/** One `ACTION_PAIRING_REQUEST`; [setPin] answers it and returns whether the stack accepted the PIN. */
internal class PairingRequest(val address: String, val variant: Int, val setPin: (ByteArray) -> Boolean)

/** What [BondCoordinator] needs from Android: a device's bond state, `createBond()` and the two bond broadcasts. */
internal interface BondPlatform {
    fun bondState(address: String): BondState

    fun createBond(address: String): Boolean

    /** Listens for bond state changes until the returned handle is closed. */
    fun listenForBondChanges(listener: (BondStateChange) -> Unit): AutoCloseable

    /** The [listener] returns true once it answered the request, so the platform keeps it from the system dialog. */
    fun listenForPairingRequests(listener: (PairingRequest) -> Boolean): AutoCloseable
}

/** Bonds to one radio at a time through [BondPlatform]; failures surface as exceptions. */
internal class BondCoordinator(private val platform: BondPlatform) {

    @Suppress("TooGenericExceptionThrown")
    suspend fun bond(address: String, pin: String?) {
        if (platform.bondState(address) == BondState.Bonded) return

        val bonded =
            withTimeoutOrNull(BOND_TIMEOUT) {
                val result = CompletableDeferred<Unit>()
                val bondListener = platform.listenForBondChanges { onBondChange(address, it, result) }

                var pinListener: AutoCloseable? = null
                try {
                    // Registered before createBond() so the pairing request it triggers cannot slip past, and
                    // inside the try so the PIN never outlives this bond attempt.
                    pinListener = pin?.let {
                        platform.listenForPairingRequests { request -> answerPin(address, pin, request) }
                    }
                    val start = startOrObserveBond(address, result)
                    awaitBondResult(address, result, start)
                } finally {
                    bondListener.close()
                    pinListener?.close()
                }
                // Reaching here means the suspended bond wait completed before BOND_TIMEOUT.
                true
            } ?: (platform.bondState(address) == BondState.Bonded)

        if (!bonded) {
            throw Exception("Timed out waiting for bonding to complete")
        }
    }

    private fun onBondChange(address: String, change: BondStateChange, result: CompletableDeferred<Unit>) {
        if (!change.address.equals(address, ignoreCase = true)) return
        if (change.state == BondState.Bonded) {
            result.complete(Unit)
        } else if (change.state == BondState.None && change.previous == BondState.Bonding) {
            result.completeExceptionally(Exception(BOND_FAILED_OR_REJECTED_MESSAGE))
        }
    }

    /**
     * Answers the PIN-entry pairing request for [address] with [pin]. Meshtastic nodes are display-only, so Android
     * asks the phone side to type the passkey shown on the node; a supplied PIN types it for the user. Any other
     * pairing variant, or a rejected PIN, is left to the system dialog.
     */
    private fun answerPin(address: String, pin: String, request: PairingRequest): Boolean = when {
        !request.address.equals(address, ignoreCase = true) -> false

        request.variant != BluetoothDevice.PAIRING_VARIANT_PIN -> {
            Logger.i { "Pairing request variant ${request.variant} does not take a PIN; leaving it to the system" }
            false
        }

        trySetPin(request, pin) -> {
            Logger.i { "Answered the pairing request with the supplied PIN" }
            true
        }

        else -> {
            Logger.w { "setPin was not accepted; the system pairing dialog will ask for the PIN" }
            false
        }
    }

    // If setPin is refused or stops working, the system dialog still asks for the PIN, so the link degrades to
    // manual pairing rather than failing.
    private fun trySetPin(request: PairingRequest, pin: String): Boolean = try {
        request.setPin(pin.encodeToByteArray())
    } catch (e: SecurityException) {
        Logger.w(e) { "setPin refused. Missing BLUETOOTH_CONNECT?" }
        false
    }

    @Suppress("TooGenericExceptionCaught")
    private fun startOrObserveBond(address: String, result: CompletableDeferred<Unit>): BondWaitStart {
        var start = BondWaitStart()
        try {
            if (!result.isCompleted) {
                if (platform.bondState(address) == BondState.Bonded) {
                    result.complete(Unit)
                } else if (platform.createBond(address)) {
                    start = BondWaitStart(createdBond = true)
                } else {
                    // createBond() returns false when a bond is already in flight (a GATT operation on a
                    // secured characteristic starts one) or already established, so bondState decides.
                    when (platform.bondState(address)) {
                        BondState.Bonded -> result.complete(Unit)

                        BondState.Bonding -> {
                            // Bond already in progress; leave the receiver registered to resolve it on
                            // the terminal BOND_BONDED / BOND_NONE transition instead of treating this
                            // as a failure.
                            Logger.d { "createBond() returned false but bonding is already in progress" }
                            start = BondWaitStart(bondingObserved = true)
                        }

                        else -> result.completeExceptionally(Exception("Failed to initiate bonding"))
                    }
                }
            }
        } catch (e: Exception) {
            result.completeExceptionally(e)
        }
        return start
    }

    private data class BondWaitStart(val bondingObserved: Boolean = false, val createdBond: Boolean = false)

    private suspend fun awaitBondResult(address: String, result: CompletableDeferred<Unit>, start: BondWaitStart) {
        var bondingWasInFlight = start.bondingObserved
        // createBond() returning true only queues the request: BOND_BONDING can lag it, and a request the
        // stack then fails stays BOND_NONE with no broadcast. Tolerate two polled BOND_NONE samples
        // (polls 1-2), then fail on the third persistent BOND_NONE.
        var createdBondNoneGraceRemaining =
            if (start.createdBond) {
                CREATED_BOND_NONE_GRACE
            } else {
                Duration.ZERO
            }

        while (!result.isCompleted) {
            val completedFromReceiver =
                withTimeoutOrNull(BOND_STATE_POLL_INTERVAL) {
                    result.await()
                    true
                } == true

            if (!completedFromReceiver) {
                when (platform.bondState(address)) {
                    BondState.Bonded -> result.complete(Unit)

                    BondState.Bonding -> {
                        // Once polling observes BOND_BONDING, a later BOND_NONE is terminal. Keep this
                        // defensive for any path that observes in-flight bonding outside the start state.
                        bondingWasInFlight = true
                        createdBondNoneGraceRemaining = Duration.ZERO
                    }

                    BondState.None -> {
                        // Invariant: if start.createdBond is false, startOrObserveBond either completed
                        // result or observed BOND_BONDING, which is represented by bondingWasInFlight.
                        val pollFailureDetails =
                            "bond poll failed: bondingWasInFlight=$bondingWasInFlight " +
                                "createdBond=${start.createdBond} graceRemaining=$createdBondNoneGraceRemaining"
                        when {
                            bondingWasInFlight -> {
                                Logger.d { pollFailureDetails }
                                result.completeExceptionally(Exception(BOND_FAILED_OR_REJECTED_MESSAGE))
                            }

                            createdBondNoneGraceRemaining > Duration.ZERO -> {
                                createdBondNoneGraceRemaining -= BOND_STATE_POLL_INTERVAL
                            }

                            start.createdBond -> {
                                Logger.d { pollFailureDetails }
                                result.completeExceptionally(Exception(BOND_FAILED_OR_REJECTED_MESSAGE))
                            }
                        }
                    }

                    BondState.Other -> Unit
                }
            }
        }
        result.await()
    }
}
