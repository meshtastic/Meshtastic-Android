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

import android.content.Context
import android.content.pm.PackageManager
import org.meshtastic.feature.xr.PhotorealFeed
import org.meshtastic.feature.xr.table.Photoreal

/** Hands the table the manifest's Maps API key for Photorealistic 3D Tiles, or nothing when it is the placeholder. */
object PhotorealKeyHost {
    private const val MAPS_KEY = "com.google.android.geo.API_KEY"

    /** Reads the key once from the application's manifest meta-data. */
    fun start(context: Context) {
        val raw =
            try {
                context.packageManager
                    .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                    .metaData
                    ?.getString(MAPS_KEY)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        PhotorealFeed.key.value = Photoreal.usableKey(raw)
    }
}
