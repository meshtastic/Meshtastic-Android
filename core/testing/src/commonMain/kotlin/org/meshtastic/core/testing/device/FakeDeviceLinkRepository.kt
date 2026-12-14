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
package org.meshtastic.core.testing.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.repository.DeviceLinkRepository

/** Serves [linksByTarget] by platformio target and records the targets asked about in [requestedTargets]. */
class FakeDeviceLinkRepository : DeviceLinkRepository {
    val linksByTarget = mutableMapOf<String, List<DeviceLink>>()
    val requestedTargets = mutableListOf<String>()
    val allLinks = MutableStateFlow<List<DeviceLink>>(emptyList())
    var ensureImportedCount = 0
    var reconcileCount = 0
    var reconcileFailure: Throwable? = null

    override suspend fun ensureImported() {
        ensureImportedCount++
    }

    override suspend fun reconcile() {
        reconcileCount++
        reconcileFailure?.let { throw it }
    }

    override suspend fun getLinksForTarget(platformioTarget: String, regionCode: String): List<DeviceLink> {
        requestedTargets += platformioTarget
        return linksByTarget[platformioTarget].orEmpty()
    }

    override fun observeAllLinks(): Flow<List<DeviceLink>> = allLinks
}
