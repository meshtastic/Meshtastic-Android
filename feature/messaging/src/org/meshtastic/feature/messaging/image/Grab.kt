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
import androidx.compose.ui.geometry.Rect

/** What a finger landing on a selected item takes hold of. */
internal sealed interface Grab {
    data class Handle(val index: Int) : Grab

    data object Body : Grab

    data object Nothing : Grab
}

/**
 * What [at] takes hold of: the nearest of [handles] within [reach], or the item itself inside [bounds]. The middle
 * competes with the handles, so an item smaller than the reach can still be moved.
 */
internal fun grab(at: Offset, handles: List<Offset>, bounds: Rect, reach: Float): Grab {
    val inside = bounds.inflate(SELECT_SLOP).contains(at)
    val nearest = handles.indices.minByOrNull { (handles[it] - at).getDistance() }
    val distance = nearest?.let { (handles[it] - at).getDistance() }
    return when {
        nearest != null &&
            distance != null &&
            distance <= reach &&
            !(inside && (bounds.center - at).getDistance() < distance) -> Grab.Handle(nearest)

        inside -> Grab.Body

        else -> Grab.Nothing
    }
}
