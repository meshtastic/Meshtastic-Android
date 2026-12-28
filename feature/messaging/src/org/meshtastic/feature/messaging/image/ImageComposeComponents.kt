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

package org.meshtastic.feature.messaging.image

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_align_center
import org.meshtastic.core.resources.image_compose_align_left
import org.meshtastic.core.resources.image_compose_align_right
import org.meshtastic.core.resources.image_compose_bytes
import org.meshtastic.core.resources.image_compose_cancel
import org.meshtastic.core.resources.image_compose_discard
import org.meshtastic.core.resources.image_compose_discard_body
import org.meshtastic.core.resources.image_compose_discard_title
import org.meshtastic.core.resources.image_compose_improving
import org.meshtastic.core.resources.image_compose_photo_detail
import org.meshtastic.core.resources.image_compose_size_large
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_size_small
import org.meshtastic.core.resources.image_compose_too_big
import org.meshtastic.core.resources.image_compose_too_much
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding

internal val TEXT_SIZES =
    mapOf(
        TEXT_SMALL to Res.string.image_compose_size_small,
        TEXT_MEDIUM to Res.string.image_compose_size_medium,
        TEXT_LARGE to Res.string.image_compose_size_large,
    )

internal val ALIGNMENTS =
    mapOf(
        Im4Align.Left to Res.string.image_compose_align_left,
        Im4Align.Center to Res.string.image_compose_align_center,
        Im4Align.Right to Res.string.image_compose_align_right,
    )

private val METER_HEIGHT = 40.dp

/** One chip for each of [choices], of which one is selected and check-marked. */
@Composable
internal fun <T> ChoiceRow(
    choices: Map<T, StringResource>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, name) ->
            val check: @Composable () -> Unit = {
                Icon(MeshtasticIcons.Check, contentDescription = null, Modifier.size(18.dp))
            }
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(stringResource(name)) },
                leadingIcon = check.takeIf { value == selected },
            )
        }
    }
}

/** A connected button group. ButtonGroup throws once it overflows (see TimeFrameSelector), so these are segments. */
@Composable
internal fun <T> SegmentedChoice(
    choices: Map<T, StringResource>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    SingleChoiceSegmentedButtonRow(modifier) {
        choices.entries.forEachIndexed { index, (value, name) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index, choices.size),
            ) {
                Text(stringResource(name), maxLines = 1)
            }
        }
    }
}

/** How many bytes the image takes of what it may. It keeps its height while there is nothing to count. */
@Composable
internal fun ByteMeter(encode: EncodeState, maxBytes: Int, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().heightIn(min = METER_HEIGHT).semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
        },
    ) {
        when (encode) {
            EncodeState.Empty -> Unit
            is EncodeState.Working -> LinearProgressIndicator(Modifier.fillMaxWidth())
            is EncodeState.Fits -> Fitting(encode.encoding, maxBytes, encode.refined)
            is EncodeState.TooBig -> Overflowing(encode.closest, maxBytes)
        }
    }
}

@Composable
private fun Fitting(encoding: Im4Encoding, maxBytes: Int, refined: Boolean) {
    Column {
        LinearProgressIndicator(progress = { encoding.byteCount.toFloat() / maxBytes }, Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(Res.string.image_compose_bytes, encoding.byteCount, maxBytes),
                style = MaterialTheme.typography.bodySmall,
            )
            if (!refined) {
                Text(
                    text = stringResource(Res.string.image_compose_improving),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (encoding.photoColors > 0) {
                Text(
                    text =
                    stringResource(
                        Res.string.image_compose_photo_detail,
                        encoding.document.width,
                        encoding.document.height,
                        encoding.photoColors,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Overflowing(closest: Im4Encoding?, maxBytes: Int) {
    Column {
        val error = MaterialTheme.colorScheme.error
        if (closest != null) {
            LinearProgressIndicator(progress = { 1f }, Modifier.fillMaxWidth(), color = error)
            Text(
                text = stringResource(Res.string.image_compose_bytes, closest.byteCount, maxBytes),
                style = MaterialTheme.typography.bodySmall,
                color = error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(imageVector = MeshtasticIcons.Warning, contentDescription = null, tint = error)
            Text(
                text =
                stringResource(
                    if (closest != null) Res.string.image_compose_too_big else Res.string.image_compose_too_much,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = error,
            )
        }
    }
}

@Composable
internal fun DiscardImageDialog(onDiscard: () -> Unit, onDismiss: () -> Unit) {
    MeshtasticDialog(
        titleRes = Res.string.image_compose_discard_title,
        messageRes = Res.string.image_compose_discard_body,
        confirmTextRes = Res.string.image_compose_discard,
        dismissTextRes = Res.string.image_compose_cancel,
        onConfirm = {
            onDismiss()
            onDiscard()
        },
        onDismiss = onDismiss,
    )
}
