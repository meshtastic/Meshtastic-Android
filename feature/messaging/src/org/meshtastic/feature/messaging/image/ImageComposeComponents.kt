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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_align_center
import org.meshtastic.core.resources.image_compose_align_left
import org.meshtastic.core.resources.image_compose_align_right
import org.meshtastic.core.resources.image_compose_almost_full
import org.meshtastic.core.resources.image_compose_bytes
import org.meshtastic.core.resources.image_compose_close_title
import org.meshtastic.core.resources.image_compose_discard
import org.meshtastic.core.resources.image_compose_discard_body
import org.meshtastic.core.resources.image_compose_improving
import org.meshtastic.core.resources.image_compose_keep_editing
import org.meshtastic.core.resources.image_compose_save_draft
import org.meshtastic.core.resources.image_compose_size_large
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_size_small
import org.meshtastic.core.resources.image_compose_too_big
import org.meshtastic.core.resources.image_compose_too_much
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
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

/** From this share of the budget a drawing is told that it is nearly full. */
private const val ALMOST_FULL = 0.9f

/**
 * How full the image is. A drawing shows the bar alone; a photo always fills what there is, so it only says when it is
 * still improving. The count is spoken either way, and the meter keeps its height while there is nothing to show.
 */
@Composable
internal fun ByteMeter(encode: EncodeState, maxBytes: Int, photo: Boolean, modifier: Modifier = Modifier) {
    val count =
        (encode as? EncodeState.Fits)?.let {
            stringResource(Res.string.image_compose_bytes, it.encoding.byteCount, maxBytes)
        }
    Column(
        modifier.fillMaxWidth().heightIn(min = METER_HEIGHT).semantics(mergeDescendants = true) {
            liveRegion = LiveRegionMode.Polite
            if (count != null) contentDescription = count
        },
    ) {
        when (encode) {
            EncodeState.Empty -> Unit

            is EncodeState.Working -> if (photo) Improving() else LinearProgressIndicator(Modifier.fillMaxWidth())

            is EncodeState.Fits ->
                if (!photo) {
                    Fitting(encode.encoding, maxBytes)
                } else if (!encode.refined) {
                    Improving()
                }

            is EncodeState.TooBig -> Overflowing(encode.closest, maxBytes)
        }
    }
}

@Composable
private fun Improving() {
    Text(
        text = stringResource(Res.string.image_compose_improving),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Fitting(encoding: Im4Encoding, maxBytes: Int) {
    val share = encoding.byteCount.toFloat() / maxBytes
    Column {
        LinearProgressIndicator(progress = { share }, Modifier.fillMaxWidth())
        if (share >= ALMOST_FULL) {
            Text(stringResource(Res.string.image_compose_almost_full), style = MaterialTheme.typography.bodySmall)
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

/** Asks what to do with unsent work: keep it for later where drafts are kept, lose it, or stay. */
@Composable
internal fun CloseImageDialog(canSave: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    val keepEditing: @Composable () -> Unit = { Text(stringResource(Res.string.image_compose_keep_editing)) }
    MeshtasticAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.image_compose_close_title)) },
        text = { Text(stringResource(Res.string.image_compose_discard_body)) },
        confirmButton = {
            if (canSave) {
                Button(
                    onClick = {
                        onSave()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(Res.string.image_compose_save_draft))
                }
            } else {
                Button(onClick = onDismiss) { keepEditing() }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onDiscard()
                    onDismiss()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.image_compose_discard))
            }
            if (canSave) TextButton(onClick = onDismiss) { keepEditing() }
        },
    )
}
