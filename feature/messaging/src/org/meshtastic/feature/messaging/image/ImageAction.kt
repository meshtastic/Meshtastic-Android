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

import androidx.compose.ui.geometry.Offset
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4Look

internal sealed interface ImageAction {
    /** An action that makes a new sketch, as one undo step. */
    sealed interface Edit : ImageAction {
        fun applyTo(sketch: ImageSnapshot): ImageSnapshot
    }

    /** A step of a gesture. Every one up to the next [GestureEnd] is one undo step. */
    sealed interface Held : ImageAction

    /** An action that leaves a caption being typed. Every other one finishes it first. */
    sealed interface WhileTyping : ImageAction

    data class Add(val item: SketchItem) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(items = sketch.items + item)
    }

    /** Puts [item] in place of the last one, so that undo brings back the stroke it was made from. */
    data class Straighten(val item: SketchItem) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(items = sketch.items.dropLast(1) + item)
    }

    data class Transform(val transform: PhotoTransform) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(transform = transform)
    }

    /** Keeps the zoom and centers the photo. */
    data object RotatePhoto : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(
            quarterTurns = (sketch.quarterTurns + 1) % 4,
            transform = PhotoTransform(zoom = sketch.transform.zoom),
        )
    }

    data class Choose(val encoding: Im4Encoding) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(band = colorBand(encoding.photoColors))
    }

    data class SetPhoto(val photo: ArgbPhoto) : Edit {
        override fun applyTo(sketch: ImageSnapshot) =
            RemovePhoto.applyTo(sketch).copy(photo = photo, band = sketch.band)
    }

    data object RemovePhoto : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(
            photo = null,
            quarterTurns = 0,
            transform = PhotoTransform(),
            adjust = PhotoAdjust(),
            look = Im4Look.Automatic,
            band = null,
        )
    }

    data class Adjust(val adjust: PhotoAdjust) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(adjust = adjust)
    }

    /** Picking a look also gives the pick back to the encoder. */
    data class SetLook(val look: Im4Look) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(look = look, band = null)
    }

    /** Keeps what is drawn centered. */
    data class SetShape(val shape: ImageShape) : Edit {
        override fun applyTo(sketch: ImageSnapshot): ImageSnapshot {
            val by = Offset((shape.width - sketch.shape.width) / 2, (shape.height - sketch.shape.height) / 2)
            return sketch.copy(shape = shape, items = sketch.items.map { it.moved(by) })
        }
    }

    data class Delete(val index: Int) : Edit {
        override fun applyTo(sketch: ImageSnapshot) =
            sketch.copy(items = sketch.items.filterIndexed { at, _ -> at != index })
    }

    data object Clear : Edit {
        override fun applyTo(sketch: ImageSnapshot) = ImageSnapshot(shape = sketch.shape)
    }

    /** Puts the photo back as it was framed. The shape stays, since changing it moves the drawing. */
    data object ResetCrop : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(quarterTurns = 0, transform = PhotoTransform())
    }

    data object ResetAdjust : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(adjust = PhotoAdjust())
    }

    data class SelectPhotoGroup(val group: PhotoGroup) : ImageAction

    data class SelectTool(val tool: ImageTool) : ImageAction

    /** Color, width, fill and the caption settings also change the selected item. */
    data class SelectColor(val argb: Int) : WhileTyping

    data class SelectWidth(val width: Float) : ImageAction

    data object ToggleFill : ImageAction

    data class SelectTextSize(val size: Float) : WhileTyping

    data object ToggleTextBackground : WhileTyping

    data class SelectTextAlign(val align: Im4Align) : WhileTyping

    data object ToggleEyedropper : WhileTyping

    /** Takes the photo's color under [at], a point of the sketch. */
    data class Eyedrop(val at: Offset) : WhileTyping

    /** Selects the item at [at], a point of the sketch, or nothing when there is none. */
    data class SelectAt(val at: Offset) : ImageAction

    /** Selects the item [step] places on from the selected one. */
    data class StepSelection(val step: Int) : ImageAction

    data object Deselect : ImageAction

    data object Duplicate : ImageAction

    /** Moves the selected item, as one undo step. */
    data class Nudge(val by: Offset) : ImageAction

    /** Scales the selected item about its center, as one undo step. */
    data class Resize(val factor: Float) : ImageAction

    /** Adds the current shape at the center, selected, without a drag. */
    data object PlaceShape : ImageAction

    /** The lines a drag in progress has snapped to. */
    data class ShowGuides(val guides: List<SnapGuide>) : WhileTyping

    /** Deletes the item at [at], if there is one. */
    data class Erase(val at: Offset) : Held

    /** Moves the selected item by [by] more. */
    data class Drag(val by: Offset) : Held

    /** Drags handle number [handle] of the selected item to [to]. */
    data class DragHandle(val handle: Int, val to: Offset) : Held

    /** Scales the selected item to [factor] times what it was when the gesture began. */
    data class Pinch(val factor: Float) : Held

    /** A [change] shown while a slider is held. */
    data class Slide(val change: Edit) : Held

    data object GestureEnd : ImageAction

    /** Puts back what the gesture in progress changed. */
    data object GestureCancel : ImageAction

    /** Starts a new caption at [at]. */
    data class StartTyping(val at: Offset) : ImageAction

    /** Opens the caption at [index] for typing. */
    data class EditText(val index: Int) : ImageAction

    /** The caption being typed, as the canvas has laid it out. */
    data class Type(val draft: SketchItem.Label) : WhileTyping

    /** Puts the typed caption in the image. Empty text adds none, or deletes an edited one. */
    data object FinishTyping : WhileTyping

    data object CancelTyping : WhileTyping

    data object Undo : WhileTyping

    data object Redo : ImageAction

    data object PhotoErrorShown : WhileTyping

    data object SendErrorShown : WhileTyping

    data object SaveErrorShown : WhileTyping
}
