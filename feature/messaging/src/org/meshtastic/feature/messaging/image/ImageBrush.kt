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

import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.UiPrefs

/** What the next editor starts drawing with. */
internal data class ImageBrush(val tool: ImageTool, val argb: Int, val width: Float, val picked: Int?) {
    fun encoded(): String = listOf(tool.name, argb, width, picked ?: "").joinToString(",")
}

/** An editor does not open on the photo controls or with the keyboard up. */
private val ImageTool.isRemembered: Boolean
    get() = this != ImageTool.Photo && this != ImageTool.Text

private fun decodeBrush(text: String): ImageBrush? = safeCatching {
    val (tool, argb, width) = text.split(',')
    ImageBrush(ImageTool.valueOf(tool), argb.toInt(), width.toFloat(), text.substringAfterLast(',').toIntOrNull())
}
    .getOrNull()
    ?.takeIf { it.tool.isRemembered && it.width in LINE_WIDTHS && Color(it.argb).alpha == 1f }

/** This state with the brush of the last editor, if one was kept. */
internal fun ImageComposeUiState.withBrush(prefs: UiPrefs): ImageComposeUiState {
    val brush = decodeBrush(prefs.imageBrush.value) ?: return this
    return copy(
        tool = brush.tool,
        shapeTool = if (brush.tool.isShape) brush.tool else shapeTool,
        argb = brush.argb,
        width = brush.width,
        picked = brush.picked,
    )
}

/** Keeps the brush of [states] in [prefs] as it changes. The first state is what was there already. */
internal suspend fun UiPrefs.keepBrush(states: Flow<ImageComposeUiState>) {
    var tool: ImageTool? = null
    states
        .map { state ->
            if (tool == null || state.tool.isRemembered) tool = state.tool
            ImageBrush(checkNotNull(tool), state.argb, state.width, state.picked)
        }
        .distinctUntilChanged()
        .drop(1)
        .collect { setImageBrush(it.encoded()) }
}
