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

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.RuntimeShader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleStartEffect

internal actual fun foilShaderOrNull(): FoilShader? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) AgslFoilShader() else null

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class AgslFoilShader : FoilShader {
    private val shader = RuntimeShader(FOIL_SHADER)

    override fun uniform(name: String, vararg values: Float) = shader.setFloatUniform(name, values)

    override fun build(): Shader = shader
}

@Composable
internal actual fun rememberDeviceTilt(): State<Offset> {
    val context = LocalContext.current
    val view = LocalView.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    LifecycleStartEffect(context, view) {
        val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor =
            sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        // The filter takes a new neutral, so an old tilt would snap to it on the first reading.
        tilt.value = Offset.Zero
        val filter = TiltFilter()
        val listener =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    val x = event.values[0] / SensorManager.GRAVITY_EARTH
                    val y = event.values[1] / SensorManager.GRAVITY_EARTH
                    val onScreen =
                        when (view.display?.rotation) {
                            Surface.ROTATION_90 -> Offset(-y, x)
                            Surface.ROTATION_180 -> Offset(-x, -y)
                            Surface.ROTATION_270 -> Offset(y, -x)
                            else -> Offset(x, y)
                        }
                    filter.update(onScreen)?.let { tilt.value = it }
                }

                override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
            }
        if (sensor != null && ValueAnimator.areAnimatorsEnabled()) {
            sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
        onStopOrDispose { sensors?.unregisterListener(listener) }
    }
    return tilt
}
