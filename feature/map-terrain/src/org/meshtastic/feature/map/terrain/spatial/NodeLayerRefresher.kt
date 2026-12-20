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
package org.meshtastic.feature.map.terrain.spatial

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * Turns a stream of what a table's node layer should show into redraws. The first layer, when none is [drawn], is built
 * at once; after that a change waits [settleMillis] and is checked again against the latest, so a stream of updates is
 * one redraw of the newest and a change that reverts in the wait is none.
 */
class NodeLayerRefresher<W : Any, D : Any>(
    initial: D?,
    private val settleMillis: Long = NODE_LAYER_SETTLE_MS,
    private val stale: (wanted: W, drawn: D) -> Boolean,
) {
    /** The layer last handed over, null before the first. */
    var drawn: D? = initial
        private set

    /**
     * Collects [wanted] until cancelled. [latest] reads what is wanted after the settle; [build] makes the layer for it
     * from the one before; [onShown] takes it over, with no suspension between the two.
     */
    suspend fun follow(wanted: Flow<W>, latest: () -> W, build: suspend (W, D?) -> D, onShown: (D) -> Unit) {
        wanted.collect { first ->
            val before = drawn
            val target = if (before == null) first else settled(first, before, latest)
            if (target != null) {
                val made = build(target, before)
                drawn = made
                onShown(made)
            }
        }
    }

    private suspend fun settled(first: W, before: D, latest: () -> W): W? {
        if (!stale(first, before)) return null
        delay(settleMillis)
        return latest().takeIf { stale(it, before) }
    }
}

/** How long a changed node layer waits for more changes before it is drawn again. */
const val NODE_LAYER_SETTLE_MS = 1_000L
