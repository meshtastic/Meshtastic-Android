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
package org.meshtastic.feature.node.metrics

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.telemetry_history_cut
import org.meshtastic.feature.node.model.TimeFrame

@Suppress("LambdaParameterEventTrailing")
@Composable
fun TimeFrameSelector(
    selectedTimeFrame: TimeFrame,
    availableTimeFrames: List<TimeFrame>,
    onTimeFrameSelected: (TimeFrame) -> Unit,
    modifier: Modifier = Modifier,
    isTelemetryCut: Boolean = false,
) {
    if (availableTimeFrames.size <= 1) return
    // A frame longer than the history isn't offered, and it shows everything there is.
    val shownTimeFrame = selectedTimeFrame.takeIf { it in availableTimeFrames } ?: TimeFrame.ALL_TIME

    Column(modifier = modifier) {
        // material3's ButtonGroup measures its overflow indicator with constraints.copy(maxWidth = remaining)
        // without lowering minWidth, so under fillMaxWidth it throws once any chip overflows (#7141).
        // Unfixed upstream: re-check that branch of ButtonGroup.kt before adopting it again.
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            availableTimeFrames.forEachIndexed { index, timeFrame ->
                val text = stringResource(timeFrame.strRes)
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index, availableTimeFrames.size),
                    onClick = { onTimeFrameSelected(timeFrame) },
                    selected = timeFrame == shownTimeFrame,
                    label = { Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
        if (isTelemetryCut && shownTimeFrame == TimeFrame.ALL_TIME) {
            Text(
                text = stringResource(Res.string.telemetry_history_cut, MeshLogRepository.MAX_TELEMETRY_HISTORY),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
