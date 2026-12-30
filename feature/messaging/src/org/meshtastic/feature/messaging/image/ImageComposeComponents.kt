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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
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
import org.meshtastic.core.resources.image_compose_too_big_photo
import org.meshtastic.core.resources.image_compose_too_much
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.core.ui.theme.primaryText
import org.meshtastic.kim4.Im4Align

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

private val CHOICE_PADDING = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

/**
 * Connected buttons for [choices], of which one is selected and check-marked. They wrap where large text leaves no room
 * for one row, which ButtonGroup would crash on (see TimeFrameSelector).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun <T> ConnectedChoice(
    choices: Map<T, StringResource>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        choices.entries.forEachIndexed { index, (value, name) ->
            FilledTonalToggleButton(
                checked = value == selected,
                onCheckedChange = { onSelect(value) },
                modifier = Modifier.semantics { role = Role.RadioButton },
                shapes =
                when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    choices.size - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = CHOICE_PADDING,
            ) {
                if (value == selected) {
                    Icon(MeshtasticIcons.Check, contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                }
                Text(stringResource(name))
            }
        }
    }
}

/** From this share of the budget a drawing is told that it is nearly full. */
private const val ALMOST_FULL = 0.9f

/**
 * How full the image is. A drawing shows a bar; a photo always fills what there is, so it only says when it is still
 * improving. The count is only spoken, and the line under the bar keeps its height while it has nothing to say.
 */
@Composable
internal fun ByteMeter(encode: EncodeState, maxBytes: Int, photo: Boolean, modifier: Modifier = Modifier) {
    val bytes = encode.preview?.byteCount
    val count = bytes?.let { stringResource(Res.string.image_compose_bytes, it, maxBytes) }
    val share = (bytes ?: 0).toFloat() / maxBytes
    // An edit of what was too big still is, until its own encode says otherwise.
    val overflowing = encode is EncodeState.TooBig || (!photo && share > 1f)
    Column(modifier.fillMaxWidth().semantics { if (count != null) contentDescription = count }) {
        if (!photo && encode != EncodeState.Empty) {
            val shown by animateFloatAsState(if (overflowing) 1f else share.coerceAtMost(1f))
            LinearProgressIndicator(
                progress = { shown },
                modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                color = if (overflowing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        val improving = photo && (encode is EncodeState.Working || (encode as? EncodeState.Fits)?.refined == false)
        val message =
            when {
                overflowing -> tooBigMessage(photo, bytes != null)
                improving -> Res.string.image_compose_improving
                !photo && share >= ALMOST_FULL -> Res.string.image_compose_almost_full
                else -> null
            }
        MeterMessage(message?.let { stringResource(it) }.orEmpty(), overflowing, busy = improving)
    }
}

private fun tooBigMessage(photo: Boolean, measured: Boolean): StringResource = when {
    !measured -> Res.string.image_compose_too_much
    photo -> Res.string.image_compose_too_big_photo
    else -> Res.string.image_compose_too_big
}

/** Always there, so that a screen reader hears the [text] change, unless it is only [busy]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MeterMessage(text: String, error: Boolean, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (error) Icon(MeshtasticIcons.Warning, contentDescription = null, tint = colors.error)
        if (busy) LoadingIndicator(Modifier.size(16.dp))
        Text(
            text = text,
            modifier = Modifier.semantics { if (!busy) liveRegion = LiveRegionMode.Polite },
            style = if (error) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
            color = if (error) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** Asks what to do with unsent work: keep it for later where drafts are kept, lose it, or stay. */
@Composable
internal fun CloseImageDialog(canSave: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    val discard: @Composable (Modifier) -> Unit = { modifier ->
        TextButton(
            onClick = {
                onDiscard()
                onDismiss()
            },
            modifier = modifier,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) {
            Text(stringResource(Res.string.image_compose_discard))
        }
    }
    MeshtasticAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.image_compose_close_title)) },
        text = { Text(stringResource(Res.string.image_compose_discard_body)) },
        confirmButton = {
            if (canSave) {
                // Three choices do not fit side by side.
                Column(Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            onSave()
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(Res.string.image_compose_save_draft))
                    }
                    discard(Modifier.fillMaxWidth())
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primaryText),
                    ) {
                        Text(stringResource(Res.string.image_compose_keep_editing))
                    }
                }
            } else {
                Button(onClick = onDismiss) { Text(stringResource(Res.string.image_compose_keep_editing)) }
            }
        },
        dismissButton = if (canSave) null else ({ discard(Modifier) }),
    )
}
