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
package org.meshtastic.feature.xr.di

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import org.meshtastic.core.cinema.catalog.CinemaCatalog
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.SpatialAnchorPrefs
import org.meshtastic.core.repository.SpatialCoveragePrefs
import org.meshtastic.feature.xr.CinemaBoardsSource
import org.meshtastic.feature.xr.CinemaModelStand
import org.meshtastic.feature.xr.CinemaOrbitChoice
import org.meshtastic.feature.xr.PalmStatusSource
import org.meshtastic.feature.xr.PassthroughStep
import org.meshtastic.feature.xr.PhotorealFeed
import org.meshtastic.feature.xr.RooftopFeed
import org.meshtastic.feature.xr.RooftopRooms
import org.meshtastic.feature.xr.TableDownloadFeed
import org.meshtastic.feature.xr.TableTrafficSource
import org.meshtastic.feature.xr.TableWeatherFeed
import org.meshtastic.feature.xr.XrSpace

/** Graph entry points for the XR table's composables. */
@ContributesTo(AppScope::class)
interface FeatureXrAccessors {
    val spatialAnchorPrefs: SpatialAnchorPrefs
    val spatialCoveragePrefs: SpatialCoveragePrefs
    val dispatchers: CoroutineDispatchers
    val applicationScope: ApplicationCoroutineScope
    val tableTrafficSource: TableTrafficSource
    val tableDownloadFeed: TableDownloadFeed
    val tableWeatherFeed: TableWeatherFeed
    val cinemaBoardsSource: CinemaBoardsSource
    val cinemaCatalog: CinemaCatalog
    val palmStatusSource: PalmStatusSource
    val photorealFeed: PhotorealFeed
    val rooftopFeed: RooftopFeed
    val rooftopRooms: RooftopRooms
    val xrSpace: XrSpace
    val passthroughStep: PassthroughStep
    val cinemaModelStand: CinemaModelStand
    val cinemaOrbitChoice: CinemaOrbitChoice
    val serviceRepository: ServiceRepository
    val nodeRepository: NodeRepository
}

/** The app's injected dispatchers, for the XR composables' background work. */
@Composable
internal fun rememberXrDispatchers(): CoroutineDispatchers = remember {
    graphAccessor<FeatureXrAccessors>().dispatchers
}

/** The XR graph entry points, resolved once per composition. */
@Composable internal fun rememberXrAccessors(): FeatureXrAccessors = remember { graphAccessor<FeatureXrAccessors>() }
