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
@file:Suppress("TooGenericExceptionCaught")

package org.meshtastic.core.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.common.hasLocationPermission
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.common.util.isValidDeviceAddress
import org.meshtastic.core.model.DeviceVersion
import org.meshtastic.core.model.util.anonymize
import org.meshtastic.core.repository.MeshConnectionManager
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioLinks
import org.meshtastic.core.service.di.CoreServiceAndroidAccessors
import kotlin.time.Duration.Companion.seconds

/**
 * Android foreground service that hosts the Meshtastic mesh radio connection.
 *
 * Acts as the lifecycle anchor for the [MeshServiceOrchestrator], which manages all manager initialization and
 * connection state.
 */
@Suppress("LargeClass")
class MeshService : Service() {

    private val accessors: CoreServiceAndroidAccessors by lazy { graphAccessor<CoreServiceAndroidAccessors>() }

    private val radioInterfaceService: RadioInterfaceService by lazy { accessors.radioInterfaceService }

    private val radioLinks: RadioLinks by lazy { accessors.radioLinks }

    private val connectionManager: MeshConnectionManager by lazy { accessors.meshConnectionManager }

    private val notifications: MeshNotificationManager by lazy { accessors.meshNotificationManager }

    /** Android-typed accessor for the foreground service notification. */
    private val androidNotifications: MeshNotificationManagerImpl
        get() = notifications as MeshNotificationManagerImpl

    private val orchestrator: MeshServiceOrchestrator by lazy { accessors.meshServiceOrchestrator }

    private val conversationShortcutPublisher: ConversationShortcutPublisher by lazy {
        accessors.conversationShortcutPublisher
    }

    private val radioOperationLock: RadioOperationLock by lazy { accessors.radioOperationLock }

    private val quickSettingsTileController: QuickSettingsTileController by lazy {
        accessors.quickSettingsTileController
    }

    private var isServiceInitialized = false

    /**
     * Scope for short-lived coroutines owned by this service (e.g. waiting for the selected-device address to load).
     * Canceled in [onDestroy].
     */
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Active job waiting for the selected-device address to be loaded from DataStore. Null when no wait is pending
     * (either the address was already valid at [onStartCommand] time, or the wait already resolved).
     */
    private var addressWaitJob: Job? = null

    /** Stops the service once the user leaves the app on a TV. Null elsewhere. */
    private var leaveOnTvJob: Job? = null

    /** The latest [BackgroundLocationUse.active], read by each foreground promotion. */
    private var locationInUse = false

    /**
     * Partial wake lock held while the foreground service is running. Prevents the CPU from being throttled while the
     * TAK server's keepalive coroutines, socket writes, and mesh packet handlers need to run on a regular cadence.
     * Without this, OEM battery optimizations can pause coroutines for long enough that connected TAK clients
     * (ATAK/iTAK) time out waiting for data, even though the foreground service itself keeps the process alive.
     */
    private var wakeLock: PowerManager.WakeLock? = null

    /** Keeps the CPU up for exactly as long as a long radio operation is in flight. See [OperationWakeLock]. */
    private val operationWakeLock by lazy { OperationWakeLock(this, serviceScope) }

    /**
     * Keeps the CPU up while the MQTT proxy holds a broker connection. Once the CPU suspends the client's keepalive
     * timer stops with it, and the broker drops a client it has not heard from. Released per
     * [proxyWakeLockReleaseDelayMs].
     */
    private val mqttProxyWakeLock by lazy {
        OperationWakeLock(this, serviceScope, tag = "Meshtastic::MeshServiceMqttProxy", purpose = "the MQTT proxy")
    }

    companion object {
        fun createIntent(context: Context) = Intent(context, MeshService::class.java)

        val minDeviceVersion = DeviceVersion(DeviceVersion.MIN_FW_VERSION)
        val absoluteMinDeviceVersion = DeviceVersion(DeviceVersion.ABS_MIN_FW_VERSION)

        private const val WAKE_LOCK_TIMEOUT_MS = 30L * 60L * 1_000L // 30 minutes

        /**
         * How long [onStartCommand] will keep the service alive waiting for the selected-device address flow to emit a
         * valid value before concluding that no device is genuinely selected. Covers cold-start DataStore load time;
         * only the initial null/blank value is treated as transient.
         */
        private val DEVICE_ADDRESS_SETTLE = 5.seconds
    }

