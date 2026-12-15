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
package org.meshtastic.core.network.repository

import android.app.Application
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.coroutineScope
import co.touchlab.kermit.Logger
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.hasUsbHost
import org.meshtastic.core.common.util.ignoreException
import org.meshtastic.core.common.util.registerReceiverCompat
import org.meshtastic.core.di.CoroutineDispatchers

/** Any standard rate works for a DTR poke — the erase firmware only observes the line state, never the baud. */
private const val POKE_BAUD_RATE = 115200

private const val DATA_BITS_8 = 8

/** Maintains and updates the state of USB serial connectivity. */
interface UsbRepository {
    /** False when the device cannot act as a USB host, so no USB serial transport can ever work (e.g. Android XR). */
    val isSupported: Boolean

    /** Attached serial drivers keyed by [usbSerialStableKey], which survives re-enumeration. */
    val serialDevices: StateFlow<Map<String, UsbSerialDriver>>

    fun requestPermission(device: UsbDevice): Flow<Boolean>

    /** True when the app already holds USB permission for [device], so a request round-trip can be skipped. */
    fun hasPermission(device: UsbDevice): Boolean

    /**
     * Opens [driver]'s port, asserts DTR/RTS for [holdMillis], and closes it again.
     *
     * Exists because some firmware waits for a host before it will run: the nRF52 factory-erase image blocks in `while
     * (!Serial)` before formatting, and `Serial` only becomes truthy once DTR is asserted.
     *
     * @return true when the port was opened and DTR held; false if permission is missing or the port could not be
     *   opened.
     */
    suspend fun pokeDtr(driver: UsbSerialDriver, holdMillis: Long): Boolean

    fun refreshState()
}

@OptIn(ExperimentalCoroutinesApi::class)
@SingleIn(AppScope::class)
@Inject
@ContributesBinding(AppScope::class)
class AndroidUsbRepository(
    private val application: Application,
    private val dispatchers: CoroutineDispatchers,
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
    private val usbBroadcastReceiverLazy: Lazy<UsbBroadcastReceiver>,
    private val usbManagerLazy: Lazy<UsbManager?>,
    usbSerialProberLazy: Lazy<UsbSerialProber>,
) : UsbRepository {
    override val isSupported: Boolean by lazy { application.hasUsbHost() }

    private val _serialDevices = MutableStateFlow(emptyMap<String, UsbDevice>())

    override val serialDevices: StateFlow<Map<String, UsbSerialDriver>> =
        _serialDevices
            // Runs when the Eagerly collector below starts on the lifecycle's main scope, so a graph built without a
            // running main loop registers no receiver.
            .onStart { registerReceiverAndScan() }
            .mapLatest { serialDevices ->
                val serialProber = usbSerialProberLazy.value
                // Key by a stable identity, NOT the raw deviceList key (the /dev/bus/usb/BBB/DDD path). Android
                // reassigns that path on every re-enumeration — each reboot or replug bumps it (…/002 → …/008) — so a
                // path-keyed map can't recognise the same physical node across a firmware-update reboot, and the
                // link waiting for the saved address (which it matches against these keys) never finds it again.
                // usbSerialStableKey() survives re-enumeration.
                buildMap {
                    serialDevices.values.forEach { device ->
                        val driver = serialProber.probeDevice(device) ?: return@forEach
                        put(driver.device.usbSerialStableKey(), driver)
                    }
                }
            }
            .stateIn(processLifecycle.coroutineScope, SharingStarted.Eagerly, emptyMap())

    private fun registerReceiverAndScan() {
        processLifecycle.coroutineScope.launch(dispatchers.default) {
            // Register the attach/detach receiver first so that events fired while we are
            // scanning the current device list are not dropped. The receiver resolution must
            // happen off the construction thread to avoid a construction cycle
            // (UsbRepository <-> UsbBroadcastReceiver).
            usbBroadcastReceiverLazy.value.let { receiver ->
                application.registerReceiverCompat(receiver, receiver.intentFilter, ContextCompat.RECEIVER_EXPORTED)
            }
            refreshStateInternal()
        }
    }

    override fun requestPermission(device: UsbDevice): Flow<Boolean> =
        usbManagerLazy.value?.requestPermission(application, device) ?: emptyFlow()

    override fun hasPermission(device: UsbDevice): Boolean = usbManagerLazy.value?.hasPermission(device) == true

    // Opens the port directly with no reader thread or listener: there is no Meshtastic protocol on the other end.
    override suspend fun pokeDtr(driver: UsbSerialDriver, holdMillis: Long): Boolean = withContext(dispatchers.io) {
        val manager = usbManagerLazy.value ?: return@withContext false
        val port = driver.ports.firstOrNull() ?: return@withContext false
        val connection = manager.openDevice(driver.device) ?: return@withContext false

        try {
            port.open(connection)
            port.setParameters(POKE_BAUD_RATE, DATA_BITS_8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            port.dtr = true
            port.rts = true
            delay(holdMillis)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.w(e) { "DTR poke failed for ${driver.device.usbSerialStableKey()}" }
            false
        } finally {
            ignoreException(silent = true) { port.close() }
        }
    }

    override fun refreshState() {
        processLifecycle.coroutineScope.launch(dispatchers.default) { refreshStateInternal() }
    }

    private suspend fun refreshStateInternal() = withContext(dispatchers.default) {
        val devices = usbManagerLazy.value?.deviceList.orEmpty()
        _serialDevices.emit(devices)
    }
}

/**
 * Stable identity for a USB serial device that survives re-enumeration.
 *
 * Uses vendor + product id, which is permission-free and identical before and after a reboot/replug (and before vs
 * after the firmware-update DFU bounce, since the app firmware re-enumerates with the same VID/PID). Deliberately does
 * NOT use [UsbDevice.getSerialNumber] — that requires an active USB permission grant, which is exactly what is missing
 * immediately after a re-enumeration, so a serial-based key would read back null mid-recovery and break the very
 * reconnect this is meant to enable.
 */
internal fun UsbDevice.usbSerialStableKey(): String = "$vendorId-$productId"
