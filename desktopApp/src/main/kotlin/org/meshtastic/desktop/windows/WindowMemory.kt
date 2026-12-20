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
package org.meshtastic.desktop.windows

import org.meshtastic.core.navigation.NotificationDeepLinks
import org.meshtastic.core.navigation.PanelTarget

/** The panel a saved deep link path reopens, or null for a path no panel opens on. */
internal fun panelTargetOf(path: String): PanelTarget? {
    val chatPrefix = NotificationDeepLinks.conversation("")
    val nodePrefix = NotificationDeepLinks.nodeDetail(0).removeSuffix("0")
    return when {
        path == PanelTarget.Map.deepLinkPath -> PanelTarget.Map

        path.startsWith(chatPrefix) && path.length > chatPrefix.length ->
            PanelTarget.Chat(path.removePrefix(chatPrefix))

        path.startsWith(nodePrefix) -> path.removePrefix(nodePrefix).toIntOrNull()?.let { PanelTarget.Node(it) }

        else -> null
    }
}

/** A window's saved geometry in dp; [x] and [y] are NaN when the OS placed it. */
internal data class SavedBounds(val width: Float, val height: Float, val x: Float, val y: Float) {
    fun encode(): String = listOf(width, height, x, y).joinToString(SEPARATOR)

    companion object {
        fun decode(raw: String?): SavedBounds? {
            val fields = raw?.split(SEPARATOR) ?: return null
            val parts = fields.mapNotNull { it.toFloatOrNull() }
            if (fields.size != FIELDS || parts.size != FIELDS) return null
            return SavedBounds(parts[0], parts[1], parts[2], parts[3])
        }
    }
}

/** The boards a desktop window can pin. */
internal enum class BoardKind {
    TELEMETRY,
    NODE_TRACKER,
    TRACE_ROUTE,
}

/** Where a pinned board sits and how it looks; [opacity] is clamped to [MIN_BOARD_OPACITY]..1. */
internal data class BoardPlacement(val x: Float, val y: Float, val opacity: Float, val alwaysOnTop: Boolean) {
    fun encode(): String = listOf(x, y, opacity, alwaysOnTop).joinToString(SEPARATOR)

    companion object {
        val DEFAULT = BoardPlacement(x = Float.NaN, y = Float.NaN, opacity = 1f, alwaysOnTop = true)

        fun decode(raw: String?): BoardPlacement {
            val parts = raw?.split(SEPARATOR) ?: return DEFAULT
            if (parts.size != FIELDS) return DEFAULT
            val x = parts[0].toFloatOrNull() ?: return DEFAULT
            val y = parts[1].toFloatOrNull() ?: return DEFAULT
            val opacity = parts[2].toFloatOrNull()?.coerceIn(MIN_BOARD_OPACITY, 1f) ?: return DEFAULT
            return BoardPlacement(x, y, opacity, parts[3].toBooleanStrictOrNull() ?: DEFAULT.alwaysOnTop)
        }
    }
}

/** The next opacity step a board's opacity button moves to, wrapping from the faintest back to opaque. */
internal fun nextBoardOpacity(current: Float): Float = BOARD_OPACITY_STEPS.firstOrNull { it < current - EPSILON } ?: 1f

/** A board fainter than this is hard to find again on a busy desktop. */
internal const val MIN_BOARD_OPACITY = 0.4f

private val BOARD_OPACITY_STEPS = listOf(1f, 0.8f, 0.6f, MIN_BOARD_OPACITY)
private const val EPSILON = 0.01f
private const val SEPARATOR = ","
private const val FIELDS = 4