    override fun onCreate() {
        super.onCreate()
        Logger.i { "Creating mesh service" }

        try {
            orchestrator.start()
            isServiceInitialized = true
        } catch (e: IllegalStateException) {
            Logger.e(e) { "MeshService: DI not ready, stopping service" }
            stopSelf()
            return
        }

        // Keep conversation shortcuts published for the whole service lifetime (not only during an Android Auto
        // session) so message notifications can link to them and get Conversations-section treatment on phones.
        conversationShortcutPublisher.startObserving(serviceScope)
        quickSettingsTileController.startObserving()

        // Hold a wake lock for as long as — and no longer than — some radio operation is in flight.
        serviceScope.launch {
            radioOperationLock.holders.collect { holders ->
                if (holders.isEmpty()) operationWakeLock.stop() else operationWakeLock.start()
            }
        }
        serviceScope.launch {
            accessors.mqttManager.mqttConnectionState
                .map { it.proxyWakeLockReleaseDelayMs() }
                .distinctUntilChanged()
                .collectLatest { releaseDelayMs ->
                    if (releaseDelayMs == null) {
                        mqttProxyWakeLock.start()
                    } else {
                        if (releaseDelayMs > 0) mqttProxyWakeLock.start()
                        delay(releaseDelayMs)
                        mqttProxyWakeLock.stop()
                    }
                }
        }

        serviceScope.launch {
            accessors.backgroundLocationUse.active.collect { inUse ->
                val changed = inUse != locationInUse
                locationInUse = inUse
                if (changed) {
                    startForegroundSafely(androidNotifications.getServiceNotification(), currentServiceType())
                }
            }
        }
    }

    private fun currentServiceType(): Int = ForegroundStartPolicy.foregroundServiceType(
        locationInUse = locationInUse,
        hasLocationPermission = hasLocationPermission(precise = true),
        appInForeground = isAppInForeground(),
        holdsLocation = holdsLocationType(),
    )

    /** [startId] keeps the stop from destroying the service under a start the user has just made by coming back. */
    private fun stopWhenAppLeftOnTv(startId: Int) {
        if (!isTv()) return
        leaveOnTvJob?.cancel()
        leaveOnTvJob = serviceScope.launch {
            awaitAppLeft(
                appState = accessors.processLifecycle.currentStateFlow,
                operationActive = radioOperationLock.holders.map { it.isNotEmpty() },
            )
            Logger.i { "MeshService: app left on a TV; stopping" }
            stopSelf(startId)
        }
    }

