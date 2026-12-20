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
import org.meshtastic.core.database.entity.FirmwareReleaseEntity
import org.meshtastic.core.database.entity.asDeviceVersion
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.model.FirmwareReleaseType
import org.meshtastic.core.model.NetworkFirmwareRelease

@SingleIn(AppScope::class)
@Inject
class FirmwareReleaseLocalDataSource(private val dbManager: DatabaseProvider) {
    suspend fun deleteAllFirmwareReleases() {
        dbManager.withDb { it.firmwareReleaseDao().deleteAll() }
    }

    /** Transactionally replaces all rows of each given type with its API list; other types are untouched. */
    suspend fun replaceFirmwareReleases(releasesByType: Map<FirmwareReleaseType, List<NetworkFirmwareRelease>>) {
        dbManager.withDb {
            it.firmwareReleaseDao()
                .replaceByTypes(
                    types = releasesByType.keys.toList(),
                    releases = releasesByType.flatMap { (type, releases) -> releases.map { r -> r.asEntity(type) } },
                )
        }
    }

    /** Latest row per type read from one database snapshot, so a device switch can't split the answer. */
    suspend fun getLatestReleases(types: List<FirmwareReleaseType>): Map<FirmwareReleaseType, FirmwareReleaseEntity?> =
        dbManager.withReadDb {
            types.associateWith { type ->
                it.firmwareReleaseDao().getReleasesByType(type).maxByOrNull { entity -> entity.asDeviceVersion() }
            }
        }

    suspend fun getLatestRelease(releaseType: FirmwareReleaseType): FirmwareReleaseEntity? = dbManager.withReadDb {
        it.firmwareReleaseDao().getReleasesByType(releaseType).maxByOrNull { entity -> entity.asDeviceVersion() }
    }
}
