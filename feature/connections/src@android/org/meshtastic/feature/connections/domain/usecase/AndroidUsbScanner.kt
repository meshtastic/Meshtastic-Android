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
package org.meshtastic.feature.connections.domain.usecase

import android.hardware.usb.UsbManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.network.repository.UsbRepository
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.feature.connections.model.AndroidUsbDeviceData
import org.meshtastic.feature.connections.model.DeviceListEntry

/** Android [UsbScanner] over [UsbRepository]'s attached serial devices. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidUsbScanner(
    private val usbRepository: UsbRepository,
    private val radioInterfaceService: RadioInterfaceService,
    private val usbManagerLazy: Lazy<UsbManager?>,
) : UsbScanner {
    override fun scanUsbDevices(): Flow<List<DeviceListEntry.Usb>> = usbRepository.serialDevices.map { usb ->
        usb.map { (stableKey, d) ->
            DeviceListEntry.Usb(
                usbData = AndroidUsbDeviceData(d),
                name = d.device.deviceName,
                // Address must be the stable map key, not the device path: the path (deviceName) is reassigned
                // on every re-enumeration, so a path-based saved address can't survive a reboot/replug.
                fullAddress = radioInterfaceService.toInterfaceAddress(InterfaceId.SERIAL, stableKey),
                bonded = usbManagerLazy.value?.hasPermission(d.device) == true,
            )
        }
    }
}
