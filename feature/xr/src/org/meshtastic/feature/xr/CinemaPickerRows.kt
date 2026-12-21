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

import org.jetbrains.compose.resources.StringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_cinema_room_castle_gray
import org.meshtastic.core.resources.xr_cinema_room_castle_pink
import org.meshtastic.core.resources.xr_cinema_room_city_rooftop
import org.meshtastic.core.resources.xr_cinema_room_fire_lookout
import org.meshtastic.core.resources.xr_cinema_room_ham_shack
import org.meshtastic.core.resources.xr_cinema_room_lighthouse
import org.meshtastic.core.resources.xr_cinema_room_sar_tent
import org.meshtastic.core.resources.xr_cinema_room_sky_deck
import org.meshtastic.core.resources.xr_cinema_room_space_station
import org.meshtastic.feature.cinema.catalog.CinemaDownload
import org.meshtastic.feature.cinema.catalog.CinemaRoomPlan
import org.meshtastic.feature.cinema.catalog.CinemaRoomState

/**
 * A room the picker lists: its copy on disk, if there is one, and the catalog's word on it, if the manifest names it.
 */
internal data class CinemaPickerRow(val id: String, val installed: CinemaRoom?, val listed: CinemaRoomState?) {
    private val running: Boolean
        get() = listed?.download is CinemaDownload.Running

    /** Whether a tap shows the room; not while its files are being replaced. */
    val canOpen: Boolean
        get() = installed != null && !running

    /** What there is to download, or null when nothing is. */
    val offer: CinemaOffer?
        get() =
            when (val plan = listed?.plan) {
                is CinemaRoomPlan.NeedsDownload -> CinemaOffer(plan.bytes, plan.fits)
                is CinemaRoomPlan.Update -> CinemaOffer(plan.bytes, plan.fits, plan.inUse, isUpdate = installed != null)
                else -> null
            }

    /** Whether the room can be deleted while [shownId] is the one on show. */
    fun canDelete(shownId: String?): Boolean = canOpen && id != shownId
}

/** A download of [bytes] that can start when it [fits] and the room is not [inUse]. */
internal data class CinemaOffer(
    val bytes: Long,
    val fits: Boolean,
    val inUse: Boolean = false,
    val isUpdate: Boolean = false,
) {
    val canStart: Boolean
        get() = fits && !inUse
}

/** Every room on disk or in the manifest, by id, so a finished download stays where it was. */
internal fun cinemaPickerRows(installed: List<CinemaRoom>, listed: List<CinemaRoomState>): List<CinemaPickerRow> {
    val onDisk = installed.associateBy { it.name }
    val inManifest = listed.associateBy { it.plan.room.id }
    return (onDisk.keys + inManifest.keys).sorted().map { CinemaPickerRow(it, onDisk[it], inManifest[it]) }
}

/** The name of a published room by its manifest key; null for any other, which goes by its file name. */
internal fun cinemaRoomTitle(key: String): StringResource? = when (key) {
    "sar_tent" -> Res.string.xr_cinema_room_sar_tent
    "ham_shack" -> Res.string.xr_cinema_room_ham_shack
    "fire_lookout" -> Res.string.xr_cinema_room_fire_lookout
    "castle_tower-gray" -> Res.string.xr_cinema_room_castle_gray
    "castle_tower-pink" -> Res.string.xr_cinema_room_castle_pink
    "lighthouse" -> Res.string.xr_cinema_room_lighthouse
    "city_rooftop" -> Res.string.xr_cinema_room_city_rooftop
    "space_cupola" -> Res.string.xr_cinema_room_space_station
    "sky_deck" -> Res.string.xr_cinema_room_sky_deck
    else -> null
}
