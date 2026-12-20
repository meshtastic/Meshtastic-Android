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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.meshtastic.core.navigation.NotificationDeepLinks
import org.meshtastic.core.navigation.PanelTarget
import kotlin.time.Duration.Companion.milliseconds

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

/**
 * A window state opened at [saved], or at [defaultSize] where the OS places it, that reports every size or position
 * change to [onChange].
 */
@Composable
internal fun rememberPersistedWindowState(
    saved: SavedBounds?,
    defaultSize: DpSize,
    onChange: (SavedBounds) -> Unit,
): WindowState {
    val state =
        rememberWindowState(
            size = saved?.let { DpSize(it.width.dp, it.height.dp) } ?: defaultSize,
            position = windowPositionOf(saved?.x ?: Float.NaN, saved?.y ?: Float.NaN),
        )
    val latestOnChange by rememberUpdatedState(onChange)
    LaunchedEffect(state) { snapshotFlow { state.savedBounds() }.collect { latestOnChange(it) } }
    return state
}

/** Saves [value] through [save] once it has held still briefly, and once more when this leaves the composition. */
@Composable
internal fun <T> PersistLatest(value: T, save: suspend (T) -> Unit) {
    val latestValue by rememberUpdatedState(value)
    val latestSave by rememberUpdatedState(save)
    LaunchedEffect(value) {
        delay(SAVE_DEBOUNCE)
        latestSave(value)
    }
    LaunchedEffect(Unit) {
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { latestSave(latestValue) }
        }
    }
}

/** Where a window opens: at [x], [y] in dp, or where the OS places it when either is NaN. */
internal fun windowPositionOf(x: Float, y: Float): WindowPosition =
    if (x.isNaN() || y.isNaN()) WindowPosition.PlatformDefault else WindowPosition(x.dp, y.dp)

/** This window's geometry in dp, with NaN coordinates while the OS has not placed it. */
internal fun WindowState.savedBounds(): SavedBounds = SavedBounds(
    width = size.width.value,
    height = size.height.value,
    x = if (position.isSpecified) position.x.value else Float.NaN,
    y = if (position.isSpecified) position.y.value else Float.NaN,
)

/** A window's saved geometry in dp; [x] and [y] are NaN when the OS placed it. */
internal data class SavedBounds(val width: Float, val height: Float, val x: Float, val y: Float) {
    fun encode(): String = listOf(width, height, x, y).joinToString(SEPARATOR)

    companion object {
        fun decode(raw: String?): SavedBounds? {
            val fields = raw?.split(SEPARATOR).orEmpty()
            val parts = fields.mapNotNull { it.toFloatOrNull() }
            if (fields.size != FIELDS || parts.size != FIELDS) return null
            return SavedBounds(parts[0], parts[1], parts[2], parts.last())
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
            val parts = raw?.split(SEPARATOR).orEmpty()
            val floats = parts.take(FLOAT_FIELDS).mapNotNull { it.toFloatOrNull() }
            if (parts.size != FIELDS || floats.size != FLOAT_FIELDS) return DEFAULT
            val (x, y, opacity) = floats
            val onTop = parts.last().toBooleanStrictOrNull() ?: DEFAULT.alwaysOnTop
            return BoardPlacement(x, y, opacity.coerceIn(MIN_BOARD_OPACITY, 1f), onTop)
        }
    }
}

/** The next opacity step a board's opacity button moves to, wrapping from the faintest back to opaque. */
internal fun nextBoardOpacity(current: Float): Float = BOARD_OPACITY_STEPS.firstOrNull { it < current - EPSILON } ?: 1f

/** A board fainter than this is hard to find again on a busy desktop. */
internal const val MIN_BOARD_OPACITY = 0.4f

private val BOARD_OPACITY_STEPS = listOf(1f, 0.8f, 0.6f, MIN_BOARD_OPACITY)
private const val EPSILON = 0.01f
private val SAVE_DEBOUNCE = 500.milliseconds
private const val SEPARATOR = ","
private const val FIELDS = 4
private const val FLOAT_FIELDS = 3
