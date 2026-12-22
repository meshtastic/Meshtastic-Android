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

/** The one-shot clip [event] plays, picked from the clip names the model has; null when it has none of them. */
internal fun chirpyClip(event: ChirpyEvent, available: Collection<String>): String? {
    val wanted =
        when (event) {
            ChirpyEvent.FullSpaceOpened -> listOf(CHIRPY_WAVE, CHIRPY_HOP)
            ChirpyEvent.MessageArrived -> listOf(CHIRPY_HOP, CHIRPY_WAVE)
        }
    return wanted.firstOrNull { it in available }
}

/**
 * Where Chirpy's feet stand in the main panel's space: past its left edge by [CHIRPY_CLEARANCE_M], level with its
 * bottom edge. A room's screen anchor keeps that edge in sight of the seat, so a sill or railing below it never hides
 * him. He keeps his real size on a panel scaled by [panelScale], so his clearance keeps its real size too.
 */
internal fun chirpyPerch(panelWidthMeters: Float, panelHeightMeters: Float, panelScale: Float = 1f): ChirpyPerch =
    ChirpyPerch(
        x = -(panelWidthMeters / 2f + CHIRPY_CLEARANCE_M / panelScale),
        y = -panelHeightMeters / 2f,
        z = CHIRPY_FORWARD_M / panelScale,
    )

/** A position in meters. */
internal data class ChirpyPerch(val x: Float, val y: Float, val z: Float)

/** Something Chirpy reacts to beside the main panel. */
internal enum class ChirpyEvent {
    FullSpaceOpened,
    MessageArrived,
}

internal const val CHIRPY_IDLE = "idle"
internal const val CHIRPY_WAVE = "wave"
internal const val CHIRPY_HOP = "hop"
internal const val CHIRPY_WIGGLE = "wiggle"
internal const val CHIRPY_CLEARANCE_M = 0.12f
internal const val CHIRPY_FORWARD_M = 0.05f
