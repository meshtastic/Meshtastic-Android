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

import org.meshtastic.feature.wifiprovision.ui.ConfirmDevicePreview
import org.meshtastic.feature.wifiprovision.ui.ConnectedFailedPreview
import org.meshtastic.feature.wifiprovision.ui.ConnectedSuccessPreview
import org.meshtastic.feature.wifiprovision.ui.ConnectedWithNetworksPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceFoundPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceListEmptyPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceListOpaqueIdentifiersPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceListPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceListScanningPreview
import org.meshtastic.feature.wifiprovision.ui.DeviceNotFoundPreview
import org.meshtastic.feature.wifiprovision.ui.MpwrdDisclaimerBannerPreview
import org.meshtastic.feature.wifiprovision.ui.NetworkRowPreview
import org.meshtastic.feature.wifiprovision.ui.ProvisionStatusCardSuccessPreview
import org.meshtastic.feature.wifiprovision.ui.ScanningBlePreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.Variant
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class WifiProvisionScreenshotTests {
    @Test
    fun screenshotScanningBle() =
        capture("WifiProvisionScreenshotTests/ScreenshotScanningBle", LightDark) { ScanningBlePreview() }

    @Test
    fun screenshotDeviceFound() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceFound", LightDark) { DeviceFoundPreview() }

    @Test
    fun screenshotConnectedWithNetworks() =
        capture("WifiProvisionScreenshotTests/ScreenshotConnectedWithNetworks", LightDark) {
            ConnectedWithNetworksPreview()
        }

    @Test
    fun screenshotConnectedSuccess() =
        capture("WifiProvisionScreenshotTests/ScreenshotConnectedSuccess", LightDark) { ConnectedSuccessPreview() }

    @Test
    fun screenshotConnectedFailed() =
        capture("WifiProvisionScreenshotTests/ScreenshotConnectedFailed", LightDark) { ConnectedFailedPreview() }

    @Test
    fun screenshotNetworkRow() =
        capture("WifiProvisionScreenshotTests/ScreenshotNetworkRow", LightDark) { NetworkRowPreview() }

    @Test
    fun screenshotProvisionStatusCardSuccess() =
        capture("WifiProvisionScreenshotTests/ScreenshotProvisionStatusCardSuccess", LightDark) {
            ProvisionStatusCardSuccessPreview()
        }

    @Test
    fun screenshotMpwrdDisclaimerBanner() =
        capture("WifiProvisionScreenshotTests/ScreenshotMpwrdDisclaimerBanner", LightDark) {
            MpwrdDisclaimerBannerPreview()
        }

    // Device choice and confirmation: phone (light and dark), a wide window that exercises the width rule, and the
    // largest font scale, which must not clip a row, a label or a button.
    @Test
    fun screenshotDeviceList() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceList", LightDark) { DeviceListPreview() }

    @Test
    fun screenshotDeviceListWide() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceListWide",
        listOf(
            Variant("wide", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP),
            Variant("wide dark", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP, dark = true),
        ),
    ) {
        DeviceListPreview()
    }

    @Test
    fun screenshotDeviceListLargeFont() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceListLargeFont",
        listOf(Variant("font scale 2x", widthDp = PHONE_DP, heightDp = LARGE_FONT_HEIGHT_DP, fontScale = 2.0f)),
    ) {
        DeviceListPreview()
    }

    @Test
    fun screenshotDeviceListScanning() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceListScanning", LightDark) { DeviceListScanningPreview() }

    @Test
    fun screenshotDeviceListScanningWide() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceListScanningWide",
        listOf(
            Variant("wide", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP),
            Variant("wide dark", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP, dark = true),
        ),
    ) {
        DeviceListScanningPreview()
    }

    @Test
    fun screenshotDeviceListEmpty() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceListEmpty", LightDark) { DeviceListEmptyPreview() }

    @Test
    fun screenshotDeviceListEmptyWide() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceListEmptyWide",
        listOf(
            Variant("wide", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP),
            Variant("wide dark", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP, dark = true),
        ),
    ) {
        DeviceListEmptyPreview()
    }

    @Test
    fun screenshotDeviceListEmptyLargeFont() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceListEmptyLargeFont",
        listOf(Variant("font scale 2x", widthDp = PHONE_DP, heightDp = LARGE_FONT_HEIGHT_DP, fontScale = 2.0f)),
    ) {
        DeviceListEmptyPreview()
    }

    @Test
    fun screenshotConfirmDevice() =
        capture("WifiProvisionScreenshotTests/ScreenshotConfirmDevice", LightDark) { ConfirmDevicePreview() }

    @Test
    fun screenshotConfirmDeviceWide() = capture(
        "WifiProvisionScreenshotTests/ScreenshotConfirmDeviceWide",
        listOf(
            Variant("wide", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP),
            Variant("wide dark", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP, dark = true),
        ),
    ) {
        ConfirmDevicePreview()
    }

    @Test
    fun screenshotConfirmDeviceLargeFont() = capture(
        "WifiProvisionScreenshotTests/ScreenshotConfirmDeviceLargeFont",
        listOf(Variant("font scale 2x", widthDp = PHONE_DP, heightDp = LARGE_FONT_HEIGHT_DP, fontScale = 2.0f)),
    ) {
        ConfirmDevicePreview()
    }

    @Test
    fun screenshotDeviceFoundWide() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceFoundWide",
        listOf(
            Variant("wide", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP),
            Variant("wide dark", widthDp = WIDE_DP, heightDp = WIDE_HEIGHT_DP, dark = true),
        ),
    ) {
        DeviceFoundPreview()
    }

    @Test
    fun screenshotDeviceFoundLargeFont() = capture(
        "WifiProvisionScreenshotTests/ScreenshotDeviceFoundLargeFont",
        listOf(Variant("font scale 2x", widthDp = PHONE_DP, heightDp = LARGE_FONT_HEIGHT_DP, fontScale = 2.0f)),
    ) {
        DeviceFoundPreview()
    }

    @Test
    fun screenshotDeviceNotFound() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceNotFound", LightDark) { DeviceNotFoundPreview() }

    @Test
    fun screenshotDeviceListOpaqueIdentifiers() =
        capture("WifiProvisionScreenshotTests/ScreenshotDeviceListOpaqueIdentifiers", LightDark) {
            DeviceListOpaqueIdentifiersPreview()
        }
}

private const val PHONE_DP = 411
private const val LARGE_FONT_HEIGHT_DP = 1600
private const val WIDE_DP = 900
private const val WIDE_HEIGHT_DP = 640
