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
package org.meshtastic.feature.map.layers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import org.meshtastic.core.common.util.safeCatchingAll
import org.meshtastic.core.ui.util.readWebFile
import org.meshtastic.core.ui.util.rememberOpenFileLauncher

/**
 * The browser's file chooser. KMZ is not offered: unzipping it needs the browser's async inflate, and KML reads sync.
 */
@Composable
actual fun rememberMapLayerPicker(onPick: (PickedMapFile) -> Unit): MapLayerPickerLauncher {
    val currentOnPick by rememberUpdatedState(onPick)
    val open = rememberOpenFileLauncher { uri ->
        if (uri == null) return@rememberOpenFileLauncher
        val name = uri.lastPathSegment.orEmpty()
        currentOnPick(
            PickedMapFile(
                displayName = name,
                extensionOrMime = name.substringAfterLast('.', "").ifBlank { null },
                read = { maxBytes ->
                    // A rejected read surfaces as a JsException, which is not an Exception.
                    safeCatchingAll { readWebFile(uri) }
                        .getOrNull()
                        ?.let { bytes ->
                            if (bytes.size > maxBytes) bytes.copyOf(maxBytes.toInt()) else bytes
                        }
                },
            ),
        )
    }
    return MapLayerPickerLauncher { open(WEB_LAYER_ACCEPT) }
}

private const val WEB_LAYER_ACCEPT = ".geojson,.json,.kml"
