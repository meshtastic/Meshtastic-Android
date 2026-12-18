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
package org.meshtastic.core.model

import kotlinx.serialization.Serializable

@Serializable
data class DeviceHardware(
    val activelySupported: Boolean = false,
    val architecture: String = "",
    val displayName: String = "",
    val hasInkHud: Boolean? = null,
    val hasMui: Boolean? = null,
    val hwModel: Int = 0,
    val hwModelSlug: String = "",
    val images: List<String>? = null,
    /**
     * The registry's maker relationship: independent hardware, as opposed to the project's own lifecycle flag
     * [activelySupported]. Absent and `false` mean the same thing; how the two combine is [supportTier].
     */
    val isMaker: Boolean = false,
    val partitionScheme: String? = null,
    val platformioTarget: String = "",
    val requiresDfu: Boolean? = null,
    /**
     * Indicates that the device typically ships with a bootloader that does not support OTA DFU, and that a one-time
     * bootloader upgrade (usually over USB) is recommended before attempting firmware updates from the app.
     */
    val requiresBootloaderUpgradeForOta: Boolean? = null,
    /** Optional URL pointing to documentation for upgrading the bootloader. */
    val bootloaderInfoUrl: String? = null,
    /**
     * The SoftDevice this board's firmware is linked against, or `null` when it could not be resolved. A read-time
     * overlay like [requiresBootloaderUpgradeForOta] — never persisted.
     *
     * `null` means "unknown", never "the common one": destructive flows must refuse rather than assume. See
     * [SoftDeviceVariant].
     */
    val softDeviceVariant: SoftDeviceVariant? = null,
    val supportLevel: Int? = null,
    val tags: List<String>? = null,
) {
    /** Returns true if the device architecture is ESP32-based. */
    val isEsp32Arc: Boolean
        get() = architecture.startsWith("esp32", ignoreCase = true)

    /** Returns true if the device architecture is nRF52-based. */
    val isNrf52Arc: Boolean
        get() = architecture.startsWith("nrf52", ignoreCase = true)

    /** Returns true if the device architecture is RP2040-based. */
    val isRp2040Arc: Boolean
        get() = architecture.startsWith("rp2040", ignoreCase = true)
}

/**
 * The illustration the apps show for this hardware: the cased variant when the registry lists one (index 1), else the
 * bare board. The flasher's 3D model, when there is one, is named after the same file.
 */
val DeviceHardware.heroImageFile: String?
    get() = images?.getOrNull(1) ?: images?.getOrNull(0)

/** Where the flasher serves the device illustrations, `<heroImageFile>` under it. */
const val DEVICE_IMAGE_BASE_URL = "https://flasher.meshtastic.org/img/devices/"

/** The URL of [imageFile] on the flasher. */
fun deviceImageUrl(imageFile: String): String = DEVICE_IMAGE_BASE_URL + imageFile

/** The URL of [heroImageFile], or the flasher's generic `unknown.svg` when the hardware lists no image. */
val DeviceHardware.heroImageUrl: String
    get() = deviceImageUrl(heroImageFile ?: "unknown.svg")
