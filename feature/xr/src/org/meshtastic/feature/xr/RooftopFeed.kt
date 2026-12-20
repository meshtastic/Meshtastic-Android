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
package org.meshtastic.feature.xr

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.feature.map.terrain.cinema.CityFootprint
import org.meshtastic.feature.map.terrain.cinema.RooftopCity
import org.meshtastic.feature.map.terrain.cinema.RooftopSearch
import org.meshtastic.feature.map.terrain.cinema.RooftopSite
import org.meshtastic.feature.map.terrain.spatial.LatLon

/** Where the city rooms read the basemap's buildings: the app's downloaded regions. */
interface RooftopSource {
    /** The tallest rooftops in the downloaded basemap round [center], or round the regions' middle; null with none. */
    suspend fun rooftops(center: LatLon?): RooftopSearch?

    /** The buildings in [RooftopCity.bounds] round [site], for [RooftopCity.select]. */
    suspend fun city(site: RooftopSite): List<CityFootprint>
}

/** Asks the 3D map to open on [center], zoomed in to [zoom], with buildings on: Show Rooftop and Show Tower. */
data class RooftopFocus(val center: LatLon, val zoom: Double = ZOOM) {
    companion object {
        /** Close enough that a tower's outline and its neighbors fill the table. */
        const val ZOOM = 16.0
    }
}

/** The rooftop source the app hands the scenes, and the scenes' pending Show Rooftop request. */
@SingleIn(AppScope::class)
@Inject
class RooftopFeed {
    val source = MutableStateFlow<RooftopSource?>(null)

    /** Set by Show Rooftop / Show Tower; the shell opens the table on it and sets it back to null. */
    val focus = MutableStateFlow<RooftopFocus?>(null)

    /** Show Rooftop for a roof, Show Tower for a sky deck: both open the 3D map on the building. */
    fun show(site: RooftopSite) {
        focus.value = RooftopFocus(site.coordinate)
    }
}
