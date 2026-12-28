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
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_align_center
import org.meshtastic.core.resources.image_compose_align_left
import org.meshtastic.core.resources.image_compose_align_right
import org.meshtastic.core.resources.image_compose_bytes
import org.meshtastic.core.resources.image_compose_cancel
import org.meshtastic.core.resources.image_compose_clear
import org.meshtastic.core.resources.image_compose_clear_body
import org.meshtastic.core.resources.image_compose_clear_title
import org.meshtastic.core.resources.image_compose_improving
import org.meshtastic.core.resources.image_compose_photo_detail
import org.meshtastic.core.resources.image_compose_size_large
import org.meshtastic.core.resources.image_compose_size_medium
import org.meshtastic.core.resources.image_compose_size_small
import org.meshtastic.core.resources.image_compose_text_add
import org.meshtastic.core.resources.image_compose_text_background
import org.meshtastic.core.resources.image_compose_text_hint
import org.meshtastic.core.resources.image_compose_too_big
import org.meshtastic.core.resources.image_compose_too_much
import org.meshtastic.core.ui.component.MeshtasticDialog
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding

private const val TEXT_MAX_LENGTH = 60

/** Room beyond the measured line, so that rounding to cells does not wrap it. */
private const val BOX_SLACK = 0.25f

private const val HALF_LUMINANCE = 0.5f
private const val BLACK_ARGB = 0xFF000000.toInt()
private const val WHITE_ARGB = 0xFFFFFFFF.toInt()

private val TEXT_SIZES =
    mapOf(
        TEXT_SMALL to Res.string.image_compose_size_small,
        TEXT_MEDIUM to Res.string.image_compose_size_medium,
        TEXT_LARGE to Res.string.image_compose_size_large,
    )

private val ALIGNMENTS =
    mapOf(
        Im4Align.Left to Res.string.image_compose_align_left,
        Im4Align.Center to Res.string.image_compose_align_center,
        Im4Align.Right to Res.string.image_compose_align_right,
    )

/** How many bytes the image takes of what it may. */
@Composable
internal fun ByteMeter(encode: EncodeState, maxBytes: Int, modifier: Modifier = Modifier) {
    if (encode == EncodeState.Empty) return
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        when (encode) {
            is EncodeState.Fits -> Fitting(encode.encoding, maxBytes, encode.refined)
            is EncodeState.TooBig -> Overflowing(encode.closest, maxBytes)
            else -> LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Fitting(encoding: Im4Encoding, maxBytes: Int, refined: Boolean) {
    Column {
        LinearProgressIndicator(progress = { encoding.byteCount.toFloat() / maxBytes }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(Res.string.image_compose_bytes, encoding.byteCount, maxBytes),
                style = MaterialTheme.typography.bodySmall,
            )
            if (!refined) {
                Text(
                    text = stringResource(Res.string.image_compose_improving),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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

/**
 * Asks for a line of text to put at [at]. Its box is as wide as the line, anchored at [at] by the chosen alignment and
 * kept inside the sketch.
 */
@Composable
internal fun ImageTextDialog(at: Offset, argb: Int, onAdd: (SketchItem.Label) -> Unit, onDismiss: () -> Unit) {
    val field = rememberTextFieldState()
    var size by rememberSaveable { mutableStateOf(TEXT_MEDIUM) }
    var background by rememberSaveable { mutableStateOf(false) }
    var align by rememberSaveable { mutableStateOf(Im4Align.Left) }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = size.sp)
    MeshtasticDialog(
        titleRes = Res.string.image_compose_text_hint,
        confirmTextRes = Res.string.image_compose_text_add,
        dismissTextRes = Res.string.image_compose_cancel,
        onDismiss = onDismiss,
        onConfirm = {
            val text = field.text.toString().trim()
            if (text.isNotEmpty()) {
                // A density of one makes sp mean sketch units.
                val measured =
                    measurer.measure(
                        text,
                        TextStyle(fontSize = size.sp, fontFamily = style.fontFamily),
                        softWrap = false,
                        maxLines = 1,
                        density = Density(1f),
                    )
                onAdd(labelItem(text, at, size, argb, background, align, measured.size.width.toFloat()))
            }
            onDismiss()
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    state = field,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLengthReject(TEXT_MAX_LENGTH),
                    modifier = Modifier.fillMaxWidth(),
                )
                ChoiceRow(choices = TEXT_SIZES, selected = size, onSelect = { size = it })
                FilterChip(
                    selected = background,
                    onClick = { background = !background },
                    label = { Text(stringResource(Res.string.image_compose_text_background)) },
                )
                ChoiceRow(choices = ALIGNMENTS, selected = align, onSelect = { align = it })
            }
        },
    )
}

private fun labelItem(
    text: String,
    at: Offset,
    size: Float,
    argb: Int,
    background: Boolean,
    align: Im4Align,
    textWidth: Float,
): SketchItem.Label {
    val width = minOf(textWidth + size * BOX_SLACK, SKETCH_SIDE)
    val anchor =
        when (align) {
            Im4Align.Left -> 0f
            Im4Align.Center -> width / 2
            Im4Align.Right -> width
        }
    val left = (at.x - anchor).coerceIn(0f, SKETCH_SIDE - width)
    val contrast = if (Color(argb).luminance() > HALF_LUMINANCE) BLACK_ARGB else WHITE_ARGB
    return SketchItem.Label(text, Offset(left, at.y), size, argb, if (background) contrast else 0, width, align)
}

@Composable
internal fun ClearImageDialog(onClear: () -> Unit, onDismiss: () -> Unit) {
    MeshtasticDialog(
        titleRes = Res.string.image_compose_clear_title,
        messageRes = Res.string.image_compose_clear_body,
        confirmTextRes = Res.string.image_compose_clear,
        dismissTextRes = Res.string.image_compose_cancel,
        onConfirm = {
            onClear()
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}
