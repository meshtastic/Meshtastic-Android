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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.asComposeShader
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

internal actual fun foilShaderOrNull(): FoilShader? = SkiaFoilShader()

private class SkiaFoilShader : FoilShader {
    private val builder = RuntimeShaderBuilder(RuntimeEffect.makeForShader(FOIL_SHADER))

    override fun uniform(name: String, vararg values: Float) = builder.uniform(name, values)

    override fun build(): Shader = builder.makeShader().asComposeShader()
}

@Composable internal actual fun rememberDeviceTilt(): State<Offset> = remember { mutableStateOf(Offset.Zero) }
