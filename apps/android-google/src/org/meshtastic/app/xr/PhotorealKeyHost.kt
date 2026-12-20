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
import android.os.Build
import co.touchlab.kermit.Logger
import org.meshtastic.feature.xr.PhotorealFeed
import org.meshtastic.feature.xr.table.Photoreal
import java.security.MessageDigest

/** Hands the table the manifest's Maps API key for Photorealistic 3D Tiles, or nothing when it is the placeholder. */
object PhotorealKeyHost {
    private const val MAPS_KEY = "com.google.android.geo.API_KEY"

    /** Reads the key once from the application's manifest meta-data into [feed]. */
    fun start(context: Context, feed: PhotorealFeed) {
        val raw =
            try {
                context.packageManager
                    .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                    .metaData
                    ?.getString(MAPS_KEY)
            } catch (e: PackageManager.NameNotFoundException) {
                Logger.w(e) { "Could not read the Maps key from the manifest" }
                null
            }
        feed.appHeaders.value = appHeaders(context)
        feed.key.value = Photoreal.usableKey(raw)
    }

    /** The package and signing-certificate SHA-1 an Android-restricted key checks on a REST call. */
    private fun appHeaders(context: Context): Map<String, String> {
        val signers =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try {
                    context.packageManager
                        .getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                        .signingInfo
                        ?.apkContentsSigners
                } catch (e: PackageManager.NameNotFoundException) {
                    Logger.w(e) { "Could not read the signing certificate" }
                    null
                }
            } else {
                null
            }
        val sha1 =
            signers?.firstOrNull()?.toByteArray()?.let { cert ->
                MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
            }
        return sha1?.let { mapOf("X-Android-Package" to context.packageName, "X-Android-Cert" to it) }.orEmpty()
    }
}
