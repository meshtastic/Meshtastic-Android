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
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.withIndex
import org.meshtastic.core.ble.BluetoothRepository
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.state.RadioOperation
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.model.DeviceAddress
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.network.repository.SerialDevicePresence

/** Watches what ends a client's reconnect wait and what takes the port, and reports both to the link supervisor. */
@SingleIn(AppScope::class)
@Inject
class LinkEnvironmentObserver(
    private val bluetoothRepository: BluetoothRepository,
    private val networkRepository: NetworkRepository,
    private val serialDevicePresence: SerialDevicePresence,
    private val radioOperationLock: RadioOperationLock,
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
) {
    private val started = atomic(false)

    /**
     * Starts once. [onBluetoothRestored] runs with true when the Bluetooth adapter turns on, which ends a client's
     * backoff or starts its connect over, and with false for the adapter's state at start, which is not a return from
     * off but can still find a link held moments earlier. [onBluetoothRestored] receives the on reading's sequence and
     * the latest observed off reading's sequence (0 when none was observed): the on sequence identifies when the
     * adapter published it so a delayed return cannot act on a newer link, and the off sequence tells a link opened
     * after that off apart from one stalled before it. [onBluetoothLost] runs when a distinct reading turns the adapter
     * off after an earlier reading, without waiting for the supervisor, and the reading at start is not a loss. The
     * restored callback returns without waiting so the adapter watch keeps collecting while the supervisor handles the
     * report; [onRecovered] runs when the network or the selected USB device comes back, which ends a backoff early;
     * [onTransportSuppressed] runs with true when a firmware-maintenance operation takes the port and false when it
     * ends.
     */
    fun start(
        selectedAddress: Flow<String?>,
        onRecovered: () -> Unit,
        onBluetoothRestored: (returnedFromOff: Boolean, readingSequence: Long, lastOffSequence: Long) -> Unit,
        onBluetoothLost: () -> Unit = {},
        onTransportSuppressed: suspend (Boolean) -> Unit,
    ) {
        if (!started.compareAndSet(expect = false, update = true)) return

        // A client waits for a network or the USB device by itself. A Bluetooth client asked to connect while the
        // adapter was off has nothing scheduled, so the adapter's return is the supervisor's to handle. Duplicate
        // readings collapse before the indexing: the first distinct reading is the adapter's state at start, not a
        // return from off, so an adapter that was off at start still reports its first on as a return, and a repeated
        // enabled reading with no off in between is not one either. The stream still carries the platform's adapter
        // readings in order, so a cycle that the cached state only shows as enabled again reaches the callback.
        var lastOffSequence = 0L
        bluetoothRepository.adapterAvailability
            .distinctUntilChanged { old, new -> old.enabled == new.enabled }
            .withIndex()
            .onEach { (index, reading) ->
                when {
                    reading.enabled -> onBluetoothRestored(index > 0, reading.sequence, lastOffSequence)

                    else -> {
                        lastOffSequence = reading.sequence
                        if (index > 0) onBluetoothLost()
                    }
                }
            }
            .catch { Logger.e(it) { "bluetoothRepository.adapterAvailability flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)

        networkRepository.networkAvailable
            .distinctUntilChanged()
            .filter { it }
            .onEach { onRecovered() }
            .catch { Logger.e(it) { "networkRepository.networkAvailable flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)

        combine(selectedAddress, serialDevicePresence.deviceKeys, ::selectedSerialPresent)
            .distinctUntilChanged()
            .drop(1)
            .filter { it }
            .onEach { onRecovered() }
            .catch { Logger.e(it) { "serialDevicePresence flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)

        // A firmware-maintenance operation owns the port: the link closes for it and reopens when it ends.
        radioOperationLock.holders
            .map { holders -> holders.values.any(RadioOperation::suppressesTransport) }
            .distinctUntilChanged()
            .drop(1)
            .onEach { suppressed -> onTransportSuppressed(suppressed) }
            .catch { Logger.e(it) { "radioOperationLock flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)
    }
}

/** Whether the selected radio is a USB serial device that is attached now. */
private fun selectedSerialPresent(address: String?, keys: Set<String>): Boolean {
    val key =
        DeviceAddress.parse(address)
            ?.takeIf { it.interfaceId == InterfaceId.SERIAL }
            ?.identity
            ?.takeIf {
                it.isNotEmpty()
            }
    return key != null && key in keys
}
