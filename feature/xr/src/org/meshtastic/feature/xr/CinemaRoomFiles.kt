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

import android.content.Context
import java.io.File

/** Where each cinema room's files live: `<room>.glb` beside its `_ibl.zip`, `_anchors.json` and `_props.glb`. */
internal object CinemaRoomFiles {
    /** Where the app keeps its cinema rooms. */
    fun dir(context: Context): File = File(context.filesDir, DIR)

    /** The rooms in [dir], each a `<name>.glb` beside its IBL zip, by name. */
    fun rooms(dir: File): List<CinemaRoom> = dir.listFiles { file -> file.extension == GLB }
        .orEmpty()
        .map { it to sidecar(it, IBL_SUFFIX) }
        .filter { (_, lighting) -> lighting.isFile }
        .map { (glb, lighting) -> CinemaRoom(glb.nameWithoutExtension, glb, lighting, lighting.lastModified()) }
        .sortedBy { it.name }

    /** [room]'s `<room>_anchors.json`. */
    fun anchors(room: CinemaRoom): File = sidecar(room.geometry, ANCHORS_SUFFIX)

    /** [room]'s `<room>_props.glb`. */
    fun props(room: CinemaRoom): File = sidecar(room.geometry, PROPS_SUFFIX)

    /** The space station's `space_cupola_earth_<part>.png` texture in [dir]. */
    fun earth(dir: File, part: String): File = File(dir, "$EARTH_PREFIX$part.png")

    /** The lookout sites found for [kind], cached in [cacheDir]. */
    fun lookoutSites(cacheDir: File, kind: String): File = File(cacheDir, "${DIR}_$kind.txt")

    private fun sidecar(geometry: File, suffix: String) =
        File(geometry.parentFile, "${geometry.nameWithoutExtension}$suffix")

    private const val DIR = "cinema"
    private const val GLB = "glb"
    private const val IBL_SUFFIX = "_ibl.zip"
    private const val ANCHORS_SUFFIX = "_anchors.json"
    private const val PROPS_SUFFIX = "_props.glb"
    private const val EARTH_PREFIX = "space_cupola_earth_"
}
