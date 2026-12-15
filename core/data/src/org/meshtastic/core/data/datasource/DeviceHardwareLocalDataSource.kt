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
package org.meshtastic.core.data.datasource

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.entity.DeviceHardwareEntity
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.model.NetworkDeviceHardware

@SingleIn(AppScope::class)
@Inject
class DeviceHardwareLocalDataSource(private val dbManager: DatabaseProvider) {
    /** Identity of the database the reads below hit; it changes when the active device database switches. */
    fun currentDatabase(): Any = dbManager.currentDb.value

    suspend fun insertAllDeviceHardware(deviceHardware: List<NetworkDeviceHardware>) {
        dbManager.withDb { it.deviceHardwareDao().insertAll(deviceHardware.map { hw -> hw.asEntity() }) }
    }

    suspend fun replaceAllDeviceHardware(deviceHardware: List<NetworkDeviceHardware>) {
        dbManager.withDb { it.deviceHardwareDao().replaceAll(deviceHardware.map { hw -> hw.asEntity() }) }
    }

    suspend fun getByHwModel(hwModel: Int): List<DeviceHardwareEntity> = dbManager.withReadDb {
        it.deviceHardwareDao().getByHwModel(hwModel)
    }

    suspend fun getByTarget(target: String): DeviceHardwareEntity? = dbManager.withReadDb {
        it.deviceHardwareDao().getByTarget(target)
    }

    suspend fun getByModelAndTarget(hwModel: Int, target: String): DeviceHardwareEntity? = dbManager.withReadDb {
        it.deviceHardwareDao().getByModelAndTarget(hwModel, target)
    }

    suspend fun hasAnyEntries(): Boolean = dbManager.withReadDb { it.deviceHardwareDao().count() > 0 }

    suspend fun lacksSoftDevices(): Boolean = dbManager.withReadDb { it.deviceHardwareDao().lacksSoftDevices() }

    /** All known `platformioTarget` values — used to determine which msh.to links are vendor links. */
    suspend fun getAllTargets(): List<String> = dbManager.withReadDb { it.deviceHardwareDao().getAllTargets() }
}
