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

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.service.di.CoreServiceAndroidAccessors

/** This receiver starts the MeshService on boot if a device was previously connected. */
class BootCompleteReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val accessors = graphAccessor<CoreServiceAndroidAccessors>()
        BootCompleteHandler(
            meshPrefs = accessors.meshPrefs,
            dispatchers = accessors.coroutineDispatchers,
            serviceNotifications = accessors.meshNotificationManager,
            hasBluetoothConnect = context::hasBluetoothConnectPermission,
            startService = { MeshService.startService(context, ServiceStartTrigger.BootCompleted) },
        )
            .handle(intent.action) {
                val pendingResult = goAsync()
                pendingResult::finish
            }
    }
}

/**
 * True when the app currently holds the permission a BLE connection needs.
 *
 * Pre-Android-12 there is no runtime Bluetooth permission — the platform gates the *scan* on location, but an already
 * bonded device can be reconnected without it — so a reconnect is never blocked on those releases.
 */
private fun Context.hasBluetoothConnectPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
    ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
    PackageManager.PERMISSION_GRANTED
