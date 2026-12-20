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
package org.meshtastic.app.xr

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.meshtastic.core.common.util.currentRegionCode
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.data.datasource.BundledAssetReader
import org.meshtastic.core.data.datasource.decode
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.database.entity.asExternalModel
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.model.NetworkDeviceHardware
import org.meshtastic.core.repository.DeviceLinkRepository
import org.meshtastic.core.repository.DeviceModelRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.xr.showcase.ShowcaseSource

/** What the Showcase reads from the app: the bundled hardware list, the flasher's models, msh.to links and Chirpy. */
@SingleIn(AppScope::class)
@Inject
class ShowcaseHost(
    private val assets: BundledAssetReader,
    private val json: Json,
    private val models: DeviceModelRepository,
    deviceLinks: DeviceLinkRepository,
    private val dispatchers: CoroutineDispatchers,
) {
    /** Every msh.to link, as the Showcase filters them by region itself. */
    val links: Flow<List<DeviceLink>> = deviceLinks.observeAllLinks()

    /** The Showcase's source over [nodes] and [links]; a node tapped calls [openNode]. */
    fun source(nodes: List<SpatialNodeSnapshot>, links: List<DeviceLink>, openNode: (Long) -> Unit) = ShowcaseSource(
        nodes = nodes,
        hardware = ::hardware,
        hasModel = models::hasModel,
        model = models::getModel,
        links = links,
        regionCode = currentRegionCode(),
        chirpy = { safeCatching { Res.readBytes(CHIRPY_MODEL) }.getOrNull() },
        openNode = openNode,
    )

    private suspend fun hardware(): List<DeviceHardware> = withContext(dispatchers.io) {
        assets.decode<List<NetworkDeviceHardware>>(HARDWARE_ASSET, json).orEmpty().map {
            it.asEntity().asExternalModel()
        }
    }
}

private const val HARDWARE_ASSET = "device_hardware.json"
private const val CHIRPY_MODEL = "files/models/chirpy.glb"
