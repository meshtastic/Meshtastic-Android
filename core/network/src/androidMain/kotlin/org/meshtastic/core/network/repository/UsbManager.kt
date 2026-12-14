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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.core.app.PendingIntentCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import org.meshtastic.core.common.util.getParcelableExtraCompat
import org.meshtastic.core.common.util.registerReceiverCompat

internal const val ACTION_USB_PERMISSION = "org.meshtastic.app.USB_PERMISSION"

internal fun UsbManager.requestPermission(context: Context, device: UsbDevice): Flow<Boolean> = usbPermissionResultFlow(
    context = context,
    device = device,
    hasPermission = ::hasPermission,
    requestPermission = { permissionIntent -> this.requestPermission(device, permissionIntent) },
)

internal fun usbPermissionResultFlow(
    context: Context,
    device: UsbDevice,
    hasPermission: (UsbDevice) -> Boolean,
    requestPermission: (android.app.PendingIntent) -> Unit,
): Flow<Boolean> = usbPermissionFlow(device = device, hasPermission = { hasPermission(device) }) { onResult ->
    val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (ACTION_USB_PERMISSION != intent.action) return
                onResult(
                    intent.getParcelableExtraCompat<UsbDevice>(UsbManager.EXTRA_DEVICE),
                    intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false),
                )
            }
        }
    val permissionIntent =
        checkNotNull(
            PendingIntentCompat.getBroadcast(
                context,
                0,
                Intent(ACTION_USB_PERMISSION).apply { `package` = context.packageName },
                0,
                true,
            ),
        )
    context.registerReceiverCompat(
        receiver,
        IntentFilter(ACTION_USB_PERMISSION),
        ContextCompat.RECEIVER_NOT_EXPORTED,
    )
    object : UsbPermissionSession {
        override fun request() = requestPermission(permissionIntent)

        override fun close() = context.unregisterReceiver(receiver)
    }
}

/** A registered result receiver and the pending request it answers. */
internal interface UsbPermissionSession {
    fun request()

    fun close()
}

/**
 * Registers through [open] before requesting, so the result cannot be missed, and closes the session once the flow
 * ends. [open] reports each broadcast as its device and granted extra.
 */
internal fun <D : Any> usbPermissionFlow(
    device: D,
    hasPermission: () -> Boolean,
    open: (onResult: (resultDevice: D?, grantedExtra: Boolean) -> Unit) -> UsbPermissionSession,
): Flow<Boolean> = callbackFlow {
    val session = open { resultDevice, grantedExtra ->
        val granted =
            usbPermissionOutcome(
                requested = device,
                resultDevice = resultDevice,
                grantedExtra = { grantedExtra },
                hasPermission = hasPermission,
            ) ?: return@open
        trySend(granted)
        close()
    }
    session.request()

    awaitClose { session.close() }
}

/**
 * Outcome of a USB permission broadcast for [requested]: null when it answers another device's request, else whether
 * permission is granted. A result without a device is a denial, and a broadcast grant counts only once the platform
 * confirms it.
 */
internal fun <D : Any> usbPermissionOutcome(
    requested: D,
    resultDevice: D?,
    grantedExtra: () -> Boolean,
    hasPermission: () -> Boolean,
): Boolean? = when {
    resultDevice == null -> false
    resultDevice != requested -> null
    else -> grantedExtra() && hasPermission()
}
