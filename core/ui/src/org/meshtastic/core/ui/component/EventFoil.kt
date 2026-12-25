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
package org.meshtastic.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

/** [FOIL_SHADER] compiled for this platform. */
internal interface FoilShader {
    /** Sets a `float`, `float2`, `float3` or `float[]` uniform, by the number of [values]. */
    fun uniform(name: String, vararg values: Float)

    /** The shader with the uniforms as they are now. */
    fun build(): Shader
}

/** Compiles [FOIL_SHADER], or null where the platform has no runtime shaders (Android before 13). */
internal expect fun foilShaderOrNull(): FoilShader?

/**
 * How far the device has turned from where it was when the foil appeared, each axis about -1..1. Stays at zero without
 * a motion sensor, or while the system has animations turned off.
 */
@Composable internal expect fun rememberDeviceTilt(): State<Offset>

/**
 * Holographic foil over [base] in the colors of [palette], or plain [base] where shaders are unavailable. The light
 * moves only with the device or a mouse, never on its own.
 *
 * With [legibleUnder], the color of the text on top, every pixel keeps that text at the contrast it needs.
 */
@Composable
internal fun Modifier.eventFoil(base: Color, palette: List<Color>, legibleUnder: Color? = null): Modifier {
    val shader = remember { foilShaderOrNull() } ?: return background(base)
    val deviceTilt = rememberDeviceTilt()
    val pointerTilt = remember { mutableStateOf(Offset.Zero) }

    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull() ?: continue
                if (change.type == PointerType.Mouse && event.type == PointerEventType.Move) {
                    pointerTilt.value =
                        Offset(change.position.x / size.width - HALF, change.position.y / size.height - HALF)
                }
            }
        }
    }
        .drawWithCache {
            shader.setFoil(base, palette, legibleUnder)
            shader.uniform("size", size.width, size.height)
            shader.uniform("pxPerDp", density)
            onDrawBehind {
                val tilt = deviceTilt.value + pointerTilt.value
                shader.uniform("tilt", tilt.x, tilt.y)
                drawRect(ShaderBrush(shader.build()))
            }
        }
}

internal fun FoilShader.setFoil(base: Color, palette: List<Color>, legibleUnder: Color?) {
    val stops = palette.ifEmpty { listOf(base) }.take(FOIL_PALETTE_SIZE)
    // The shader has a fixed-size array, so the last color fills what the palette leaves over.
    val padded = List(FOIL_PALETTE_SIZE) { stops[it.coerceAtMost(stops.lastIndex)] }
    uniform("base", base.red, base.green, base.blue)
    uniform("palette", *padded.flatMap { listOf(it.red, it.green, it.blue) }.toFloatArray())
    uniform("stops", stops.size.toFloat())
    val range = foilLuminanceRange(base, legibleUnder)
    uniform("luminance", range.start, range.endInclusive)
}

/**
 * A smoothed tilt relative to the first reading. [update] returns null while the change is too small to see, so the
 * noise of a sensor at rest never redraws the foil.
 */
internal class TiltFilter {
    private var neutral: Offset? = null
    private var smoothed = Offset.Zero
    private var shown = Offset.Zero

    fun update(gravity: Offset): Offset? {
        val origin = neutral ?: gravity.also { neutral = it }
        smoothed += (gravity - origin - smoothed) * SMOOTHING
        if (abs(smoothed.x - shown.x) < VISIBLE_STEP && abs(smoothed.y - shown.y) < VISIBLE_STEP) return null
        shown = smoothed
        return shown
    }
}

internal const val FOIL_PALETTE_SIZE = 6
private const val HALF = 0.5f
private const val SMOOTHING = 0.2f
private const val VISIBLE_STEP = 0.004f