    @Suppress("ReturnCount")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isServiceInitialized) {
            // Also a never-reached-foreground path: stop promptly so the pending-start watchdog cannot fire.
            Logger.w { "onStartCommand called but service is not initialized (likely DI failure). Stopping." }
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        // Queue the localized status render asynchronously. startForeground uses the last cached notification, or an
        // immediate application-label fallback, and the renderer updates the same notification ID when it completes.
        connectionManager.updateStatusNotification()
        val notification = androidNotifications.getServiceNotification()

        // Recomputed on every start command, which is load-bearing: MainActivity.onStart() re-issues startService()
        // on each app open, so a service that began in the background with connectedDevice only (location is
        // while-in-use restricted there) upgrades to connectedDevice|location the next time the user opens the app.
        val foregroundServiceType = currentServiceType()

        // Start foreground FIRST. Android requires startForeground() within ~5s of onStartCommand and before any
        // potentially-blocking work. We never defer this — even when the selected-device address is not yet loaded.
        if (!startForegroundSafely(notification, foregroundServiceType)) {
            // We were reached via startForegroundService(), so ActivityManager has armed a ~5s watchdog that kills
            // the process with ForegroundServiceDidNotStartInTimeException unless this service either enters the
            // foreground or goes away. We could not enter the foreground, so we must go away — immediately, and
            // without START_STICKY, which would only have the system restart us into the same restricted state.
            Logger.w { "MeshService: could not enter foreground; stopping to release the pending-start watchdog" }
            stopServiceCleanly()
            return START_NOT_STICKY
        }
        stopWhenAppLeftOnTv(startId)

        val address = radioInterfaceService.getDeviceAddress()
        if (isValidDeviceAddress(address) && radioLinks.isAddressValid(address)) {
            // Address is already loaded and valid — proceed normally.
            addressWaitJob?.cancel()
            addressWaitJob = null
            acquireWakeLock()
            Logger.i { "MeshService: selected device ready (${address.anonymize}), staying foreground" }
            return START_STICKY
        }

        // Address is currently null/blank/sentinel. This may be a transient state while DataStore emits the persisted
        // value (cold-start race: RadioPrefsImpl.devAddr starts as null until the first DataStore emission). Make no
        // irreversible stopSelf() decision here; wait briefly for the address flow to settle.
        Logger.i { "MeshService: selected address not yet loaded (${address.anonymize}); waiting for address flow" }
        scheduleDeviceAddressResolution()
        return START_STICKY
    }

    /**
     * Waits for [RadioInterfaceService.currentDeviceAddressFlow] to emit a valid device address. Resolves the transient
     * null/blank window at cold start without busy-polling [RadioInterfaceService.getDeviceAddress].
     * - On a valid emission: acquires the wake lock and the service continues as a normal foreground service.
     * - On timeout (no valid address observed): concludes no device is genuinely selected and stops cleanly.
     *
     * Uses [first] with a predicate rather than `drop(1)` so we never skip an already-current valid StateFlow value: if
     * the address arrived between the synchronous [onStartCommand] read and this subscription, [first] returns it
     * immediately instead of waiting the full timeout and spuriously stopping a service that has a valid device.
     */
    private fun scheduleDeviceAddressResolution() {
        addressWaitJob?.cancel()
        addressWaitJob = serviceScope.launch {
            val resolved =
                withTimeoutOrNull(DEVICE_ADDRESS_SETTLE) {
                    radioInterfaceService.currentDeviceAddressFlow.first(::isValidDeviceAddress)
                }
            when (serviceStayAliveDecision(resolved, radioOperationLock.isActive, radioLinks::isAddressValid)) {
                ServiceStayAliveDecision.STAY_FOR_DEVICE -> {
                    Logger.i {
                        "MeshService: selected device resolved (${resolved.anonymize}) after address-flow wait"
                    }
                    acquireWakeLock()
                }

                ServiceStayAliveDecision.STAY_FOR_OPERATION ->
                    Logger.i { "MeshService: no device selected, but a radio operation is in flight; staying up" }

                ServiceStayAliveDecision.STOP -> {
                    Logger.i { "MeshService: no connectable device selected after address flow settled; stopping" }
                    stopServiceCleanly()
                }
            }
        }
    }

    /** Releases everything this service holds and stops it. Safe to call before it ever reached the foreground. */
    private fun stopServiceCleanly() {
        releaseWakeLock()
        operationWakeLock.stop()
        mqttProxyWakeLock.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val powerManager = getSystemService(POWER_SERVICE) as PowerManager
            val lock =
                powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Meshtastic::MeshServiceWakeLock").apply {
                    setReferenceCounted(false)
                }
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = lock
            Logger.i { "Acquired partial wake lock for mesh service" }
        } catch (e: SecurityException) {
            Logger.w(e) { "Failed to acquire wake lock — WAKE_LOCK permission missing?" }
        } catch (e: Exception) {
            Logger.w(e) { "Failed to acquire wake lock" }
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        try {
            if (lock.isHeld) {
                lock.release()
                Logger.i { "Released partial wake lock for mesh service" }
            }
        } catch (e: Exception) {
            Logger.w(e) { "Failed to release wake lock" }
        } finally {
            wakeLock = null
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Logger.i { "Mesh service: onTaskRemoved" }
    }

    // Required by Service — this is a started service (not bound), so always returns null.
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Logger.i { "Destroying mesh service" }
        conversationShortcutPublisher.stopObserving()
        addressWaitJob?.cancel()
        addressWaitJob = null
        serviceScope.cancel()
        releaseWakeLock()
        operationWakeLock.stop()
        mqttProxyWakeLock.stop()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (isServiceInitialized) {
            orchestrator.stop()
        }
        super.onDestroy()
    }
}
