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
package org.meshtastic.feature.firmware

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import org.meshtastic.sdk.firmwareupdate.FirmwareImage
import org.meshtastic.sdk.firmwareupdate.FirmwareUpdater
import org.meshtastic.sdk.firmwareupdate.MeshLink
import org.meshtastic.sdk.firmwareupdate.UpdateEvent

/** Runs one update and reports its events. The SDK's [FirmwareUpdater] is final, so tests fake this instead. */
fun interface FirmwareUpdateRunner {
    fun update(image: FirmwareImage, address: String, mesh: MeshLink): Flow<UpdateEvent>
}

/** [FirmwareUpdateRunner] over the SDK's [FirmwareUpdater]. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SdkFirmwareUpdateRunner(private val updater: FirmwareUpdater) : FirmwareUpdateRunner {
    override fun update(image: FirmwareImage, address: String, mesh: MeshLink): Flow<UpdateEvent> =
        updater.update(image, address, mesh)
}
