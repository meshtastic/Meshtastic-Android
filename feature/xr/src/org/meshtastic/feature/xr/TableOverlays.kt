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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Composable

/** A layer drawn over the table that brings its own control-panel chip and its own entities on the stage. */
internal fun interface TableOverlay {
    /** Called on each composition of the table, so the overlay can remember the state its chip and entities share. */
    @Composable fun parts(): TableOverlayParts
}

/** An overlay's [chip] on the control panel, and its [entities] given the stage and the ground built on it. */
internal class TableOverlayParts(
    val chip: @Composable () -> Unit,
    val entities: @Composable (stage: TableStage?, ground: Ground?) -> Unit,
)

/** The overlays the table draws, each a line here; the table's own layers predate this and are drawn directly. */
internal val tableOverlays: List<TableOverlay> = emptyList()
