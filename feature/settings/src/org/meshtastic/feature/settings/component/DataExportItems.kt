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
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.format
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.export_data_csv
import org.meshtastic.core.resources.export_node_db
import org.meshtastic.core.resources.save_rangetest
import org.meshtastic.core.ui.component.ListItem
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Output
import org.meshtastic.core.ui.util.rememberSaveFileLauncher
import kotlin.time.Instant.Companion.fromEpochMilliseconds

private val EXPORT_TIMESTAMP_FORMAT = LocalDateTime.Format {
    year()
    monthNumber()
    day()
    char('_')
    hour()
    minute()
    second()
}

/** The local time stamped into export file names. */
internal fun exportTimestamp(): String = fromEpochMilliseconds(nowMillis)
    .toLocalDateTime(TimeZoneContext.System.currentTimeZone())
    .format(EXPORT_TIMESTAMP_FORMAT)

/** Range Test CSV, all-packet CSV and node database exports, through the platform's save dialog. */
@Composable
internal fun ColumnScope.DataExportItems(
    nodeShortName: String,
    onExportRangeTest: (CommonUri) -> Unit,
    onExportData: (CommonUri) -> Unit,
    onExportNodeDb: (CommonUri) -> Unit,
) {
    val exportRangeTestLauncher = rememberSaveFileLauncher { uri -> onExportRangeTest(uri) }
    ListItem(
        text = stringResource(Res.string.save_rangetest),
        leadingIcon = MeshtasticIcons.Output,
        trailingIcon = null,
    ) {
        exportRangeTestLauncher("Meshtastic_rangetest_${nodeShortName}_${exportTimestamp()}.csv", "application/csv")
    }
    val exportDataLauncher = rememberSaveFileLauncher { uri -> onExportData(uri) }
    ListItem(
        text = stringResource(Res.string.export_data_csv),
        leadingIcon = MeshtasticIcons.Output,
        trailingIcon = null,
    ) {
        exportDataLauncher("Meshtastic_datalog_${nodeShortName}_${exportTimestamp()}.csv", "application/csv")
    }
    val exportNodeDbLauncher = rememberSaveFileLauncher { uri -> onExportNodeDb(uri) }
    ListItem(
        text = stringResource(Res.string.export_node_db),
        leadingIcon = MeshtasticIcons.Output,
        trailingIcon = null,
    ) {
        exportNodeDbLauncher("Meshtastic_nodedb_${nodeShortName}_${exportTimestamp()}.json", "application/json")
    }
}
