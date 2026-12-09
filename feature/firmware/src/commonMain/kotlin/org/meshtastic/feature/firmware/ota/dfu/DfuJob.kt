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
package org.meshtastic.feature.firmware.ota.dfu

/** The two packages a BLE bootloader upgrade installs, in order: the bootloader, then the application again. */
internal class BootloaderUpgradeImages(val bootloader: DfuZipPackage, val application: DfuZipPackage)

/**
 * The bootloader a [DfuJob.BootloaderUpgrade] installs, and what the running bootloader must report before it is
 * written.
 *
 * @property bleModel The board's own `BLEDIS_MODEL`.
 * @property acceptedModels Every `BLEDIS_MODEL` the package may replace: [bleModel] and the stock bootloaders that
 *   board ships with.
 * @property softDevice The SoftDevice the package carries, as the bootloader's DIS reports it (e.g. `6.1.1`).
 * @property version The package's release tag.
 * @property plainVersion [version] as an ordered version, or null when the tag is not a plain `x.y.z`.
 */
internal class BootloaderTarget(
    val bleModel: String,
    val acceptedModels: Set<String>,
    val softDevice: String,
    val version: String,
    val plainVersion: KotlinVersion?,
)

/** What one nRF52 DFU run installs. */
internal sealed interface DfuJob {
    /** The application, over whichever DFU protocol the bootloader speaks. */
    class Application(val pkg: DfuZipPackage) : DfuJob

    /** A new bootloader over Legacy DFU, then the application again, which staging the bootloader erased. */
    class BootloaderUpgrade(val images: BootloaderUpgradeImages, val target: BootloaderTarget) : DfuJob
}
