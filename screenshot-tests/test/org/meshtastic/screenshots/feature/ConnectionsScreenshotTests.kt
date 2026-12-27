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

/*
 * Copyright (c) $YEAR Meshtastic LLC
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

package org.meshtastic.screenshots.feature

import org.meshtastic.feature.connections.component.ConnectingDeviceInfoNodesPreview
import org.meshtastic.feature.connections.component.ConnectingDeviceInfoPreview
import org.meshtastic.feature.connections.component.DemoModeSectionPreview
import org.meshtastic.feature.connections.component.DeviceListItemPreview
import org.meshtastic.feature.connections.component.DeviceSectionHeaderPreview
import org.meshtastic.feature.connections.component.DisconnectButtonPreview
import org.meshtastic.feature.connections.component.LiveUpdateCardOffPreview
import org.meshtastic.feature.connections.component.LiveUpdateCardTrackingPreview
import org.meshtastic.feature.connections.component.TransportSelectorNoBluetoothPreview
import org.meshtastic.feature.connections.component.TransportSelectorNoUsbPreview
import org.meshtastic.feature.connections.component.TransportSelectorPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class ConnectionsScreenshotTests {
    @Test
    fun screenshotDeviceListItem() =
        capture("ConnectionsScreenshotTests/ScreenshotDeviceListItem", LightDark) { DeviceListItemPreview() }

    @Test
    fun screenshotDisconnectButton() =
        capture("ConnectionsScreenshotTests/ScreenshotDisconnectButton", LightDark) { DisconnectButtonPreview() }

    @Test
    fun screenshotConnectingDeviceInfo() =
        capture("ConnectionsScreenshotTests/ScreenshotConnectingDeviceInfo", LightDark) {
            ConnectingDeviceInfoPreview()
        }

    @Test
    fun screenshotConnectingDeviceInfoNodes() =
        capture("ConnectionsScreenshotTests/ScreenshotConnectingDeviceInfoNodes", LightDark) {
            ConnectingDeviceInfoNodesPreview()
        }

    @Test
    fun screenshotDeviceSectionHeader() =
        capture("ConnectionsScreenshotTests/ScreenshotDeviceSectionHeader", LightDark) { DeviceSectionHeaderPreview() }

    @Test
    fun screenshotTransportSelector() =
        capture("ConnectionsScreenshotTests/ScreenshotTransportSelector", LightDark) { TransportSelectorPreview() }

    @Test
    fun screenshotTransportSelectorNoBluetooth() =
        capture("ConnectionsScreenshotTests/ScreenshotTransportSelectorNoBluetooth", LightDark) {
            TransportSelectorNoBluetoothPreview()
        }

    @Test
    fun screenshotTransportSelectorNoUsb() =
        capture("ConnectionsScreenshotTests/ScreenshotTransportSelectorNoUsb", LightDark) {
            TransportSelectorNoUsbPreview()
        }

    @Test
    fun screenshotDemoModeSection() =
        capture("ConnectionsScreenshotTests/ScreenshotDemoModeSection", LightDark) { DemoModeSectionPreview() }

    @Test
    fun screenshotLiveUpdateCardOff() =
        capture("ConnectionsScreenshotTests/ScreenshotLiveUpdateCardOff", LightDark) { LiveUpdateCardOffPreview() }

    @Test
    fun screenshotLiveUpdateCardTracking() =
        capture("ConnectionsScreenshotTests/ScreenshotLiveUpdateCardTracking", LightDark) {
            LiveUpdateCardTrackingPreview()
        }
}
