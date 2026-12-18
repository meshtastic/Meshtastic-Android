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
package org.meshtastic.feature.settings.component

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.app_settings
import org.meshtastic.core.ui.theme.AppTheme

/** Section for settings related to data persistence and exports. */
@Composable
internal fun ColumnScope.PersistenceSettingsContent(
    cacheLimit: Int,
    onCheckCacheLimitEvictionCount: suspend (Int) -> Int,
    onSetCacheLimit: (Int) -> Unit,
    nodeShortName: String,
    onExportRangeTest: (CommonUri) -> Unit,
    onExportData: (CommonUri) -> Unit,
    onExportNodeDb: (CommonUri) -> Unit,
) {
    CacheLimitPreference(
        cacheLimit = cacheLimit,
        onCheckEvictionCount = onCheckCacheLimitEvictionCount,
        onSetCacheLimit = onSetCacheLimit,
    )
    DataExportItems(
        nodeShortName = nodeShortName,
        onExportRangeTest = onExportRangeTest,
        onExportData = onExportData,
        onExportNodeDb = onExportNodeDb,
    )
}

@Preview(showBackground = true)
@Composable
fun PersistenceSectionPreview() {
    AppTheme {
        ExpressiveSection(title = stringResource(Res.string.app_settings)) {
            PersistenceSettingsContent(
                cacheLimit = 100,
                onCheckCacheLimitEvictionCount = { 0 },
                onSetCacheLimit = {},
                nodeShortName = "TEST",
                onExportRangeTest = {},
                onExportData = {},
                onExportNodeDb = {},
            )
        }
    }
}
