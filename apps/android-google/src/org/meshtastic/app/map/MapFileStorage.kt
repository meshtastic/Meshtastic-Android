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
package org.meshtastic.app.map

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream

/** The app-private directories and content reads the Google map's view model and tile client need from the platform. */
interface MapFileStorage {
    val filesDir: File
    val cacheDir: File

    fun openInput(uri: Uri): InputStream?
}

class ContextMapFileStorage(private val context: Context) : MapFileStorage {
    override val filesDir: File
        get() = context.filesDir

    override val cacheDir: File
        get() = context.cacheDir

    override fun openInput(uri: Uri): InputStream? = context.contentResolver.openInputStream(uri)
}
