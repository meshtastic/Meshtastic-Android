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
package org.meshtastic.feature.discovery.export

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.discovery_export_failed
import org.meshtastic.core.ui.util.rememberFileExporter
import org.meshtastic.core.ui.util.rememberShowToastResource

/** Saves [ExportResult.Success] content to a file the user picks, and says so when the write fails. */
@Composable
fun rememberExportSaver(): ExportSaverLauncher {
    var pending by remember { mutableStateOf<ExportResult.Success?>(null) }
    val showToast = rememberShowToastResource()
    val export =
        rememberFileExporter(
            content = { pending?.content },
            onResult = { exported -> if (!exported) showToast(Res.string.discovery_export_failed) },
        )
    return remember(export) {
        ExportSaverLauncher { result ->
            pending = result
            export(result.fileName, result.mimeType)
        }
    }
}

/** Platform-agnostic handle for triggering a file-save from export data. */
fun interface ExportSaverLauncher {
    fun save(result: ExportResult.Success)
}
