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

private const val UNDO_DEPTH = 50

/** How many source photos the history keeps alive. */
private const val PHOTO_DEPTH = 3

/** The snapshots that undo and redo move between. A drag is one step however many moves it takes. */
internal class ImageHistory {
    private val undoStack = ArrayDeque<ImageSnapshot>()
    private val redoStack = ArrayDeque<ImageSnapshot>()

    /** The sketch before the drag in progress. */
    private var dragOrigin: ImageSnapshot? = null

    val canUndo: Boolean
        get() = undoStack.isNotEmpty()

    val canRedo: Boolean
        get() = redoStack.isNotEmpty()

    /** Makes [before] the step to undo to, which drops what could be redone. */
    fun record(before: ImageSnapshot) {
        undoStack.addLast(before)
        if (undoStack.size > UNDO_DEPTH) undoStack.removeFirst()
        redoStack.clear()
        forgetOldPhotos()
    }

    private fun forgetOldPhotos() {
        while (undoStack.mapNotNull { it.photo }.distinct().size > PHOTO_DEPTH) {
            val oldest = undoStack.firstNotNullOf { it.photo }
            repeat(undoStack.indexOfLast { it.photo === oldest } + 1) { undoStack.removeFirst() }
        }
    }

    fun undo(current: ImageSnapshot): ImageSnapshot? = step(current, from = undoStack, to = redoStack)

    fun redo(current: ImageSnapshot): ImageSnapshot? = step(current, from = redoStack, to = undoStack)

    /** Starts a drag unless one is in progress, and returns the sketch as it was before it. */
    fun startDrag(current: ImageSnapshot): ImageSnapshot = dragOrigin ?: current.also { dragOrigin = it }

    /** Gives up the drag in progress, returning what to show again. */
    fun cancelDrag(): ImageSnapshot? = dragOrigin.also { dragOrigin = null }

    /** Ends the drag in progress, if any, and reports whether it made a step. */
    fun endDrag(current: ImageSnapshot): Boolean {
        val origin = dragOrigin
        dragOrigin = null
        val moved = origin != null && origin != current
        if (moved) record(checkNotNull(origin))
        return moved
    }

    private fun step(
        current: ImageSnapshot,
        from: ArrayDeque<ImageSnapshot>,
        to: ArrayDeque<ImageSnapshot>,
    ): ImageSnapshot? = from.removeLastOrNull()?.also { to.addLast(current) }
}
