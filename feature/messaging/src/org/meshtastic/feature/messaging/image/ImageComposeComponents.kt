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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import org.meshtastic.core.resources.image_compose_cleared
import org.meshtastic.core.resources.image_compose_close_title
import org.meshtastic.core.resources.image_compose_discard
import org.meshtastic.core.resources.image_compose_discard_body
import org.meshtastic.core.resources.image_compose_improving
import org.meshtastic.core.resources.image_compose_keep_editing
import org.meshtastic.core.resources.image_compose_photo_unreadable
import org.meshtastic.core.resources.image_compose_save_failed
import org.meshtastic.core.resources.image_compose_send_failed
import org.meshtastic.core.resources.image_compose_send_waiting
import org.meshtastic.core.resources.image_compose_size_large
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_size_small
import org.meshtastic.core.resources.image_compose_too_big
import org.meshtastic.core.resources.image_compose_too_big_item
import org.meshtastic.core.resources.image_compose_too_big_photo
import org.meshtastic.core.resources.image_compose_too_much
import org.meshtastic.core.resources.image_compose_undo
import org.meshtastic.core.resources.image_compose_width
import org.meshtastic.core.resources.image_compose_width_thick
import org.meshtastic.core.resources.image_compose_width_thin
import org.meshtastic.core.ui.component.MeshtasticAlertDialog
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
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

internal val LINE_WIDTHS =
    mapOf(
        WIDTH_THIN to Res.string.image_compose_width_thin,
        WIDTH_MEDIUM to Res.string.image_compose_size_medium,
        WIDTH_THICK to Res.string.image_compose_width_thick,
    )

/** The line widths as dots of their size, named only for screen readers. */
@Composable
internal fun WidthDots(selected: Float, onSelect: (Float) -> Unit) {
    val group = stringResource(Res.string.image_compose_width)
    Row(Modifier.selectableGroup().semantics { contentDescription = group }) {
        LINE_WIDTHS.forEach { (width, name) ->
            val label = stringResource(name)
            val chosen = width == selected
            val background = if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
            val dot =
                if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
            Box(
                Modifier.size(48.dp)
                    .clip(CircleShape)
                    .background(background)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { onSelect(width) })
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(width.dp).clip(CircleShape).background(dot))
            }
        }
    }
}

/** From this share of the budget a drawing is told that it is nearly full. */
private const val ALMOST_FULL = 0.9f

/**
 * How full the image is. A drawing shows a bar; a photo always fills what there is, so it only says when it is still
 * improving. The count is only spoken.
 */
@Composable
internal fun ByteMeter(state: ImageComposeUiState, modifier: Modifier = Modifier) {
    val encode = state.encode
    val photo = state.sketch.photo != null
    val bytes = encode.preview?.byteCount
    val count = bytes?.let { stringResource(Res.string.image_compose_bytes, it, state.maxBytes) }
    val share = (bytes ?: 0).toFloat() / state.maxBytes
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
                overflowing -> tooBigMessage(photo, bytes != null, outlined = state.heaviest != null)
                state.sendQueued -> Res.string.image_compose_send_waiting
                improving -> Res.string.image_compose_improving
                !photo && share >= ALMOST_FULL -> Res.string.image_compose_almost_full
                else -> null
            }
        val busy = improving && !state.sendQueued
        MeterMessage(message?.let { stringResource(it) }.orEmpty(), overflowing, busy)
    }
}

private fun tooBigMessage(photo: Boolean, measured: Boolean, outlined: Boolean): StringResource = when {
    !measured -> Res.string.image_compose_too_much
    outlined -> Res.string.image_compose_too_big_item
    photo -> Res.string.image_compose_too_big_photo
    else -> Res.string.image_compose_too_big
}

/** Always there, so that a screen reader hears the [text] change, unless it is only [busy]. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MeterMessage(text: String, error: Boolean, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    // A sliver while there is nothing to say, as a screen reader may skip a node of no height.
    val height = if (text.isEmpty()) Modifier.height(1.dp) else Modifier
    Row(height, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (error) Icon(MeshtasticIcons.Warning, contentDescription = null, tint = colors.error)
        if (busy) LoadingIndicator(Modifier.size(16.dp))
        Text(
            text = text,
            modifier = Modifier.semantics { if (!busy) liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall,
            color = if (error) colors.error else colors.onSurfaceVariant,
        )
    }
}

/** Asks before unsent work that cannot be kept is lost. */
@Composable
internal fun CloseImageDialog(onDiscard: () -> Unit, onDismiss: () -> Unit) {
    MeshtasticAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.image_compose_close_title)) },
        text = { Text(stringResource(Res.string.image_compose_discard_body)) },
        confirmButton = {
            Button(onClick = onDismiss) { Text(stringResource(Res.string.image_compose_keep_editing)) }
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
        },
    )
}

/** The snackbars: what failed, and the way back from a clear. */
@Composable
internal fun EditorMessages(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    snackbar: SnackbarHostState,
    cleared: Boolean,
    onClearedDismiss: () -> Unit,
) {
    val action by rememberUpdatedState(onAction)
    val shown by rememberUpdatedState(onClearedDismiss)
    val unreadable = stringResource(Res.string.image_compose_photo_unreadable)
    val sendFailed = stringResource(Res.string.image_compose_send_failed)
    LaunchedEffect(state.sendFailed) {
        if (state.sendFailed) {
            snackbar.showSnackbar(sendFailed)
            action(ImageAction.SendErrorShown)
        }
    }
    val saveFailed = stringResource(Res.string.image_compose_save_failed)
    LaunchedEffect(state.saveFailed) {
        if (state.saveFailed) {
            snackbar.showSnackbar(saveFailed)
            action(ImageAction.SaveErrorShown)
        }
    }
    LaunchedEffect(state.photoUnreadable) {
        if (state.photoUnreadable) {
            snackbar.showSnackbar(unreadable)
            action(ImageAction.PhotoErrorShown)
        }
    }
    val clearedMessage = stringResource(Res.string.image_compose_cleared)
    val undo = stringResource(Res.string.image_compose_undo)
    // Any change after a clear takes its Undo away, which would otherwise undo that instead.
    var offered by remember { mutableStateOf(false) }
    LaunchedEffect(cleared, state.sketch) {
        if (!cleared) return@LaunchedEffect
        if (state.sketch.isEmpty && !offered) {
            offered = true
            val result = snackbar.showSnackbar(clearedMessage, actionLabel = undo, duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) action(ImageAction.Undo)
        }
        offered = false
        shown()
    }
}
