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
package org.meshtastic.feature.map.terrain

/**
 * The part of this tile that covers its descendant [levels] zooms down at tile [x], [y].
 *
 * Not resampled: a sampler scales its fractional position by the tile's own size, so a 128-pixel quarter reads the same
 * ground as a 512-pixel tile would, at the coarser spacing it actually has.
 */
internal fun ElevationTile.descendant(levels: Int, x: Int, y: Int): ElevationTile {
    val n = 1 shl levels
    val w = (width / n).coerceAtLeast(1)
    val h = (height / n).coerceAtLeast(1)
    val left = (x and (n - 1)) * width / n
    val top = (y and (n - 1)) * height / n
    return ElevationTile(w, h, FloatArray(w * h) { i -> elevationAt(left + i % w, top + i / w) })
}
