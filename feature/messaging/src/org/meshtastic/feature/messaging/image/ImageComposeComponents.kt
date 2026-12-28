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

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.StringResource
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
import org.meshtastic.core.resources.image_compose_discard
import org.meshtastic.core.resources.image_compose_discard_body
import org.meshtastic.core.resources.image_compose_discard_title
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
import org.meshtastic.core.ui.icon.Check
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.Warning
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding
import kotlin.math.roundToInt

private const val TEXT_MAX_LENGTH = 60

/** Room beyond the measured line, so that rounding to cells does not wrap it. */
private const val ALIGNED_SLACK = 1.2f
private const val BOX_SLACK = 0.25f

private const val HALF_LUMINANCE = 0.5f
private val METER_HEIGHT = 40.dp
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

/**
 * Asks for a line of text to put at [at]. Its box is as wide as the line, anchored at [at] by the chosen alignment and
 * kept inside the sketch.
 */
@Composable
internal fun ImageTextDialog(
    at: Offset,
    argb: Int,
    sketch: Size,
    onAdd: (SketchItem.Label) -> Unit,
    onDismiss: () -> Unit,
) {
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
                val unit = Density(1f)
                val textStyle = TextStyle(fontSize = size.sp, fontFamily = style.fontFamily)
                val line = measurer.measure(text, textStyle, softWrap = false, maxLines = 1, density = unit)
                val width = line.size.width.toFloat()
                val label = labelItem(text, at, size, argb, background, align, width, sketch.width)
                val box = Constraints.fixedWidth(label.boxWidth.roundToInt().coerceAtLeast(1))
                val height = measurer.measure(text, textStyle, constraints = box, density = unit).size.height
                // A new caption starts inside the image; one too tall for it starts at the top.
                val top = label.at.y.coerceIn(0f, (sketch.height - height).coerceAtLeast(0f))
                onAdd(label.copy(at = Offset(label.at.x, top)))
            }
            onDismiss()
        },
        text = {
            // The dialog does not scroll a body of its own, and a phone on its side cuts it off.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    state = field,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLengthReject(TEXT_MAX_LENGTH),
                    modifier = Modifier.fillMaxWidth(),
                )
                ChoiceRow(
                    choices = TEXT_SIZES,
                    selected = size,
                    onSelect = { size = it },
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
                FilterChip(
                    selected = background,
                    onClick = { background = !background },
                    label = { Text(stringResource(Res.string.image_compose_text_background)) },
                )
                ChoiceRow(
                    choices = ALIGNMENTS,
                    selected = align,
                    onSelect = { align = it },
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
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
    sketchWidth: Float,
): SketchItem.Label {
    // Another device's font can be wider, and a centered or right-aligned caption should not wrap for that.
    val boxWidth = if (align == Im4Align.Left) textWidth + size * BOX_SLACK else textWidth * ALIGNED_SLACK
    val width = minOf(boxWidth, sketchWidth)
    val anchor =
        when (align) {
            Im4Align.Left -> 0f
            Im4Align.Center -> width / 2
            Im4Align.Right -> width
        }
    val left = (at.x - anchor).coerceIn(0f, sketchWidth - width)
    val contrast = if (Color(argb).luminance() > HALF_LUMINANCE) BLACK_ARGB else WHITE_ARGB
    return SketchItem.Label(text, Offset(left, at.y), size, argb, if (background) contrast else 0, width, align)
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
