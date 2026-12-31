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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.done
import org.meshtastic.core.resources.image_compose_text_hint
import org.meshtastic.kim4.Im4Align
import kotlin.math.roundToInt

internal const val TEXT_MAX_LENGTH = 60

/** Room beyond the measured line, so that rounding to cells does not wrap it. */
private const val ALIGNED_SLACK = 1.2f
private const val BOX_SLACK = 0.25f

/** The text being typed, and the caption it lays out to. */
internal class CaptionText(val field: TextFieldState, val laid: SketchItem.Label)

/** Holds what is typed into [typing], and reports every change as the laid-out item. */
@Composable
internal fun rememberCaptionText(
    typing: Typing,
    frame: Size,
    sans: FontFamily?,
    onAction: (ImageAction) -> Unit,
): CaptionText {
    val action by rememberUpdatedState(onAction)
    val field = rememberTextFieldState(typing.draft.text)
    val measurer = rememberTextMeasurer()
    val text = field.text.toString()
    val draft = typing.draft
    val laid =
        remember(text, draft.size, draft.argb, draft.boxArgb, draft.align, frame, sans) {
            measurer.layOutCaption(draft.copy(text = text), typing.anchor, frame, sans)
        }
    LaunchedEffect(laid) { action(ImageAction.Type(laid)) }
    return CaptionText(field, laid)
}

/** A caption is typed as one line that wraps, never with breaks of its own. */
private val CaptionInput =
    InputTransformation.maxLengthReject(TEXT_MAX_LENGTH)
        .then(InputTransformation { if (asCharSequence().contains('\n')) revertAllChanges() })

/** Takes the focus, and ends the typing on Enter or Escape. */
@Composable
private fun Modifier.captionKeys(onAction: (ImageAction) -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    return focusRequester(focus).onPreviewKeyEvent { event ->
        val end =
            when (event.key) {
                Key.Escape -> ImageAction.CancelTyping

                Key.Enter,
                Key.NumPadEnter,
                -> ImageAction.FinishTyping

                else -> null
            }
        if (end != null && event.type == KeyEventType.KeyDown) onAction(end)
        end != null
    }
}

/** The caption being typed, in its own size, color and place, wrapping as the image will. */
@Composable
internal fun CaptionField(
    typing: Typing,
    frame: Size,
    sans: FontFamily?,
    onAction: (ImageAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Another caption is another field.
    key(typing.index, typing.anchor) {
        val caption = rememberCaptionText(typing, frame, sans, onAction)
        val laid = caption.laid
        val hint = stringResource(Res.string.image_compose_text_hint)
        // The image's coordinates run from the left in every language.
        BoxWithConstraints(modifier, contentAlignment = AbsoluteAlignment.TopLeft) {
            val scale = constraints.maxWidth / frame.width
            val density = LocalDensity.current
            val color = Color(laid.argb)
            val style =
                with(density) {
                    TextStyle(
                        color = color,
                        fontSize = (laid.size * scale).toSp(),
                        fontFamily = sans,
                        textAlign = laid.align.textAlign,
                    )
                }
            val place =
                Modifier.absoluteOffset { (laid.at * scale).round() }
                    .width(with(density) { (laid.boxWidth * scale).toDp() })
            val box = if (laid.boxArgb != 0) Modifier.background(Color(laid.boxArgb)) else Modifier
            BasicTextField(
                state = caption.field,
                textStyle = style,
                lineLimits = TextFieldLineLimits.MultiLine(),
                cursorBrush = SolidColor(color),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { onAction(ImageAction.FinishTyping) },
                inputTransformation = CaptionInput,
                modifier =
                place
                    .then(box)
                    .border(1.dp, Color.Black)
                    .border(2.dp, Color.White)
                    .captionKeys(onAction)
                    .semantics {
                        contentDescription = hint
                    },
            )
        }
    }
}

/** The caption as a plain field across the screen, for where the keyboard leaves no room for a readable canvas. */
@Composable
internal fun CaptionBar(typing: Typing, frame: Size, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    key(typing.index, typing.anchor) {
        val caption = rememberCaptionText(typing, frame, MaterialTheme.typography.bodyMedium.fontFamily, onAction)
        val hint = stringResource(Res.string.image_compose_text_hint)
        Row(
            modifier,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                state = caption.field,
                // A label would take height the field has none of to spare.
                placeholder = { Text(hint) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { onAction(ImageAction.FinishTyping) },
                inputTransformation = CaptionInput,
                modifier = Modifier.weight(1f).captionKeys(onAction).semantics { contentDescription = hint },
            )
            FilledTonalButton(onClick = { onAction(ImageAction.FinishTyping) }) {
                Text(stringResource(Res.string.done))
            }
        }
    }
}

internal val Im4Align.textAlign: TextAlign
    get() =
        when (this) {
            Im4Align.Left -> TextAlign.Left
            Im4Align.Center -> TextAlign.Center
            Im4Align.Right -> TextAlign.Right
        }

private fun TextMeasurer.layOutCaption(
    draft: SketchItem.Label,
    anchor: Offset,
    frame: Size,
    sans: FontFamily?,
): SketchItem.Label {
    // A density of one makes sp mean sketch units.
    val unit = Density(1f)
    val style = TextStyle(fontSize = draft.size.sp, fontFamily = sans)
    val line = measure(draft.text, style, softWrap = false, maxLines = 1, density = unit).size.width.toFloat()
    return placeCaption(draft, anchor, line, frame) { width ->
        val box = Constraints.fixedWidth(width.roundToInt().coerceAtLeast(1))
        measure(draft.text, style, constraints = box, density = unit).size.height.toFloat()
    }
}

/**
 * [draft] with a box as wide as its line, anchored at [anchor] by its alignment and kept inside the sketch. A caption
 * too tall for the sketch starts at the top.
 */
internal fun placeCaption(
    draft: SketchItem.Label,
    anchor: Offset,
    lineWidth: Float,
    frame: Size,
    heightAt: (Float) -> Float,
): SketchItem.Label {
    // Another device's font can be wider, and a centered or right-aligned caption should not wrap for that.
    val slack = if (draft.align == Im4Align.Left) lineWidth + draft.size * BOX_SLACK else lineWidth * ALIGNED_SLACK
    // An empty field still needs room for the cursor.
    val width = minOf(if (draft.text.isEmpty()) draft.size else slack, frame.width)
    val left = (anchor.x - width * draft.align.anchor).coerceIn(0f, frame.width - width)
    val height = heightAt(width)
    val top = anchor.y.coerceIn(0f, (frame.height - height).coerceAtLeast(0f))
    return draft.copy(at = Offset(left, top), boxWidth = width, height = height)
}
