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
package org.meshtastic.core.ui.devicemodel

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconToggleButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.device_model_banana_for_scale

/** Stands a real-size banana beside the model, or takes it away. */
@Composable
fun BananaToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    colors: IconToggleButtonColors =
        IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer),
) {
    IconToggleButton(checked = checked, onCheckedChange = onCheckedChange, modifier = modifier, colors = colors) {
        val label = stringResource(Res.string.device_model_banana_for_scale)
        // The emoji is the icon: it keeps its own colors, so the checked state shows in the container.
        Text(
            text = BANANA_EMOJI,
            fontSize = 22.sp,
            modifier = Modifier.clearAndSetSemantics { contentDescription = label },
        )
    }
}

private const val BANANA_EMOJI = "🍌"

/**
 * The easter egg on a viewer's title: every seventh tap calls [onToggle]. No ripple and no semantics, so it stays
 * hidden.
 */
fun Modifier.chirpyTaps(onToggle: () -> Unit): Modifier = pointerInput(onToggle) {
    var taps = 0
    detectTapGestures { if (++taps % CHIRPY_TAPS == 0) onToggle() }
}

private const val CHIRPY_TAPS = 7

