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
package org.meshtastic.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import org.meshtastic.core.database.entity.DeviceHardwareEntity

@Dao
interface DeviceHardwareDao {
    @Upsert suspend fun insert(deviceHardware: DeviceHardwareEntity)

    @Upsert suspend fun insertAll(deviceHardware: List<DeviceHardwareEntity>)

    /** Replaces the full hardware catalog atomically after a successful non-empty remote response. */
    @Transaction
    suspend fun replaceAll(deviceHardware: List<DeviceHardwareEntity>) {
        require(deviceHardware.isNotEmpty()) { "Device hardware catalog must not be empty" }
        deleteAll()
        insertAll(deviceHardware)
    }

    @Query("SELECT * FROM device_hardware WHERE hwModel = :hwModel")
    suspend fun getByHwModel(hwModel: Int): List<DeviceHardwareEntity>

    @Query("SELECT * FROM device_hardware WHERE platformio_target = :target")
    suspend fun getByTarget(target: String): DeviceHardwareEntity?

    @Query("SELECT * FROM device_hardware WHERE hwModel = :hwModel AND platformio_target = :target")
    suspend fun getByModelAndTarget(hwModel: Int, target: String): DeviceHardwareEntity?

    @Query("SELECT platformio_target FROM device_hardware")
    suspend fun getAllTargets(): List<String>

    @Query("SELECT COUNT(*) FROM device_hardware")
    suspend fun count(): Int

    /** True for a cache written before rows carried `soft_device`: nRF52840 rows exist and none has one. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM device_hardware WHERE architecture = 'nrf52840') " +
            "AND NOT EXISTS(SELECT 1 FROM device_hardware WHERE soft_device IS NOT NULL)",
    )
    suspend fun lacksSoftDevices(): Boolean

    @Query("DELETE FROM device_hardware")
    suspend fun deleteAll()
}
