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
package org.meshtastic.feature.firmware.ota.link.kable

import android.os.Build
import com.juul.kable.AndroidPeripheral
import com.juul.kable.ExperimentalKableApi
import com.juul.kable.NotConnectedException
import com.juul.kable.Peripheral
import com.juul.kable.PeripheralBuilder
import com.juul.kable.toIdentifier
import org.meshtastic.feature.firmware.ota.i
import org.meshtastic.feature.firmware.ota.w
import org.meshtastic.sdk.LogSink

internal actual fun createKablePeripheral(address: String, builderAction: PeripheralBuilder.() -> Unit): Peripheral =
    com.juul.kable.Peripheral(address.toIdentifier(), builderAction)

/** ATT protocol header size (opcode + handle) subtracted from MTU to get the usable payload. */
private const val ATT_HEADER_SIZE = 3

// Reads the live MTU rather than [atConnect], since Android can renegotiate it after connect.
internal actual fun Peripheral.negotiatedMaxWriteLength(atConnect: Int?): Int? {
    val mtu = (this as? AndroidPeripheral)?.mtu?.value ?: return null
    return attPayloadLength(mtu)
}

/** The write payload an ATT [mtu] allows: the MTU less the ATT header, capped at the largest attribute value. */
internal fun attPayloadLength(mtu: Int): Int? =
    (mtu - ATT_HEADER_SIZE).coerceAtMost(MAX_ATTRIBUTE_LENGTH).takeIf { it > 0 }

internal actual fun Peripheral.requestHighConnectionPriority(log: LogSink): Boolean {
    val androidPeripheral = this as? AndroidPeripheral ?: return false
    return runCatching { androidPeripheral.requestConnectionPriority(AndroidPeripheral.Priority.High) }
        .onFailure { log.w(KABLE_LINK_TAG, it) { "requestConnectionPriority(High) threw" } }
        .getOrDefault(false)
}

/** A stable label, so the field logs show when refresh() stops working and on which API level. */
private const val REFRESH_LOG_LABEL = "gatt-cache-refresh"

@OptIn(ExperimentalKableApi::class)
internal actual fun Peripheral.refreshGattCache(log: LogSink): Boolean {
    val androidPeripheral =
        this as? AndroidPeripheral
            ?: run {
                log.refreshFailure("not-android peripheral=${javaClass.name}")
                return false
            }
    return try {
        val refreshed = androidPeripheral.refreshGattCache()
        log.i(KABLE_LINK_TAG) {
            "$REFRESH_LOG_LABEL outcome=${if (refreshed) "refreshed" else "refused"} sdk=${Build.VERSION.SDK_INT}"
        }
        refreshed
    } catch (e: NotConnectedException) {
        log.refreshFailure("not-connected", e)
        false
    } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
        log.refreshFailure("invoke-failed", e)
        false
    }
}

private fun LogSink.refreshFailure(outcome: String, cause: Throwable? = null) {
    w(KABLE_LINK_TAG, cause) { "$REFRESH_LOG_LABEL outcome=$outcome sdk=${Build.VERSION.SDK_INT}" }
}
