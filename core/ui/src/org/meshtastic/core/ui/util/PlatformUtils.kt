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
@file:Suppress("TooManyFunctions")

package org.meshtastic.core.ui.util

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.common.util.CommonUri

/** Returns a function to open the platform's NFC settings. */
@Composable expect fun rememberOpenNfcSettings(): () -> Unit

/** Returns a function to show a toast message. */
@Composable expect fun rememberShowToast(): suspend (String) -> Unit

/** Returns a function to show a toast message from a string resource. */
@Composable expect fun rememberShowToastResource(): suspend (StringResource) -> Unit

/** Returns a function to open the platform's map application at the given coordinates. */
@Composable expect fun rememberOpenMap(): (latitude: Double, longitude: Double, label: String) -> Unit

/**
 * Returns a function that hands [text] to the platform's share mechanism, so the user can send it through any app they
 * have. [subject] titles the share where the platform shows one.
 *
 * Distinct from copying to the clipboard: the clipboard makes the user find the destination themselves, which is the
 * difference between sharing with someone in the room and sharing with someone who is not.
 */
@Composable expect fun rememberShareText(): (text: String, subject: String) -> Unit

/**
 * Like [rememberShareText], and attaches [image] where the platform's share carries one. [text] stays in the share so a
 * target that drops images still receives it. Where [shareSavesImage] is true it saves [image] as a PNG instead.
 */
@Composable expect fun rememberShareTextWithImage(): (text: String, subject: String, image: ImageBitmap) -> Unit

/** Whether [rememberShareTextWithImage] saves the image to a file, because the platform has no share sheet for it. */
expect fun shareSavesImage(): Boolean

/** Returns a function to open the platform's browser with the given URL. */
@Composable expect fun rememberOpenUrl(): (url: String) -> Unit

/** Returns a launcher function to prompt the user to save a file. The callback receives the saved file URI. */
@Composable
expect fun rememberSaveFileLauncher(
    onUriReceived: (CommonUri) -> Unit,
): (defaultFilename: String, mimeType: String) -> Unit

/** Returns a launcher function to prompt the user to open/pick a file. The callback receives the selected file URI. */
@Composable expect fun rememberOpenFileLauncher(onUriReceived: (CommonUri?) -> Unit): (mimeType: String) -> Unit

/**
 * Returns a launcher that prompts the user to pick a *directory*. The callback receives a tree URI, or `null` if the
 * user cancelled.
 *
 * Distinct from [rememberSaveFileLauncher] because a tree URI grants access to the picked directory's contents, which a
 * single-document URI does not. Needed where the app must inspect a volume before writing to it — for example reading a
 * UF2 bootloader's `INFO_UF2.TXT` to confirm which board it is and that the volume really is a bootloader drive.
 */
@Composable expect fun rememberOpenDocumentTreeLauncher(onTreeUriSelect: (CommonUri?) -> Unit): () -> Unit

/** Returns a launcher to open the platform's location settings. */
@Composable expect fun rememberOpenLocationSettings(): () -> Unit

/** Returns a launcher to open the platform's Bluetooth settings. */
@Composable expect fun rememberOpenBluetoothSettings(): () -> Unit

/** Returns a launcher to open the platform's Wi-Fi settings. */
@Composable expect fun rememberOpenWifiSettings(): () -> Unit

/**
 * Returns whether GPS/location services are currently disabled at the system level. Always `false` on platforms where
 * this concept doesn't apply.
 */
@Composable expect fun isGpsDisabled(): Boolean

/**
 * True where a BLE scan additionally requires system **Location Services** to be switched on, over and above holding
 * the permission — Android 11 and lower. On those releases a scan with location turned off returns zero results and
 * reports no error, which is indistinguishable from "no devices nearby" unless the UI says otherwise.
 */
expect val bleScanRequiresLocationServices: Boolean

/**
 * Returns whether Bluetooth is currently turned off at the system level (the adapter exists but is disabled). Always
 * `false` on devices without Bluetooth and on platforms where the concept doesn't apply.
 */
@Composable expect fun isBluetoothDisabled(): Boolean

/** Returns whether the device has Bluetooth LE hardware at all, so a BLE surface is worth offering. */
@Composable expect fun isBluetoothSupported(): Boolean

/**
 * Returns whether the device currently lacks any transport that can back the network-scan discovery (no active Wi-Fi,
 * Ethernet, or VPN). Cellular alone is **not** sufficient — a carrier uplink does not place the device on the same
 * segment as a Meshtastic node — so a cellular-only state surfaces the "connect to Wi-Fi" hint. The function name is
 * historical: the original implementation checked Wi-Fi alone, later widened to Ethernet, and now also recognizes VPN
 * (ZeroTier/Tailscale) as a valid reachability path for a TCP node. The name is retained to avoid churning the
 * expect/actual contract and every consumer. Always `false` where the concept doesn't apply.
 */
@Composable expect fun isWifiUnavailable(): Boolean

/** Returns a function that opens this app's system settings page (where the user can change any permission). */
@Composable expect fun rememberOpenAppSettings(): () -> Unit

/** Opens the system settings of notification channel [channelId]. Null where the system has no such page. */
@Composable expect fun rememberOpenNotificationChannel(channelId: String): (() -> Unit)?

/**
 * Returns the reactive [PermissionUiState] for the location permissions, recomputed on `ON_RESUME`. On platforms
 * without runtime permissions the status is always [PermissionStatus.GRANTED].
 */
@Composable expect fun rememberLocationPermissionState(): PermissionUiState

/**
 * Like [rememberLocationPermissionState], but granted only with precise location. Use it where an approximate fix would
 * be wrong rather than merely less useful, such as sharing the phone's position to the mesh.
 */
@Composable expect fun rememberPreciseLocationPermissionState(): PermissionUiState

/**
 * Returns the reactive [PermissionUiState] for the Bluetooth scan/connect permissions. On pre-Android-12 devices BLE
 * scanning is gated by the location permission, so the returned state delegates to [rememberLocationPermissionState].
 */
@Composable expect fun rememberBluetoothPermissionState(): PermissionUiState

/**
 * Returns the reactive [PermissionUiState] for the POST_NOTIFICATIONS permission. Always [PermissionStatus.GRANTED] on
 * API levels / platforms that don't gate notifications behind a runtime permission.
 */
@Composable expect fun rememberNotificationPermissionState(): PermissionUiState

/**
 * Returns the reactive [PermissionUiState] for the ACCESS_LOCAL_NETWORK permission. Always [PermissionStatus.GRANTED]
 * on API levels / platforms that don't gate local-network access behind a runtime permission.
 */
@Composable expect fun rememberLocalNetworkPermissionState(): PermissionUiState

/**
 * Returns the reactive [PermissionUiState] for the CAMERA permission. Always [PermissionStatus.GRANTED] on platforms
 * that don't require a runtime camera permission.
 */
@Composable expect fun rememberCameraPermissionState(): PermissionUiState
