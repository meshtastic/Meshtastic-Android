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

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.coroutineScope
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.hasBluetoothLe
import org.meshtastic.core.di.CoroutineDispatchers
import java.util.concurrent.atomic.AtomicLong

/** A bounded tail of adapter readings; `DROP_OLDEST` keeps the newest off/on transition beside the latest state. */
private const val ADAPTER_HANDOFF_CAPACITY = 64

/** Android implementation of [BluetoothRepository]. */
@Suppress("TooManyFunctions")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidBluetoothRepository
internal constructor(
    private val adapter: BluetoothAdapterAccess,
    private val broadcasts: AdapterStateBroadcasts,
    bondBroadcasts: BondBroadcasts,
    private val dispatchers: CoroutineDispatchers,
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
) : BluetoothRepository {

    @Inject
    constructor(
        context: Context,
        dispatchers: CoroutineDispatchers,
        @Named(PROCESS_LIFECYCLE) processLifecycle: Lifecycle,
    ) : this(
        adapter = AndroidBluetoothAdapterAccess(context),
        broadcasts = AndroidAdapterStateBroadcasts(context),
        bondBroadcasts = AndroidBondBroadcasts(context),
        dispatchers = dispatchers,
        processLifecycle = processLifecycle,
    )

    override val isSupported: Boolean by lazy { adapter.isSupported }

    // Read synchronously: a link decided right after construction must see the adapter as it is, not as it defaults.
    private val _state =
        MutableStateFlow(
            BluetoothState(hasPermissions = adapter.hasBluetoothPermissions(), enabled = adapter.isEnabled),
        )
    override val state: StateFlow<BluetoothState> = _state.asStateFlow()

    override fun isAdapterEnabled(): Boolean = adapter.isEnabled

    /** Adapter readings reported by the platform, kept apart from the fuller cached [state]. */
    private val adapterAvailabilityEvents = MutableSharedFlow<AdapterAvailability>(replay = 1, extraBufferCapacity = 16)
    override val adapterAvailability: Flow<AdapterAvailability> = adapterAvailabilityEvents

    private val availabilitySequence = AtomicLong(0L)
    override val adapterAvailabilitySequence: Long
        get() = availabilitySequence.get()

    /** Coalesces adapter wakeups into one refresh worker so slow bonded reads cannot pile up jobs. */
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

    private val deviceCache = mutableMapOf<String, MeshtasticBleDevice>()

    /** One refresh at a time, so the adapter read, the bonded-device cache and the publication stay ordered. */
    private val refreshMutex = Mutex()

    private val bondEvents = BondEventReceiver(bondBroadcasts, processLifecycle.coroutineScope + dispatchers.default)

    init {
        processLifecycle.coroutineScope.launch(dispatchers.default) { refreshSafely() }
        processLifecycle.coroutineScope.launch(dispatchers.default) {
            while (true) {
                refreshRequests.receive()
                refreshSafely()
            }
        }
        adapterWatch()
            .onEach { reading -> adapterAvailabilityEvents.emit(reading) }
            .catch { Logger.e(it) { "Bluetooth adapter state flow crashed" } }
            .launchIn(processLifecycle.coroutineScope)
    }

    /**
     * Runs one refresh without letting a recoverable failure end the permanent refresh consumer. A cancellation the
     * refresh's own work raised — a cancelled bonded read, an inner timeout — leaves the lifecycle scope active, so the
     * consumer survives it and serves the next settled event; only the scope's own cancellation rethrows, ending the
     * worker promptly.
     */
    private suspend fun refreshSafely() {
        try {
            updateBluetoothState()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Logger.w(e) { "Bluetooth state refresh was cancelled without ending its scope" }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Logger.e(e) { "Bluetooth state refresh failed" }
        }
    }

    private fun nextAdapterAvailability(enabled: Boolean): AdapterAvailability =
        AdapterAvailability(enabled, availabilitySequence.incrementAndGet())

    /**
     * The adapter turning on or off, registered on the main loop and released with the process lifecycle. Registered
     * not-exported: the adapter's state change is a protected system broadcast, which is still delivered to a
     * not-exported receiver, and the flag keeps the platform's own lint check satisfied. Each broadcast carries the
     * state it reported, so an off/on cycle queued behind a slow reader is not lost when the adapter is already on
     * again. Transitional and invalid readings fail to report a settled state and are left out of availability; the
     * refresh worker still re-reads the live adapter for the cached state. The first reading is a live read at
     * registration, catching a change made between construction and registration.
     */
    private fun adapterWatch(): Flow<AdapterAvailability> = callbackFlow {
        var queuedAvailability: AdapterAvailability? = null

        fun queueSettledAvailability(enabled: Boolean) {
            val current = queuedAvailability
            // A repeated settled reading is not a distinct transition; skipping it keeps alternating overflow from
            // crowding the relevant final off out of the bounded tail.
            if (current != null && current.enabled == enabled) return
            nextAdapterAvailability(enabled).also { reading ->
                queuedAvailability = reading
                trySend(reading)
            }
        }

        val registration =
            broadcasts.register(
                BluetoothAdapter.ACTION_STATE_CHANGED,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            ) { state ->
                refreshRequests.trySend(Unit)
                when (state) {
                    BluetoothAdapter.STATE_ON -> queueSettledAvailability(true)
                    BluetoothAdapter.STATE_OFF -> queueSettledAvailability(false)
                    else -> Unit
                }
            }
        // A change between construction and this registration would otherwise go unseen.
        refreshRequests.trySend(Unit)
        queueSettledAvailability(adapter.isEnabled)
        awaitClose { registration.close() }
    }
        // A finite ordered handoff queue keeps the main-loop receiver non-blocking; the upstream coroutine below is
        // the only writer to availability, and suspends instead of dropping a final return behind a slow consumer.
        // Overflow drops the oldest queued cycle while the newest readings -- including a final off/on tail --
        // remain for the suspended emitter.
        .buffer(capacity = ADAPTER_HANDOFF_CAPACITY, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        .flowOn(dispatchers.main)

    /**
     * Re-reads the adapter; the state flow follows each adapter broadcast on its own, so this is for a caller that
     * changed something the adapter does not broadcast, such as a bond.
     */
    override fun refreshState() {
        processLifecycle.coroutineScope.launch(dispatchers.default) { refreshSafely() }
    }

    override fun isValid(bleAddress: String): Boolean = BluetoothAdapter.checkBluetoothAddress(bleAddress)

    override suspend fun bond(device: BleDevice, pin: String?) {
        val macAddress = device.address
        bondEvents.watch(macAddress)
        try {
            adapter.bond(macAddress, pin)
        } finally {
            // The bonded cache follows the bond's outcome even when the bond itself is cancelled: the refresh's
            // mutex would otherwise drop the finally's refresh, and refreshSafely keeps a failed read from masking
            // the bond's own outcome.
            withContext(NonCancellable) { refreshSafely() }
        }
    }

    internal suspend fun updateBluetoothState() = refreshMutex.withLock {
        val enabled = adapter.isEnabled
        var hasPermissions = adapter.hasBluetoothPermissions()
        val bondedDevices =
            if (hasPermissions) {
                try {
                    getBondedAppPeripherals()
                } catch (e: SecurityException) {
                    Logger.w(e) { "SecurityException accessing bonded devices. Missing BLUETOOTH_CONNECT?" }
                    hasPermissions = false
                    emptyList()
                }
            } else {
                emptyList()
            }

        val newState = BluetoothState(hasPermissions = hasPermissions, enabled = enabled, bondedDevices = bondedDevices)

        _state.emit(newState)
        Logger.d { "Detected our bluetooth access=$newState" }
    }

    private suspend fun getBondedAppPeripherals(): List<BleDevice> {
        val bonded = adapter.bondedDevices()
        val bondedAddresses = bonded.mapTo(mutableSetOf()) { it.address }
        // Evict entries for devices that are no longer bonded and update names in case the
        // user renamed the device in firmware since the cache was populated.
        deviceCache.keys.retainAll(bondedAddresses)
        return bonded.map { device ->
            val cached = deviceCache.getOrPut(device.address) { MeshtasticBleDevice(device.address, device.name) }
            // If the name changed (firmware rename, etc.), replace the cached entry and return the new one.
            if (cached.name != device.name) {
                val updated = MeshtasticBleDevice(device.address, device.name)
                deviceCache[device.address] = updated
                updated
            } else {
                cached
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun isBonded(address: String): Boolean {
        bondEvents.watch(address)
        return try {
            adapter.isBonded(address)
        } catch (e: SecurityException) {
            Logger.w(e) { "SecurityException checking bonded devices. Missing BLUETOOTH_CONNECT?" }
            false
        }
    }
}

/** One bonded device as reported by the adapter. */
internal data class BondedDeviceInfo(val address: String, val name: String?)

/** The framework adapter operations [AndroidBluetoothRepository] depends on. */
internal interface BluetoothAdapterAccess {
    val isSupported: Boolean

    val isEnabled: Boolean

    fun hasBluetoothPermissions(): Boolean

    /** Reads the adapter's bonded devices; may throw SecurityException without the connect permission. */
    suspend fun bondedDevices(): List<BondedDeviceInfo>

    fun isBonded(address: String): Boolean

    suspend fun bond(address: String, pin: String?)
}

/** The platform adapter behind [BluetoothAdapterAccess]. */
@SuppressLint("MissingPermission")
internal class AndroidBluetoothAdapterAccess(private val context: Context) : BluetoothAdapterAccess {
    private val bluetoothAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    override val isSupported: Boolean
        get() = context.hasBluetoothLe()

    override val isEnabled: Boolean
        get() = bluetoothAdapter?.isEnabled == true

    override fun hasBluetoothPermissions(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val hasConnect =
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        val hasScan =
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        hasConnect && hasScan
    } else {
        // Pre-Android 12: classic Bluetooth permissions are install-time.
        true
    }

    override suspend fun bondedDevices(): List<BondedDeviceInfo> =
        bluetoothAdapter?.bondedDevices?.map { BondedDeviceInfo(it.address, it.name) } ?: emptyList()

    override fun isBonded(address: String): Boolean =
        bluetoothAdapter?.bondedDevices?.any { it.address.equals(address, ignoreCase = true) } ?: false

    @Suppress("TooGenericExceptionThrown")
    override suspend fun bond(address: String, pin: String?) {
        val bluetoothAdapter = bluetoothAdapter ?: throw Exception("Bluetooth adapter unavailable")
        BondCoordinator(AndroidBondPlatform(context, bluetoothAdapter)).bond(address, pin)
    }
}

/** How [AndroidBluetoothRepository] observes adapter state broadcasts. */
internal interface AdapterStateBroadcasts {
    /**
     * Registers for [action] under [flag] and calls [onChange] with the broadcast's adapter state until the handle is
     * closed, or null when the broadcast carries no reading.
     */
    fun register(action: String, flag: Int, onChange: (state: Int?) -> Unit): AutoCloseable
}

/** The platform receiver behind [AdapterStateBroadcasts]. */
internal class AndroidAdapterStateBroadcasts(private val context: Context) : AdapterStateBroadcasts {
    override fun register(action: String, flag: Int, onChange: (state: Int?) -> Unit): AutoCloseable {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    onChange(intent?.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR))
                }
            }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), flag)
        return AutoCloseable { context.unregisterReceiver(receiver) }
    }
}
