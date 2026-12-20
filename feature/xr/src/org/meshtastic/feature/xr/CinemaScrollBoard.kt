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

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.meshtastic.feature.map.terrain.cinema.CinemaScrollLayout

/**
 * A board as a roll-up scroll for the ham shack and castle rooms: a fixed top roller, parchment let down over
 * [content], and a bottom roller that rides its edge. [unrolled] runs 0 rolled up to 1 let down, eased over the roll.
 */
@Composable
internal fun CinemaScrollBoard(unrolled: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shown by
        animateFloatAsState(
            targetValue = if (unrolled) 1f else 0f,
            animationSpec = tween(CinemaScrollLayout.ROLL_MILLIS, easing = FastOutSlowInEasing),
            label = "scroll",
        )
    BoxWithConstraints(modifier) {
        val layout = CinemaScrollLayout(maxWidth.value, maxHeight.value)
        val roller = Dp(layout.roller)
        val inset = Dp((layout.width - layout.parchmentWidth) / 2)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Roller(roller)
            Box(
                Modifier.padding(horizontal = inset)
                    .fillMaxWidth()
                    .height(Dp(layout.shownHeight(shown)))
                    .clipToBounds()
                    .background(Parchment),
            ) {
                Box(Modifier.height(Dp(layout.parchmentHeight))) { content() }
            }
            Roller(roller)
        }
    }
}

@Composable
private fun Roller(thickness: Dp) {
    Box(Modifier.fillMaxWidth().height(thickness).background(Wood, RoundedCornerShape(thickness / 2)))
}

private val Parchment = Color(0xFFEFE2C0)
private val Wood = Color(0xFF5A3A1E)
