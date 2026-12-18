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
package org.meshtastic.core.common.util

import java.io.File

/**
 * Resolves the desktop data directory for persistent storage (DataStore files, Room database, map layers, terrain).
 * Defaults to `~/.meshtastic/`. Override via `MESHTASTIC_DATA_DIR` environment variable.
 */
fun desktopDataDir(): String = resolvedDataDir

/**
 * The default `~/.meshtastic/` is restricted to the current user the first time it is resolved, including when it
 * already exists. An explicit `MESHTASTIC_DATA_DIR` is left as the user set it; the app restricts its own
 * subdirectories and files inside it.
 */
private val resolvedDataDir: String by lazy {
    prepareDataDir(System.getenv("MESHTASTIC_DATA_DIR"), System.getProperty("user.home"))
}

fun prepareDataDir(override: String?, home: String): String {
    // Okio-backed DataStores reject a relative path.
    if (!override.isNullOrBlank()) return File(override).absolutePath
    return "$home/.meshtastic".also { createOwnerOnlyDirectories(File(it)) }
}
