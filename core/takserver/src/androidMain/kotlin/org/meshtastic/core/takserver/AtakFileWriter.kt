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
package org.meshtastic.core.takserver

import android.os.Build
import android.os.Environment
import org.meshtastic.core.common.ContextServices

internal actual object AtakFileWriter {

    actual fun writeToImportDir(fileName: String, zipBytes: ByteArray): Boolean = AtakImportWriter(
        sdkInt = Build.VERSION.SDK_INT,
        sharedDownloads = lazy { sharedDownloads() },
        appDownloadsDir = { ContextServices.app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) },
    )
        .writeToImportDir(fileName, zipBytes)

    private fun sharedDownloads(): SharedDownloads {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        return MediaStoreDownloads(ContextServices.app.contentResolver)
    }
}
